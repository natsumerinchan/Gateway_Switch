package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

data class ActiveVpnInfo(
    val isActive: Boolean = false,
    val interfaceName: String = "",
    val packageName: String = "",
    val serviceComponent: String = "",
    val isAlwaysOn: Boolean = false,
    val isLockdown: Boolean = false,
    val isLegacy: Boolean = false,
)

data class SavedVpnState(
    val packageName: String = "",
    val serviceComponent: String = "",
    val interfaceName: String = "",
    val wasAlwaysOn: Boolean = false,
    val wasLockdown: Boolean = false,
    val isLegacy: Boolean = false,
    val disconnectedOnSsid: String? = null,
    val disconnectedAtMillis: Long = System.currentTimeMillis(),
) {
    val hasTarget: Boolean
        get() = packageName.isNotBlank() || serviceComponent.isNotBlank() || interfaceName.isNotBlank() || isLegacy

    val displayLabel: String
        get() = when {
            packageName.isNotBlank() -> packageName
            isLegacy -> "[Legacy VPN]"
            interfaceName.isNotBlank() -> interfaceName
            else -> "VPN"
        }

    companion object {
        fun fromActive(info: ActiveVpnInfo, ssid: String?, nowMillis: Long = System.currentTimeMillis()): SavedVpnState =
            SavedVpnState(
                packageName = info.packageName,
                serviceComponent = info.serviceComponent,
                interfaceName = info.interfaceName,
                wasAlwaysOn = info.isAlwaysOn,
                wasLockdown = info.isLockdown,
                isLegacy = info.isLegacy,
                disconnectedOnSsid = ssid,
                disconnectedAtMillis = nowMillis,
            )
    }
}

/**
 * Root-backed VPN detector, disconnector, and restorer.
 *
 * Uses Android system connectivity state, `dumpsys connectivity`, `dumpsys vpn_management`,
 * `dumpsys activity services`, and `settings get secure always_on_vpn_*` to identify the active
 * VPN app/service without hardcoding any specific vendor app.
 */
object VpnController {

    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val COMPONENT_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+$")
    private val IFACE_REGEX = Regex("^[A-Za-z0-9._-]{1,15}$")
    private val CONN_IFACE_REGEX = Regex("""InterfaceName:\s*([A-Za-z0-9._-]{1,15})""")
    private val MGR_PACKAGE_REGEX = Regex("""(?:mPackage|Package)\s*[:=]\s*([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)""")
    private val SVC_COMPONENT_REGEX = Regex("""\b([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+)\b""")

    fun isValidPackageName(value: String): Boolean = PACKAGE_REGEX.matches(value.trim())

    fun isValidComponent(value: String): Boolean = COMPONENT_REGEX.matches(value.trim())

    fun isValidInterface(value: String): Boolean = IFACE_REGEX.matches(value.trim())

    fun readConnectivityFallback(context: Context): Pair<Boolean, String> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false to ""
        return runCatching {
            @Suppress("DEPRECATION")
            val networks = cm.allNetworks
            for (network in networks) {
                val caps = cm.getNetworkCapabilities(network) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    val iface = cm.getLinkProperties(network)?.interfaceName.orEmpty().trim()
                    return@runCatching true to iface
                }
            }
            false to ""
        }.getOrDefault(false to "")
    }

    fun buildInspectScript(): String = listOf(
        "#!/system/bin/sh",
        "export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\"",
        "if [ -x /system/bin/ip ]; then",
        "  ip() { /system/bin/ip \"\$@\"; }",
        "fi",
        "AON=\"\$(settings get secure always_on_vpn_app 2>/dev/null | tr -d '\\r\\n ')\"",
        "[ \"\$AON\" = \"null\" ] && AON=\"\"",
        "LD=\"\$(settings get secure always_on_vpn_lockdown 2>/dev/null | tr -d '\\r\\n ')\"",
        "[ \"\$LD\" = \"null\" ] && LD=\"\"",
        "echo \"ALWAYS_ON_APP=\$AON\"",
        "echo \"ALWAYS_ON_LOCKDOWN=\$LD\"",
        "IFACES=\"\$(ip -o link show 2>/dev/null | awk -F': ' '{print \$2}' | cut -d'@' -f1 | grep -E '^(tun|wg|ppp|tap)[0-9]*\$' || true)\"",
        "for IF in \$IFACES; do",
        "  FLAG=\"\$(ip link show dev \"\$IF\" 2>/dev/null | head -n1 || true)\"",
        "  case \"\$FLAG\" in",
        "    *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*)",
        "      echo \"VPN_IFACE=\$IF\"",
        "      ;;",
        "  esac",
        "done",
        "CONN_DUMP=\"\$(dumpsys connectivity 2>/dev/null || true)\"",
        "printf '%s\\n' \"\$CONN_DUMP\" | awk '",
        "  /type: VPN|TRANSPORT_VPN|TRANSPORTS: VPN|\\[VPN\\]/ { in_vpn=1; buf=\$0; next }",
        "  in_vpn && (/NetworkAgentInfo\\{|RequestId:/) && length(buf) > 0 { print \"VPN_CONN=\" buf; in_vpn=0; buf=\"\" }",
        "  in_vpn { buf = buf \" \" \$0; if (length(buf) > 1200) { print \"VPN_CONN=\" buf; in_vpn=0; buf=\"\" } }",
        "  END { if (in_vpn && length(buf) > 0) print \"VPN_CONN=\" buf }",
        "' | head -n 4",
        "VPN_DUMP=\"\$(dumpsys vpn_management 2>/dev/null | head -n 120 || true)\"",
        "if [ -n \"\$VPN_DUMP\" ]; then",
        "  printf '%s\\n' \"\$VPN_DUMP\" | grep -E 'mPackage|mConfig|mAlwaysOn|Legacy VPN|mInterface|Package:' | head -n 20 | while IFS= read -r L; do",
        "    echo \"VPN_MGR=\$L\"",
        "  done",
        "fi",
        "SVC_DUMP=\"\$(dumpsys activity services 2>/dev/null || true)\"",
        "printf '%s\\n' \"\$SVC_DUMP\" | awk '",
        "  /\\* ServiceRecord\\{/ { rec=\$0; action=\"\"; perm=\"\"; app=\"\"; next }",
        "  rec != \"\" && /intent=.*android\\.net\\.VpnService/ { action=\"1\" }",
        "  rec != \"\" && /permission=android\\.permission\\.BIND_VPN_SERVICE/ { perm=\"1\" }",
        "  rec != \"\" && /app=ProcessRecord/ { app=\"1\" }",
        "  rec != \"\" && /^ *\$/ {",
        "    if ((action == \"1\" || perm == \"1\") && app == \"1\") print \"VPN_SVC=\" rec",
        "    rec=\"\"; action=\"\"; perm=\"\"; app=\"\"",
        "  }",
        "  END { if (rec != \"\" && (action == \"1\" || perm == \"1\") && app == \"1\") print \"VPN_SVC=\" rec }",
        "' | head -n 8",
        "UIDS=\"\$(printf '%s\\n' \"\$CONN_DUMP\" | awk '/type: VPN|TRANSPORT_VPN|TRANSPORTS: VPN/ { in_v=1 } in_v { print } in_v && /\\}/ { in_v=0 }' | grep -oE '(ownerUid|mOwnerUid|uid)[=: ]+[0-9]+' | grep -oE '[0-9]+' | sort -u | head -n 4 || true)\"",
        "for UID in \$UIDS; do",
        "  if [ -n \"\$UID\" ] && [ \"\$UID\" != \"0\" ] && [ \"\$UID\" != \"1000\" ]; then",
        "    PKG=\"\$(cmd package list packages --uid \"\$UID\" 2>/dev/null | sed 's/^package://; s/ .*//' | head -n 1 || true)\"",
        "    [ -z \"\$PKG\" ] && PKG=\"\$(pm list packages -U 2>/dev/null | awk -v u=\"uid:\$UID\" '\$2==u { sub(/^package:/,\"\",\$1); print \$1; exit }' || true)\"",
        "    [ -n \"\$PKG\" ] && echo \"VPN_UID_PKG=\$UID:\$PKG\"",
        "  fi",
        "done",
    ).joinToString("\n")

    fun parseInspectOutput(
        output: String,
        connectivityFallbackActive: Boolean = false,
        connectivityFallbackIface: String = "",
        selfPackageName: String = "",
    ): ActiveVpnInfo {
        var alwaysOnApp = ""
        var alwaysOnLockdown = ""
        val interfaces = linkedSetOf<String>()
        val connLines = mutableListOf<String>()
        val mgrLines = mutableListOf<String>()
        val svcComponents = linkedSetOf<String>()
        val uidPackages = linkedSetOf<String>()

        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            val sep = line.indexOf('=')
            if (sep <= 0) return@forEach
            val key = line.substring(0, sep).trim()
            val value = line.substring(sep + 1).trim()
            if (value.isEmpty()) return@forEach
            when (key) {
                "ALWAYS_ON_APP" -> if (isValidPackageName(value)) alwaysOnApp = value
                "ALWAYS_ON_LOCKDOWN" -> alwaysOnLockdown = value
                "VPN_IFACE" -> if (isValidInterface(value)) interfaces.add(value)
                "VPN_CONN" -> {
                    connLines.add(value)
                    CONN_IFACE_REGEX.find(value)?.groupValues?.getOrNull(1)?.let { iface ->
                        if (isValidInterface(iface)) interfaces.add(iface)
                    }
                }
                "VPN_MGR" -> mgrLines.add(value)
                "VPN_SVC" -> {
                    SVC_COMPONENT_REGEX.findAll(value).forEach { m ->
                        val comp = m.groupValues[1]
                        val pkg = comp.substringBefore('/')
                        if (isValidComponent(comp) && pkg != selfPackageName) {
                            svcComponents.add(comp)
                        }
                    }
                }
                "VPN_UID_PKG" -> {
                    val pkg = value.substringAfter(':', "").trim()
                    if (isValidPackageName(pkg) && pkg != selfPackageName) {
                        uidPackages.add(pkg)
                    }
                }
            }
        }

        val fallbackIface = connectivityFallbackIface.trim().takeIf { isValidInterface(it) }.orEmpty()
        if (fallbackIface.isNotEmpty()) {
            interfaces.add(fallbackIface)
        }

        val hasTunnel = connectivityFallbackActive ||
            interfaces.isNotEmpty() ||
            connLines.isNotEmpty() ||
            uidPackages.isNotEmpty()

        if (!hasTunnel) {
            return ActiveVpnInfo(isActive = false)
        }

        val mgrPkg = mgrLines.firstNotNullOfOrNull { line ->
            MGR_PACKAGE_REGEX.find(line)?.groupValues?.getOrNull(1)
                ?.takeIf { isValidPackageName(it) && it != selfPackageName }
        }.orEmpty()

        val hasLegacyMarker = (connLines + mgrLines).any { it.contains("Legacy VPN", ignoreCase = true) }

        val svcPackages = svcComponents.map { it.substringBefore('/') }.distinct()
        val resolvedPackage = when {
            uidPackages.isNotEmpty() -> uidPackages.first()
            mgrPkg.isNotEmpty() -> mgrPkg
            alwaysOnApp.isNotEmpty() && svcPackages.contains(alwaysOnApp) -> alwaysOnApp
            svcPackages.isNotEmpty() -> svcPackages.first()
            alwaysOnApp.isNotEmpty() && alwaysOnApp != selfPackageName && !hasLegacyMarker -> alwaysOnApp
            else -> ""
        }

        val resolvedComponent = svcComponents.firstOrNull {
            resolvedPackage.isNotEmpty() && it.startsWith("$resolvedPackage/")
        } ?: if (resolvedPackage.isEmpty()) svcComponents.firstOrNull().orEmpty() else ""

        val isLegacy = resolvedPackage.isEmpty() && hasLegacyMarker
        val isAlwaysOn = alwaysOnApp.isNotEmpty() && resolvedPackage.isNotEmpty() && alwaysOnApp == resolvedPackage
        val isLockdown = isAlwaysOn && (alwaysOnLockdown == "1" || alwaysOnLockdown.equals("true", ignoreCase = true))

        return ActiveVpnInfo(
            isActive = true,
            interfaceName = interfaces.firstOrNull().orEmpty(),
            packageName = resolvedPackage,
            serviceComponent = resolvedComponent,
            isAlwaysOn = isAlwaysOn,
            isLockdown = isLockdown,
            isLegacy = isLegacy,
        )
    }

    fun buildDisconnectScript(
        info: ActiveVpnInfo,
        selfPackageName: String = "",
    ): Result<String> {
        val pkg = info.packageName.trim()
        val iface = info.interfaceName.trim()
        if (pkg.isNotEmpty() && (!isValidPackageName(pkg) || pkg == selfPackageName)) {
            return Result.failure(IllegalArgumentException("Invalid or protected VPN package: $pkg"))
        }
        if (iface.isNotEmpty() && !isValidInterface(iface)) {
            return Result.failure(IllegalArgumentException("Invalid VPN interface: $iface"))
        }

        val lines = mutableListOf(
            "#!/system/bin/sh",
            "export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\"",
            "if [ -x /system/bin/ip ]; then",
            "  ip() { /system/bin/ip \"\$@\"; }",
            "fi",
            "vpn_tunnel_up() {",
        )
        if (iface.isNotEmpty()) {
            lines += "  _F=\"\$(ip link show dev '$iface' 2>/dev/null | head -n1 || true)\""
            lines += "  case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) return 0 ;; esac"
            lines += "  return 1"
        } else {
            lines += "  for _IF in \$(ip -o link show 2>/dev/null | awk -F': ' '{print \$2}' | cut -d'@' -f1 | grep -E '^(tun|wg|ppp|tap)[0-9]*\$' || true); do"
            lines += "    _F=\"\$(ip link show dev \"\$_IF\" 2>/dev/null | head -n1 || true)\""
            lines += "    case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) return 0 ;; esac"
            lines += "  done"
            lines += "  return 1"
        }
        lines += "}"

        if (info.isAlwaysOn && pkg.isNotEmpty()) {
            lines += "settings delete secure always_on_vpn_app >/dev/null 2>&1 || settings put secure always_on_vpn_app '' >/dev/null 2>&1 || true"
            if (info.isLockdown) {
                lines += "settings delete secure always_on_vpn_lockdown >/dev/null 2>&1 || settings put secure always_on_vpn_lockdown 0 >/dev/null 2>&1 || true"
            }
            lines += "echo \"[INFO] 已临时暂停系统「始终开启的 VPN」($pkg)，断开当前 Wi-Fi 时将自动恢复\""
        }

        if (pkg.isNotEmpty()) {
            lines += "am force-stop '$pkg' >/dev/null 2>&1 || true"
            lines += "echo \"[OK] 已停止 VPN 应用: $pkg\""
        } else if (iface.isNotEmpty()) {
            lines += "ip link set dev '$iface' down 2>/dev/null || true"
            lines += "echo \"[INFO] 已尝试关闭 VPN 网卡: $iface（系统/旧版 VPN 无应用包名，断开 Wi-Fi 后可能需要手动重连）\""
        } else {
            lines += "echo \"[WARN] 未定位到具体 VPN 应用或隧道网卡\""
            return Result.success(lines.joinToString("\n"))
        }

        lines += "_WAIT=0"
        lines += "while [ \"\$_WAIT\" -lt 6 ] && vpn_tunnel_up; do"
        lines += "  sleep 0.5"
        lines += "  _WAIT=\$((_WAIT + 1))"
        lines += "done"
        lines += "if vpn_tunnel_up; then"
        lines += "  echo \"[WARN] 检测到 VPN 隧道仍处于活动状态（可能是内核级或独立守护进程代理）\""
        lines += "else"
        lines += "  echo \"[DONE] VPN 连接已断开\""
        lines += "fi"
        return Result.success(lines.joinToString("\n"))
    }

    fun buildRestoreScript(
        saved: SavedVpnState,
        selfPackageName: String = "",
    ): Result<String> {
        val pkg = saved.packageName.trim()
        val comp = saved.serviceComponent.trim()
        if (pkg.isNotEmpty() && (!isValidPackageName(pkg) || pkg == selfPackageName)) {
            return Result.failure(IllegalArgumentException("Invalid or protected VPN package: $pkg"))
        }
        if (comp.isNotEmpty()) {
            val compPkg = comp.substringBefore('/')
            if (!isValidComponent(comp) || compPkg == selfPackageName) {
                return Result.failure(IllegalArgumentException("Invalid or protected VPN component: $comp"))
            }
        }

        val lines = mutableListOf(
            "#!/system/bin/sh",
            "export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\"",
            "if [ -x /system/bin/ip ]; then",
            "  ip() { /system/bin/ip \"\$@\"; }",
            "fi",
            "vpn_is_up() {",
            "  for _IF in \$(ip -o link show 2>/dev/null | awk -F': ' '{print \$2}' | cut -d'@' -f1 | grep -E '^(tun|wg|ppp|tap)[0-9]*\$' || true); do",
            "    _F=\"\$(ip link show dev \"\$_IF\" 2>/dev/null | head -n1 || true)\"",
            "    case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) return 0 ;; esac",
            "  done",
            "  dumpsys connectivity 2>/dev/null | grep -qE 'type: VPN.*state: CONNECTED|TRANSPORTS: VPN' && return 0",
            "  return 1",
            "}",
            "if vpn_is_up; then",
            "  echo \"[OK] 检测到 VPN 已处于连接状态，无需重复恢复\"",
            "  exit 0",
            "fi",
        )

        if (saved.wasAlwaysOn && pkg.isNotEmpty()) {
            lines += "settings put secure always_on_vpn_app '$pkg' >/dev/null 2>&1 || true"
            if (saved.wasLockdown) {
                lines += "settings put secure always_on_vpn_lockdown 1 >/dev/null 2>&1 || true"
            }
            lines += "echo \"[INFO] 已恢复系统「始终开启的 VPN」设置: $pkg\""
            lines += "_WAIT=0"
            lines += "while [ \"\$_WAIT\" -lt 8 ]; do"
            lines += "  if vpn_is_up; then"
            lines += "    echo \"[DONE] VPN 已通过系统 Always-on 自动恢复连接: $pkg\""
            lines += "    exit 0"
            lines += "  fi"
            lines += "  sleep 0.5"
            lines += "  _WAIT=\$((_WAIT + 1))"
            lines += "done"
        }

        if (comp.isNotEmpty()) {
            lines += "am start-foreground-service -a android.net.VpnService -n '$comp' >/dev/null 2>&1 || am startservice -a android.net.VpnService -n '$comp' >/dev/null 2>&1 || true"
            lines += "echo \"[INFO] 已尝试重启 VPN 服务: $comp\""
            lines += "_WAIT=0"
            lines += "while [ \"\$_WAIT\" -lt 6 ]; do"
            lines += "  if vpn_is_up; then"
            lines += "    echo \"[DONE] VPN 服务已恢复连接: $comp\""
            lines += "    exit 0"
            lines += "  fi"
            lines += "  sleep 0.5"
            lines += "  _WAIT=\$((_WAIT + 1))"
            lines += "done"
        }

        if (pkg.isNotEmpty()) {
            lines += "LAUNCH=\"\$(cmd package resolve-activity --brief '$pkg' 2>/dev/null | tail -n 1 | tr -d '\\r\\n ' || true)\""
            lines += "case \"\$LAUNCH\" in"
            lines += "  */*)"
            lines += "    am start -n \"\$LAUNCH\" >/dev/null 2>&1 || true"
            lines += "    echo \"[INFO] 已拉起 VPN 应用主界面: \$LAUNCH（若未自动重连，建议开启系统「始终开启的 VPN」以实现无感自动重连）\""
            lines += "    ;;"
            lines += "  *)"
            lines += "    monkey -p '$pkg' -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true"
            lines += "    echo \"[INFO] 已尝试拉起 VPN 应用: $pkg（若未自动重连，建议开启系统「始终开启的 VPN」以实现无感自动重连）\""
            lines += "    ;;"
            lines += "esac"
        } else if (saved.isLegacy) {
            lines += "echo \"[WARN] 原 VPN 为系统旧版 VPN（[Legacy VPN]），无法通过命令行自动重连，请手动开启\""
        } else {
            lines += "echo \"[WARN] 未记录可恢复的 VPN 应用或服务信息\""
        }

        return Result.success(lines.joinToString("\n"))
    }

    suspend fun inspectActiveVpn(
        context: Context,
        rootShell: RootShell,
    ): ActiveVpnInfo {
        val (fallbackActive, fallbackIface) = readConnectivityFallback(context)
        val result = rootShell.execute(buildInspectScript(), timeoutSeconds = 10)
        return if (result.isSuccess) {
            parseInspectOutput(
                output = result.stdout,
                connectivityFallbackActive = fallbackActive,
                connectivityFallbackIface = fallbackIface,
                selfPackageName = context.packageName,
            )
        } else {
            ActiveVpnInfo(
                isActive = fallbackActive,
                interfaceName = fallbackIface,
            )
        }
    }
}

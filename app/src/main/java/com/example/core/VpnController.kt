package com.example.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

data class ActiveVpnInfo(
    val isActive: Boolean = false,
    val interfaceName: String = "",
    val packageName: String = "",
    val serviceComponent: String = "",
    val ownerPid: Int = 0,
    val ownerUid: Int = -1,
    val ownerCmdHint: String = "",
    val debugSummary: String = "",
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
    private val MGR_PACKAGE_REGEX = Regex("""(?:mPackage|packageName|Package)\s*[:=]\s*([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)""")
    private val MGR_IFACE_REGEX = Regex("""(?:mInterface|mInterfaceName|InterfaceName)\s*[:=]\s*([A-Za-z0-9._-]{1,15})""")
    private val SVC_COMPONENT_REGEX = Regex("""\b([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+)\b""")
    private val CMD_DATA_PKG_REGEX = Regex("""/(?:data/user/\d+|data/data|Android/data)/([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)/""")
    private val CMD_APP_PKG_REGEX = Regex("""/data/app/(?:~~[^/\s]+/)?([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)-""")
    private val CMD_PROC_PKG_REGEX = Regex("""^([A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z0-9_]+)+)(?::[A-Za-z0-9_]+)?(?:\s|$)""")
    private val PROTECTED_SYSTEM_PROCS = setOf(
        "init", "/init", "/system/bin/init",
        "system_server", "zygote", "zygote64", "usap32", "usap64",
        "surfaceflinger", "adbd", "netd", "vold", "lmkd",
        "servicemanager", "hwservicemanager", "vndservicemanager",
    )

    internal fun extractPackageFromCmdline(cmd: String, selfPackageName: String = ""): String {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty()) return ""
        val candidates = listOfNotNull(
            CMD_DATA_PKG_REGEX.find(trimmed)?.groupValues?.getOrNull(1),
            CMD_APP_PKG_REGEX.find(trimmed)?.groupValues?.getOrNull(1),
            CMD_PROC_PKG_REGEX.find(trimmed)?.groupValues?.getOrNull(1),
        )
        return candidates.firstOrNull { isValidPackageName(it) && it != selfPackageName }.orEmpty()
    }

    internal fun isProtectedSystemCommand(cmd: String): Boolean {
        val firstToken = cmd.trim().substringBefore(' ').trim()
        if (firstToken.isEmpty()) return false
        val baseName = firstToken.substringAfterLast('/')
        return firstToken in PROTECTED_SYSTEM_PROCS || baseName in PROTECTED_SYSTEM_PROCS
    }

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
        "# Detect UP TUN/TAP/WireGuard/PPP interfaces including custom-renamed ones (via /sys/class/net/*/tun_flags)",
        "FOUND_IFACES=\"\"",
        "for IF in \$(ip -o link show 2>/dev/null | awk -F': ' '{print \$2}' | cut -d'@' -f1); do",
        "  case \"\$IF\" in",
        "    lo|dummy*|wlan*|eth*|rmnet*|ccmni*|p2p*|rndis*|usb*) continue ;;",
        "  esac",
        "  IS_TUN=0",
        "  if [ -e \"/sys/class/net/\$IF/tun_flags\" ]; then",
        "    IS_TUN=1",
        "  else",
        "    case \"\$IF\" in",
        "      tun[0-9]*|wg[0-9]*|ppp[0-9]*|tap[0-9]*) IS_TUN=1 ;;",
        "    esac",
        "  fi",
        "  if [ \"\$IS_TUN\" -eq 1 ]; then",
        "    FLAG=\"\$(ip link show dev \"\$IF\" 2>/dev/null | head -n1 || true)\"",
        "    case \"\$FLAG\" in",
        "      *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*)",
        "        echo \"VPN_IFACE=\$IF\"",
        "        FOUND_IFACES=\"\$FOUND_IFACES \$IF\"",
        "        ;;",
        "    esac",
        "  fi",
        "done",
        "# Exact Linux kernel /proc/<pid>/fdinfo owner lookup for detected TUN interfaces (handles root-mode sing-box/mihomo/etc.)",
        "FOUND_TUN_FDS=\"\"",
        "if [ -n \"\$FOUND_IFACES\" ]; then",
        "  FOUND_TUN_FDS=\"\$(ls -l /proc/[0-9]*/fd 2>/dev/null | awk '",
        "    /^\\/proc\\/[0-9]+\\/fd:/ {",
        "      pid = \$0; sub(/^\\/proc\\//, \"\", pid); sub(/\\/fd:.*\$/, \"\", pid); next",
        "    }",
        "    \$NF ~ /(^|\\/)tun\$/ || \$0 ~ /-> \\/dev\\/(net\\/)?tun( \\(deleted\\))?\$/ || \$0 ~ /\\[tun\\]/ {",
        "      fd = \$(NF-2)",
        "      if (fd ~ /^[0-9]+\$/ && pid ~ /^[0-9]+\$/) print pid \":\" fd",
        "    }",
        "  ' | head -n 64 || true)\"",
        "  resolve_uid_pkg() {",
        "    _U=\"\$1\"",
        "    _P=\"\$(cmd package list packages --uid \"\$_U\" 2>/dev/null | sed 's/^package://; s/ .*//' | head -n 1 || true)\"",
        "    [ -z \"\$_P\" ] && _P=\"\$(pm list packages -U 2>/dev/null | awk -v u=\"uid:\$_U\" '\$2==u { sub(/^package:/,\"\",\$1); print \$1; exit }' || true)\"",
        "    printf '%s' \"\$_P\"",
        "  }",
        "  CANDIDATE_PKGS=\"\"",
        "  for IF in \$FOUND_IFACES; do",
        "    for PAIR in \$FOUND_TUN_FDS; do",
        "      PID=\"\${PAIR%%:*}\"",
        "      FDN=\"\${PAIR#*:}\"",
        "      [ -r \"/proc/\$PID/fdinfo/\$FDN\" ] || continue",
        "      if grep -qE \"^iff:[[:space:]]*\${IF}[[:space:]]*\$\" \"/proc/\$PID/fdinfo/\$FDN\" 2>/dev/null; then",
        "        echo \"TUN_OWNER_PID=\$IF:\$PID\"",
        "        UID_VAL=\"\$(awk '/^Uid:/ {print \$2; exit}' \"/proc/\$PID/status\" 2>/dev/null || true)\"",
        "        [ -n \"\$UID_VAL\" ] && echo \"TUN_OWNER_UID=\$IF:\$PID:\$UID_VAL\"",
        "        CMD_VAL=\"\$(tr '\\0' ' ' < \"/proc/\$PID/cmdline\" 2>/dev/null | tr -s ' ' | sed 's/^ //; s/ \$//' | cut -c1-180 || true)\"",
        "        [ -n \"\$CMD_VAL\" ] && echo \"TUN_OWNER_CMD=\$IF:\$PID:\$CMD_VAL\"",
        "        if [ -n \"\$UID_VAL\" ] && [ \"\$UID_VAL\" -ge 10000 ] 2>/dev/null; then",
        "          OPKG=\"\$(resolve_uid_pkg \"\$UID_VAL\")\"",
        "          if [ -n \"\$OPKG\" ]; then",
        "            echo \"TUN_OWNER_PKG=\$IF:\$PID:\$UID_VAL:\$OPKG\"",
        "            CANDIDATE_PKGS=\"\$CANDIDATE_PKGS \$OPKG\"",
        "          fi",
        "        fi",
        "        CUR=\"\$PID\"",
        "        HOPS=0",
        "        while [ \"\$HOPS\" -lt 4 ]; do",
        "          PP=\"\$(awk '/^PPid:/ {print \$2; exit}' \"/proc/\$CUR/status\" 2>/dev/null || true)\"",
        "          [ -z \"\$PP\" ] || [ \"\$PP\" -le 1 ] 2>/dev/null && break",
        "          PU=\"\$(awk '/^Uid:/ {print \$2; exit}' \"/proc/\$PP/status\" 2>/dev/null || true)\"",
        "          PC=\"\$(tr '\\0' ' ' < \"/proc/\$PP/cmdline\" 2>/dev/null | tr -s ' ' | sed 's/^ //; s/ \$//' | cut -c1-160 || true)\"",
        "          [ -n \"\$PC\" ] && echo \"TUN_OWNER_CMD=\$IF:\$PP:\$PC\"",
        "          if [ -n \"\$PU\" ] && [ \"\$PU\" -ge 10000 ] 2>/dev/null; then",
        "            PPKG=\"\$(resolve_uid_pkg \"\$PU\")\"",
        "            if [ -n \"\$PPKG\" ]; then",
        "              echo \"TUN_OWNER_PKG=\$IF:\$PP:\$PU:\$PPKG\"",
        "              CANDIDATE_PKGS=\"\$CANDIDATE_PKGS \$PPKG\"",
        "            fi",
        "            break",
        "          fi",
        "          CUR=\"\$PP\"",
        "          HOPS=\$((HOPS + 1))",
        "        done",
        "      fi",
        "    done",
        "  done",
        "fi",
        "# Collect complete active VPN NetworkAgentInfo blocks (compatible with Android 7-16 formats)",
        "CONN_DUMP=\"\$(dumpsys connectivity 2>/dev/null || true)\"",
        "IFACE_RE=\"\$(printf '%s' \"\$FOUND_IFACES\" | awk '{for(i=1;i<=NF;i++) if(\$i!=\"\") s=(s==\"\"?\$i:s\"|\"\$i)} END{print s}')\"",
        "VPN_BLOCKS=\"\$(printf '%s\\n' \"\$CONN_DUMP\" | awk -v ifre=\"\$IFACE_RE\" '",
        "  function flush_block() {",
        "    if (block != \"\") {",
        "      b = tolower(block)",
        "      if (b !~ /state: disconnected|ni\\{vpn disconnected/) {",
        "        if (b ~ /type: vpn.*connected/ || b ~ /ni\\{vpn connected/ || b ~ /transports:[[:space:]]*([a-z0-9_]+\\|)*vpn([^a-z0-9_]|$)/ || b ~ /transport_vpn/) {",
        "          print block",
        "        } else if (ifre != \"\" && b ~ (\"interfacename:[[:space:]]*(\" tolower(ifre) \")([^a-z0-9_.-]|\$)\")) {",
        "          print block",
        "        }",
        "      }",
        "    }",
        "    block = \"\"",
        "  }",
        "  /^[[:space:]]*NetworkAgentInfo\\{/ { flush_block(); block = \$0; next }",
        "  block != \"\" {",
        "    if (\$0 ~ /^[[:space:]]*\$/) { flush_block() }",
        "    else if (length(block) < 6144) { block = block \" \" \$0 }",
        "  }",
        "  END { flush_block() }",
        "' | head -n 4 || true)\"",
        "if [ -n \"\$VPN_BLOCKS\" ]; then",
        "  printf '%s\\n' \"\$VPN_BLOCKS\" | while IFS= read -r VL; do",
        "    [ -n \"\$VL\" ] && echo \"VPN_CONN=\$VL\"",
        "  done",
        "fi",
        "# Inspect dumpsys vpn_management (Android 11+) and fallback dumpsys vpn",
        "VPN_DUMP=\"\$(dumpsys vpn_management 2>/dev/null | head -n 160 || true)\"",
        "[ -z \"\$VPN_DUMP\" ] && VPN_DUMP=\"\$(dumpsys vpn 2>/dev/null | head -n 120 || true)\"",
        "if [ -n \"\$VPN_DUMP\" ]; then",
        "  printf '%s\\n' \"\$VPN_DUMP\" | grep -E 'mPackage|packageName|mConfig|mAlwaysOn|Legacy VPN|mInterface|Package:' | head -n 24 | while IFS= read -r L; do",
        "    echo \"VPN_MGR=\$L\"",
        "  done",
        "fi",
        "# Inspect running VPN services and foreground/started proxy services",
        "SVC_DUMP=\"\$(dumpsys activity services 2>/dev/null || true)\"",
        "printf '%s\\n' \"\$SVC_DUMP\" | awk '",
        "  function flush_svc() {",
        "    if (rec != \"\" && running == \"1\") {",
        "      if (action == \"1\" || perm == \"1\" || name_vpn == \"1\") print \"VPN_SVC=\" rec",
        "      else if (name_proxy == \"1\") print \"APP_SVC=\" rec",
        "    }",
        "    rec=\"\"; action=\"\"; perm=\"\"; name_vpn=\"\"; name_proxy=\"\"; running=\"\"",
        "  }",
        "  /\\* ServiceRecord\\{/ {",
        "    flush_svc(); rec=\$0; tl=tolower(\$0)",
        "    if (tl ~ /vpnservice/) name_vpn=\"1\"",
        "    if (tl ~ /(proxyservice|boxservice|coreservice|tunservice|clashservice|mihomoservice|singboxservice|v2rayservice|xrayservice)/) name_proxy=\"1\"",
        "    next",
        "  }",
        "  rec != \"\" && /intent=.*android\\.net\\.VpnService/ { action=\"1\" }",
        "  rec != \"\" && /permission=android\\.permission\\.BIND_VPN_SERVICE/ { perm=\"1\" }",
        "  rec != \"\" && /(app=ProcessRecord|isForeground=true|startRequested=true)/ { running=\"1\" }",
        "  rec != \"\" && /^[[:space:]]*\$/ { flush_svc() }",
        "  END { flush_svc() }",
        "' | head -n 16",
        "# Resolve VPN owner UID from matched NetworkAgentInfo blocks (handles OwnerUid / ownerUid / mOwnerUid / AdminUids / AdministratorUids)",
        "UIDS=\"\$(printf '%s\\n' \"\$VPN_BLOCKS\" | grep -oE '([Oo]wner[Uu]id|mOwnerUid|[Aa]dmin(istrator)?[Uu]ids)[=: \\[]+[0-9]+' | grep -oE '[0-9]+' | sort -u | head -n 4 || true)\"",
        "for UID in \$UIDS; do",
        "  if [ -n \"\$UID\" ] && [ \"\$UID\" != \"0\" ] && [ \"\$UID\" != \"1000\" ]; then",
        "    PKG=\"\$(cmd package list packages --uid \"\$UID\" 2>/dev/null | sed 's/^package://; s/ .*//' | head -n 1 || true)\"",
        "    [ -z \"\$PKG\" ] && PKG=\"\$(pm list packages -U 2>/dev/null | awk -v u=\"uid:\$UID\" '\$2==u { sub(/^package:/,\"\",\$1); print \$1; exit }' || true)\"",
        "    if [ -n \"\$PKG\" ]; then",
        "      echo \"VPN_UID_PKG=\$UID:\$PKG\"",
        "      CANDIDATE_PKGS=\"\$CANDIDATE_PKGS \$PKG\"",
        "    fi",
        "  fi",
        "done",
        "# Query running services directly for resolved candidate packages (catches custom service class names)",
        "if [ -n \"\$CANDIDATE_PKGS\" ]; then",
        "  for CP in \$(printf '%s' \"\$CANDIDATE_PKGS\" | tr ' ' '\\n' | sort -u | head -n 4); do",
        "    [ -n \"\$CP\" ] || continue",
        "    dumpsys activity services \"\$CP\" 2>/dev/null | awk '",
        "      function flush_ps() {",
        "        if (rec != \"\" && running == \"1\") print \"PKG_SVC=\" rec",
        "        rec=\"\"; running=\"\"",
        "      }",
        "      /\\* ServiceRecord\\{/ { flush_ps(); rec=\$0; next }",
        "      rec != \"\" && /(app=ProcessRecord|isForeground=true|startRequested=true)/ { running=\"1\" }",
        "      rec != \"\" && /^[[:space:]]*\$/ { flush_ps() }",
        "      END { flush_ps() }",
        "    ' | head -n 8 || true",
        "  done",
        "fi",
        "TUN_FD_CNT=\"\$(printf '%s\\n' \"\$FOUND_TUN_FDS\" | grep -c ':' || true)\"",
        "CONN_CNT=\"\$(printf '%s\\n' \"\$VPN_BLOCKS\" | grep -c '.' || true)\"",
        "echo \"VPN_DEBUG=conn=\$CONN_CNT,tun_fd=\$TUN_FD_CNT\"",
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
        val appSvcComponents = linkedSetOf<String>()
        val pkgSvcComponents = linkedSetOf<String>()
        val uidPackages = linkedSetOf<String>()
        val ownerPids = linkedSetOf<Int>()
        val ownerUidByPid = mutableMapOf<Int, Int>()
        val ownerCmdByPid = mutableMapOf<Int, String>()
        val ownerPackages = linkedSetOf<String>()
        val cmdPackages = linkedSetOf<String>()
        val debugParts = mutableListOf<String>()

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
                "TUN_OWNER_PID" -> {
                    val iface = value.substringBefore(':').trim()
                    val pid = value.substringAfter(':', "").trim().toIntOrNull()
                    if (isValidInterface(iface)) interfaces.add(iface)
                    if (pid != null && pid > 1) ownerPids.add(pid)
                }
                "TUN_OWNER_UID" -> {
                    val parts = value.split(':')
                    val pid = parts.getOrNull(1)?.trim()?.toIntOrNull()
                    val uid = parts.getOrNull(2)?.trim()?.toIntOrNull()
                    if (pid != null && uid != null) ownerUidByPid[pid] = uid
                }
                "TUN_OWNER_CMD" -> {
                    val first = value.indexOf(':')
                    val second = if (first >= 0) value.indexOf(':', first + 1) else -1
                    if (first > 0 && second > first) {
                        val pid = value.substring(first + 1, second).trim().toIntOrNull()
                        val cmd = value.substring(second + 1).trim()
                        if (pid != null && cmd.isNotEmpty()) {
                            ownerCmdByPid[pid] = cmd
                            val extracted = extractPackageFromCmdline(cmd, selfPackageName)
                            if (extracted.isNotEmpty()) cmdPackages.add(extracted)
                        }
                    }
                }
                "TUN_OWNER_PKG" -> {
                    val parts = value.split(':')
                    val pkg = parts.getOrNull(3)?.trim().orEmpty()
                    if (isValidPackageName(pkg) && pkg != selfPackageName) {
                        ownerPackages.add(pkg)
                    }
                }
                "VPN_CONN" -> {
                    connLines.add(value)
                    CONN_IFACE_REGEX.find(value)?.groupValues?.getOrNull(1)?.let { iface ->
                        if (isValidInterface(iface)) interfaces.add(iface)
                    }
                }
                "VPN_MGR" -> {
                    mgrLines.add(value)
                    MGR_IFACE_REGEX.find(value)?.groupValues?.getOrNull(1)?.let { iface ->
                        if (isValidInterface(iface)) interfaces.add(iface)
                    }
                }
                "VPN_SVC" -> {
                    SVC_COMPONENT_REGEX.findAll(value).forEach { m ->
                        val comp = m.groupValues[1]
                        val pkg = comp.substringBefore('/')
                        if (isValidComponent(comp) && pkg != selfPackageName) {
                            svcComponents.add(comp)
                        }
                    }
                }
                "APP_SVC" -> {
                    SVC_COMPONENT_REGEX.findAll(value).forEach { m ->
                        val comp = m.groupValues[1]
                        val pkg = comp.substringBefore('/')
                        if (isValidComponent(comp) && pkg != selfPackageName) {
                            appSvcComponents.add(comp)
                        }
                    }
                }
                "PKG_SVC" -> {
                    SVC_COMPONENT_REGEX.findAll(value).forEach { m ->
                        val comp = m.groupValues[1]
                        val pkg = comp.substringBefore('/')
                        if (isValidComponent(comp) && pkg != selfPackageName) {
                            pkgSvcComponents.add(comp)
                        }
                    }
                }
                "VPN_UID_PKG" -> {
                    val pkg = value.substringAfter(':', "").trim()
                    if (isValidPackageName(pkg) && pkg != selfPackageName) {
                        uidPackages.add(pkg)
                    }
                }
                "VPN_DEBUG" -> debugParts.add(value)
            }
        }

        val fallbackIface = connectivityFallbackIface.trim().takeIf { isValidInterface(it) }.orEmpty()
        if (fallbackIface.isNotEmpty()) {
            interfaces.add(fallbackIface)
        }

        val hasTunnel = connectivityFallbackActive ||
            interfaces.isNotEmpty() ||
            connLines.isNotEmpty() ||
            uidPackages.isNotEmpty() ||
            ownerPids.isNotEmpty()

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
            ownerPackages.isNotEmpty() -> ownerPackages.first()
            cmdPackages.isNotEmpty() -> cmdPackages.first()
            mgrPkg.isNotEmpty() -> mgrPkg
            alwaysOnApp.isNotEmpty() && svcPackages.contains(alwaysOnApp) -> alwaysOnApp
            svcPackages.isNotEmpty() -> svcPackages.first()
            alwaysOnApp.isNotEmpty() && alwaysOnApp != selfPackageName && !hasLegacyMarker -> alwaysOnApp
            else -> ""
        }

        val excludedSvcKeywords = listOf(
            "tileservice", "jobservice", "workmanager", "firebase", "measurement",
            "profileinstaller", "diagnostics", "room.", "appcompat", "systemjobservice",
        )
        val preferredPkgSvc = pkgSvcComponents
            .filter { it.startsWith("$resolvedPackage/") }
            .filterNot { comp ->
                val lower = comp.lowercase()
                excludedSvcKeywords.any { lower.contains(it) }
            }
            .sortedByDescending { comp ->
                val lower = comp.lowercase()
                when {
                    lower.contains("vpnservice") -> 4
                    lower.contains("proxyservice") || lower.contains("boxservice") || lower.contains("tunservice") -> 3
                    lower.contains("vpn") || lower.contains("proxy") || lower.contains("core") || lower.contains("box") || lower.contains("bg.") -> 2
                    else -> 1
                }
            }

        val allSvcCandidates = svcComponents + appSvcComponents + pkgSvcComponents
        val resolvedComponent = when {
            resolvedPackage.isNotEmpty() -> {
                svcComponents.firstOrNull { it.startsWith("$resolvedPackage/") }
                    ?: appSvcComponents.firstOrNull { it.startsWith("$resolvedPackage/") }
                    ?: preferredPkgSvc.firstOrNull()
                    ?: ""
            }
            else -> svcComponents.firstOrNull().orEmpty()
        }

        val safeOwnerPid = ownerPids.firstOrNull { pid ->
            val cmd = ownerCmdByPid[pid].orEmpty()
            pid > 1 && !isProtectedSystemCommand(cmd)
        } ?: 0
        val ownerUid = if (safeOwnerPid > 0) ownerUidByPid[safeOwnerPid] ?: -1 else -1
        val ownerCmdHint = if (safeOwnerPid > 0) ownerCmdByPid[safeOwnerPid].orEmpty().take(80) else ""

        val debugSummary = buildString {
            if (debugParts.isNotEmpty()) append(debugParts.joinToString(","))
            if (isNotEmpty()) append(",")
            append("mgr=${mgrLines.size},vsvc=${svcComponents.size},asvc=${allSvcCandidates.size - svcComponents.size}")
            if (ownerCmdHint.isNotEmpty()) {
                append(",cmd=${ownerCmdHint.replace('\n', ' ').take(60)}")
            }
        }

        val isLegacy = resolvedPackage.isEmpty() && safeOwnerPid == 0 && hasLegacyMarker
        val isAlwaysOn = alwaysOnApp.isNotEmpty() && resolvedPackage.isNotEmpty() && alwaysOnApp == resolvedPackage
        val isLockdown = isAlwaysOn && (alwaysOnLockdown == "1" || alwaysOnLockdown.equals("true", ignoreCase = true))

        return ActiveVpnInfo(
            isActive = true,
            interfaceName = interfaces.firstOrNull().orEmpty(),
            packageName = resolvedPackage,
            serviceComponent = resolvedComponent,
            ownerPid = safeOwnerPid,
            ownerUid = ownerUid,
            ownerCmdHint = ownerCmdHint,
            debugSummary = debugSummary,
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
        val comp = info.serviceComponent.trim()
        val iface = info.interfaceName.trim()
        val ownerPid = info.ownerPid
        if (pkg.isNotEmpty() && (!isValidPackageName(pkg) || pkg == selfPackageName)) {
            return Result.failure(IllegalArgumentException("Invalid or protected VPN package: $pkg"))
        }
        if (comp.isNotEmpty()) {
            val compPkg = comp.substringBefore('/')
            if (!isValidComponent(comp) || compPkg == selfPackageName) {
                return Result.failure(IllegalArgumentException("Invalid or protected VPN component: $comp"))
            }
        }
        if (iface.isNotEmpty() && !isValidInterface(iface)) {
            return Result.failure(IllegalArgumentException("Invalid VPN interface: $iface"))
        }
        if (ownerPid < 0 || ownerPid == 1) {
            return Result.failure(IllegalArgumentException("Invalid or protected VPN owner PID: $ownerPid"))
        }

        val safeDebug = info.debugSummary
            .replace('\\', '/')
            .replace('"', '\'')
            .replace('$', '_')
            .replace('`', '_')
            .take(160)
        val lines = mutableListOf(
            "#!/system/bin/sh",
            "export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\"",
            "if [ -x /system/bin/ip ]; then",
            "  ip() { /system/bin/ip \"\$@\"; }",
            "fi",
            "echo \"[INFO] VPN 检测详情: iface=${iface.ifBlank { "unknown" }} pkg=${pkg.ifBlank { "unknown" }} comp=${comp.ifBlank { "none" }} pid=${if (ownerPid > 1) ownerPid else 0} uid=${info.ownerUid} alwaysOn=${if (info.isAlwaysOn) "1" else "0"} legacy=${if (info.isLegacy) "1" else "0"}\"",
        )
        if (pkg.isEmpty() && ownerPid <= 1 && safeDebug.isNotEmpty()) {
            lines += "echo \"[INFO] 诊断线索: $safeDebug\""
        }
        lines += listOf(
            "vpn_tunnel_up() {",
        )
        if (iface.isNotEmpty()) {
            lines += "  _F=\"\$(ip link show dev '$iface' 2>/dev/null | head -n1 || true)\""
            lines += "  case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) return 0 ;; esac"
            lines += "  return 1"
        } else {
            lines += "  for _IF in \$(ip -o link show 2>/dev/null | awk -F': ' '{print \$2}' | cut -d'@' -f1); do"
            lines += "    if [ -e \"/sys/class/net/\$_IF/tun_flags\" ]; then"
            lines += "      _F=\"\$(ip link show dev \"\$_IF\" 2>/dev/null | head -n1 || true)\""
            lines += "      case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) return 0 ;; esac"
            lines += "    else"
            lines += "      case \"\$_IF\" in tun[0-9]*|wg[0-9]*|ppp[0-9]*|tap[0-9]*)"
            lines += "        _F=\"\$(ip link show dev \"\$_IF\" 2>/dev/null | head -n1 || true)\""
            lines += "        case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) return 0 ;; esac"
            lines += "        ;;"
            lines += "      esac"
            lines += "    fi"
            lines += "  done"
            lines += "  return 1"
        }
        lines += "}"

        // Safe helper to terminate a verified root-owned TUN holder process if am force-stop cannot reach UID 0.
        lines += "stop_owner_pid() {"
        lines += "  _P=\"\$1\""
        lines += "  [ \"\$_P\" -gt 1 ] 2>/dev/null || return 0"
        lines += "  [ -r \"/proc/\$_P/cmdline\" ] || return 0"
        lines += "  _CMD=\"\$(tr '\\0' ' ' < \"/proc/\$_P/cmdline\" 2>/dev/null || true)\""
        lines += "  _FIRST=\"\${_CMD%% *}\""
        lines += "  case \"\${_FIRST##*/}\" in"
        lines += "    ''|init|system_server|zygote|zygote64|usap32|usap64|surfaceflinger|adbd|netd|vold|lmkd|servicemanager|hwservicemanager|vndservicemanager) return 0 ;;"
        lines += "  esac"
        if (selfPackageName.isNotBlank()) {
            lines += "  case \"\$_CMD\" in *'$selfPackageName'*) return 0 ;; esac"
        }
        lines += "  kill -TERM \"\$_P\" 2>/dev/null || true"
        lines += "  _W=0"
        lines += "  while [ \"\$_W\" -lt 4 ] && kill -0 \"\$_P\" 2>/dev/null; do"
        lines += "    sleep 0.5"
        lines += "    _W=\$((_W + 1))"
        lines += "  done"
        lines += "  if kill -0 \"\$_P\" 2>/dev/null; then"
        lines += "    kill -KILL \"\$_P\" 2>/dev/null || true"
        lines += "  fi"
        lines += "}"

        if (info.isAlwaysOn && pkg.isNotEmpty()) {
            lines += "settings delete secure always_on_vpn_app >/dev/null 2>&1 || settings put secure always_on_vpn_app '' >/dev/null 2>&1 || true"
            if (info.isLockdown) {
                lines += "settings delete secure always_on_vpn_lockdown >/dev/null 2>&1 || settings put secure always_on_vpn_lockdown 0 >/dev/null 2>&1 || true"
            }
            lines += "echo \"[INFO] 已临时暂停系统「始终开启的 VPN」($pkg)，断开当前 Wi-Fi 时将自动恢复\""
        }

        if (pkg.isNotEmpty()) {
            if (comp.isNotEmpty()) {
                lines += "am stopservice -n '$comp' >/dev/null 2>&1 || true"
            }
            lines += "am force-stop '$pkg' >/dev/null 2>&1 || true"
            lines += "echo \"[OK] 已停止 VPN 应用: $pkg\""
            if (ownerPid > 1) {
                lines += "sleep 0.4"
                lines += "if kill -0 '$ownerPid' 2>/dev/null; then"
                lines += "  stop_owner_pid '$ownerPid'"
                lines += "  echo \"[OK] 已终止残留 TUN 进程: PID=$ownerPid\""
                lines += "fi"
            }
        } else if (ownerPid > 1) {
            lines += "stop_owner_pid '$ownerPid'"
            lines += "echo \"[OK] 已终止持有 ${iface.ifBlank { "TUN" }} 的进程: PID=$ownerPid\""
        } else if (iface.isNotEmpty()) {
            lines += "ip link set dev '$iface' down 2>/dev/null || true"
            lines += "echo \"[WARN] 未解析到 VPN 应用包名，仅关闭了网卡 $iface（VPN 应用界面可能仍显示运行；断开 Wi-Fi 后可能需要手动重连）\""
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
        val iface = saved.interfaceName.trim()
        if (pkg.isNotEmpty() && (!isValidPackageName(pkg) || pkg == selfPackageName)) {
            return Result.failure(IllegalArgumentException("Invalid or protected VPN package: $pkg"))
        }
        if (comp.isNotEmpty()) {
            val compPkg = comp.substringBefore('/')
            if (!isValidComponent(comp) || compPkg == selfPackageName) {
                return Result.failure(IllegalArgumentException("Invalid or protected VPN component: $comp"))
            }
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
            "_VPN_UP_REASON=\"\"",
            "vpn_is_up() {",
            "  _VPN_UP_REASON=\"\"",
        )
        if (iface.isNotEmpty()) {
            lines += "  _F=\"\$(ip link show dev '$iface' 2>/dev/null | head -n1 || true)\""
            lines += "  case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) _VPN_UP_REASON=\"iface:$iface\"; return 0 ;; esac"
        }
        lines += listOf(
            "  for _IF in \$(ip -o link show 2>/dev/null | awk -F': ' '{print \$2}' | cut -d'@' -f1); do",
            "    case \"\$_IF\" in",
            "      lo|dummy*|wlan*|eth*|rmnet*|ccmni*|p2p*|rndis*|usb*|sit*|ip6tnl*|gre*) continue ;;",
            "    esac",
            "    if [ -e \"/sys/class/net/\$_IF/tun_flags\" ]; then",
            "      _F=\"\$(ip link show dev \"\$_IF\" 2>/dev/null | head -n1 || true)\"",
            "      case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) _VPN_UP_REASON=\"tun:\$_IF\"; return 0 ;; esac",
            "    else",
            "      case \"\$_IF\" in tun[0-9]*|wg[0-9]*|ppp[0-9]*|tap[0-9]*)",
            "        _F=\"\$(ip link show dev \"\$_IF\" 2>/dev/null | head -n1 || true)\"",
            "        case \"\$_F\" in *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*) _VPN_UP_REASON=\"tun:\$_IF\"; return 0 ;; esac",
            "        ;;",
            "      esac",
            "    fi",
            "  done",
            "  # Check ONLY active NetworkAgentInfo blocks (never NetworkRequest/NetworkOffer/LocalLog which always mention Transports: VPN)",
            "  _ACTIVE_VPN_NAI=\"\$(dumpsys connectivity 2>/dev/null | awk '",
            "    function flush_b() {",
            "      if (b != \"\") {",
            "        l = tolower(b)",
            "        if (l !~ /state: disconnected|ni\\{vpn disconnected/ && (l ~ /type: vpn.*connected/ || l ~ /ni\\{vpn connected/ || l ~ /transports:[[:space:]]*([a-z0-9_]+\\|)*vpn([^a-z0-9_]|$)/ || l ~ /transport_vpn/)) {",
            "          print \"1\"; exit",
            "        }",
            "      }",
            "      b = \"\"",
            "    }",
            "    /^[[:space:]]*NetworkAgentInfo\\{/ { flush_b(); b = \$0; next }",
            "    b != \"\" {",
            "      if (\$0 ~ /^[[:space:]]*\$/) flush_b()",
            "      else if (length(b) < 6144) b = b \" \" \$0",
            "    }",
            "    END { flush_b() }",
            "  ' || true)\"",
            "  if [ \"\$_ACTIVE_VPN_NAI\" = \"1\" ]; then",
            "    _VPN_UP_REASON=\"conn:vpn\"",
            "    return 0",
            "  fi",
            "  return 1",
            "}",
            "if vpn_is_up; then",
            "  echo \"[OK] 检测到 VPN 已处于连接状态（\$_VPN_UP_REASON），无需重复恢复\"",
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
            val startCmd = if (comp.contains("vpn", ignoreCase = true)) {
                "am start-foreground-service -a android.net.VpnService -n '$comp' >/dev/null 2>&1 || am startservice -a android.net.VpnService -n '$comp' >/dev/null 2>&1 || true"
            } else {
                "am start-foreground-service -n '$comp' >/dev/null 2>&1 || am startservice -n '$comp' >/dev/null 2>&1 || true"
            }
            lines += startCmd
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

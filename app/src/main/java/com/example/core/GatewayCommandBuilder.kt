package com.example.core

/**
 * Generates injection-safe Root shell scripts for Android policy-routing & DNS overrides.
 * Every interpolated token is strictly validated via [IpValidator] before being emitted.
 *
 * Note: On Android 10+, `ndc resolver setnetdns` was removed (`500 0 Command not recognized`).
 * When `ndc` is unavailable/rejected, we fall back to a dedicated reversible `GWSW_DNS`
 * iptables/ip6tables NAT OUTPUT redirect chain so DNS switching actually takes effect at the kernel level.
 */
object GatewayCommandBuilder {

    const val NAT_CHAIN_NAME = "GWSW_DNS"
    const val AUTO_INTERFACE = "auto"
    const val SERVICE_D_DIR = "/data/adb/service.d"
    const val SERVICE_D_SCRIPT_PATH = "/data/adb/service.d/99-gateway-switch.sh"
    const val SERVICE_D_LOG_PATH = "/data/adb/gateway-switch.log"
    const val DEFAULT_MONITOR_SERVICE_CLASS = "com.example.service.WifiMonitorService"
    const val DEFAULT_MONITOR_START_ACTION = "com.example.action.START_WIFI_MONITOR"
    private const val HEREDOC_EOF = "__GWSW_SERVICE_D_EOF__"
    private val COMPONENT_ID_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    fun isAutoInterface(name: String): Boolean =
        name.trim().equals(AUTO_INTERFACE, ignoreCase = true)

    private fun shellSingleQuote(value: String): String =
        "'${value.replace("'", "'\\''")}'"

    private fun isWifiInterfaceName(iface: String): Boolean {
        val lower = iface.trim().lowercase()
        return lower.startsWith("wlan") ||
            lower.startsWith("wifi") ||
            lower.startsWith("wlp") ||
            lower.startsWith("wls") ||
            lower.startsWith("wlo") ||
            lower.startsWith("wlx") ||
            lower.startsWith("mlan") ||
            lower.startsWith("swlan")
    }

    /**
     * Emits a POSIX shell helper `detect_active_lan_iface` that finds the active non-cellular,
     * non-VPN LAN interface regardless of vendor/kernel naming (e.g. wlan*, eth*, enp*, enx*,
     * ens*, eno*, wlp*, mlan*, swlan*, usb*, rndis*, lan*, br*).
     */
    private fun buildDetectActiveLanIfaceHelper(): List<String> = listOf(
        "is_lan_iface() {",
        "  case \"\$1\" in",
        "    ''|lo|dummy*|rmnet*|r_rmnet*|rev_rmnet*|ccmni*|pdp*|clat*|v4-*|vgate*|epdg*|ims*|qmap*|p2p*|wlan_p2p*|wigig*|veth*|tun*|tap*|ppp*|ip_vti*|ip6_vti*|ip6tnl*|sit*|gre*|erspan*|teql*|ifb*|bond*|nflog*|nfqueue*|ipsec*|xfrm*|awdl*|wimax*|seth*)",
        "      return 1 ;;",
        "    *)",
        "      return 0 ;;",
        "  esac",
        "}",
        "detect_active_lan_iface() {",
        "  CAND=\"\$(dumpsys connectivity 2>/dev/null | awk '",
        "    /NetworkAgentInfo\\{/ { line=\$0; next }",
        "    /Transports:/ && line != \"\" { trans=\$0 }",
        "    /InterfaceName:/ {",
        "      iface=\"\"",
        "      if (match(\$0, /InterfaceName: [A-Za-z0-9._-]+/)) {",
        "        iface=substr(\$0, RSTART+15, RLENGTH-15)",
        "      }",
        "      if (iface != \"\" && (line ~ /WIFI|ETHERNET|USB/ || trans ~ /WIFI|ETHERNET|USB/) && line !~ /CELLULAR|VPN/ && trans !~ /CELLULAR|VPN/) {",
        "        print iface; exit",
        "      }",
        "    }",
        "  ' | tr -d '\\r\\n ')\"",
        "  if is_lan_iface \"\$CAND\"; then",
        "    echo \"\$CAND\"; return",
        "  fi",
        "  for CAND in \$(ip -4 route show table all default 2>/dev/null | awk '{for(i=1;i<=NF;i++) if(\$i==\"dev\") print \$(i+1)}'); do",
        "    if is_lan_iface \"\$CAND\"; then",
        "      echo \"\$CAND\"; return",
        "    fi",
        "  done",
        "  for CAND in \$(ip -6 route show table all default 2>/dev/null | awk '{for(i=1;i<=NF;i++) if(\$i==\"dev\") print \$(i+1)}'); do",
        "    if is_lan_iface \"\$CAND\"; then",
        "      echo \"\$CAND\"; return",
        "    fi",
        "  done",
        "  for CAND in \$(ip -4 addr show scope global up 2>/dev/null | awk -F': ' '/^[0-9]+: /{name=\$2; sub(/@.*/, \"\", name); print name}'); do",
        "    if is_lan_iface \"\$CAND\"; then",
        "      echo \"\$CAND\"; return",
        "    fi",
        "  done",
        "  echo \"\"",
        "}",
    )

    fun buildApplyScript(
        profile: GatewayProfile,
        knownNetId: Int? = null,
        existingIpv4Dns: List<String> = emptyList(),
        existingIpv6Dns: List<String> = emptyList(),
        overrideInterfaceName: String? = null,
        kernelCapabilities: KernelCapabilities? = null,
    ): Result<String> {
        val errors = IpValidator.validateProfileMessages(profile)
        if (errors.isNotEmpty()) {
            return Result.failure(ProfileValidationException(errors.first()))
        }

        val cleanOverride = overrideInterfaceName?.trim()
        if (cleanOverride != null) {
            if (!IpValidator.isValidInterfaceName(cleanOverride) || isAutoInterface(cleanOverride)) {
                return Result.failure(IllegalArgumentException("目标网卡接口无效：$cleanOverride"))
            }
        }

        val selectedIfaces = IpValidator.parseInterfaceList(profile.interfaceName)
        val isDynamicAuto = cleanOverride == null && isAutoInterface(profile.interfaceName)
        val isMultiIface = cleanOverride == null && !isDynamicAuto && selectedIfaces.size > 1
        val singleIface = cleanOverride ?: selectedIfaces.first()
        val profileV4Dns = IpValidator.parseDnsList(profile.ipv4Dns)
        val profileV6Dns = if (profile.ipv6Enabled) IpValidator.parseDnsList(profile.ipv6Dns) else emptyList()
        val v4Dns = if (profileV4Dns.isNotEmpty()) profileV4Dns else existingIpv4Dns.filter { IpValidator.isValidIpv4(it) }
        val v6Dns = if (profileV6Dns.isNotEmpty()) profileV6Dns else existingIpv6Dns.filter { IpValidator.isValidIpv6(it) }
        val hasProfileDns = profileV4Dns.isNotEmpty() || profileV6Dns.isNotEmpty()
        val allDns = if (hasProfileDns) (v4Dns + v6Dns).distinct() else emptyList()
        val v4Gw = profile.ipv4Gateway.trim()
        val v6Gw = if (profile.ipv6Enabled) IpValidator.stripZoneId(profile.ipv6Gateway) else ""
        val sanitizedNetId = if (!isMultiIface) knownNetId?.takeIf { it > 0 } else null

        val lines = mutableListOf<String>()
        lines += "#!/system/bin/sh"
        lines += "# 方案: ${profile.name.replace("\n", " ").replace("\r", " ")}"
        lines += "set -e"
        lines += "# 优先使用 Android 原生 /system/bin/ip，避免 Magisk/KernelSU service.d 下 BusyBox ip 不支持大编号策略路由表 (如 1030)"
        lines += "export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\""
        lines += "if [ -x /system/bin/ip ]; then"
        lines += "  ip() { /system/bin/ip \"\$@\"; }"
        lines += "fi"
        lines += "# 查找 Android 策略路由对应的接口路由表（排除 main/local/default，并将数字 ID 解析为表名如 wlan0）"
        lines += "find_rt_tables_files() {"
        lines += "  for F in /data/misc/net/rt_tables /etc/iproute2/rt_tables /system/etc/iproute2/rt_tables /vendor/etc/iproute2/rt_tables; do"
        lines += "    [ -f \"\$F\" ] && echo \"\$F\""
        lines += "  done"
        lines += "}"
        lines += "resolve_table_name() {"
        lines += "  RAW=\"\$(printf '%s' \"\$1\" | tr -d '\\r\\n ')\""
        lines += "  case \"\$RAW\" in"
        lines += "    ''|local|main|default|unspec) echo \"\"; return ;;"
        lines += "  esac"
        lines += "  case \"\$RAW\" in"
        lines += "    *[!0-9]*)"
        lines += "      echo \"\$RAW\""
        lines += "      ;;"
        lines += "    *)"
        lines += "      for RT_FILE in \$(find_rt_tables_files); do"
        lines += "        MAPPED=\"\$(awk -v id=\"\$RAW\" '!/^[[:space:]]*#/ && \$1==id {print \$2; exit}' \"\$RT_FILE\" 2>/dev/null | tr -d '\\r\\n ')\""
        lines += "        if [ -n \"\$MAPPED\" ]; then echo \"\$MAPPED\"; return; fi"
        lines += "      done"
        lines += "      echo \"\$RAW\""
        lines += "      ;;"
        lines += "  esac"
        lines += "}"
        lines += "resolve_table_id() {"
        lines += "  RAW=\"\$(printf '%s' \"\$1\" | tr -d '\\r\\n ')\""
        lines += "  case \"\$RAW\" in"
        lines += "    ''|local|main|default|unspec) echo \"\"; return ;;"
        lines += "  esac"
        lines += "  case \"\$RAW\" in"
        lines += "    *[!0-9]*)"
        lines += "      for RT_FILE in \$(find_rt_tables_files); do"
        lines += "        MAPPED=\"\$(awk -v name=\"\$RAW\" '!/^[[:space:]]*#/ && \$2==name {print \$1; exit}' \"\$RT_FILE\" 2>/dev/null | tr -d '\\r\\n ')\""
        lines += "        if [ -n \"\$MAPPED\" ]; then echo \"\$MAPPED\"; return; fi"
        lines += "      done"
        lines += "      if [ \"\$RAW\" = \"\$IFACE\" ] && [ -r \"/sys/class/net/\$IFACE/ifindex\" ]; then"
        lines += "        IDX=\"\$(cat \"/sys/class/net/\$IFACE/ifindex\" 2>/dev/null | tr -d '\\r\\n ')\""
        lines += "        case \"\$IDX\" in"
        lines += "          ''|*[!0-9]*) ;;"
        lines += "          *) echo \"\$((IDX + 1000))\"; return ;;"
        lines += "        esac"
        lines += "      fi"
        lines += "      echo \"\""
        lines += "      ;;"
        lines += "    *)"
        lines += "      echo \"\$RAW\""
        lines += "      ;;"
        lines += "  esac"
        lines += "}"
        lines += "find_tables() {"
        lines += "  {"
        lines += "    ip rule show 2>/dev/null | grep -E \"oif \$IFACE( |\$)|lookup \$IFACE( |\$)\" | awk '{for(i=1;i<=NF;i++) if(\$i==\"lookup\") print \$(i+1)}'"
        lines += "    ip -6 rule show 2>/dev/null | grep -E \"oif \$IFACE( |\$)|lookup \$IFACE( |\$)\" | awk '{for(i=1;i<=NF;i++) if(\$i==\"lookup\") print \$(i+1)}'"
        lines += "    ip -4 route show table all dev \$IFACE 2>/dev/null | awk '/^default/{for(i=1;i<=NF;i++) if(\$i==\"table\") print \$(i+1)}'"
        lines += "    ip -6 route show table all dev \$IFACE 2>/dev/null | awk '/^default/{for(i=1;i<=NF;i++) if(\$i==\"table\") print \$(i+1)}'"
        lines += "  } | while IFS= read -r RT; do"
        lines += "    resolve_table_name \"\$RT\""
        lines += "  done | awk 'NF && !seen[\$0]++'"
        lines += "}"
        lines += ""

        if (isMultiIface) {
            val joined = selectedIfaces.joinToString(" ")
            lines += "# 多网卡模式：对所选网卡中当前已连接/UP 的接口逐一应用配置"
            lines += "TARGET_IFACES='$joined'"
            lines += "MATCHED_ANY=0"
            lines += "NEED_NAT_DNS=0"
            lines += "for IFACE in \$TARGET_IFACES; do"
            lines += "  if ! ip link show dev \"\$IFACE\" 2>/dev/null | grep -q 'UP'; then"
            lines += "    echo \"[INFO] 跳过未连接网卡: \$IFACE\""
            lines += "    continue"
            lines += "  fi"
            lines += "  MATCHED_ANY=1"
            lines += "  echo \"[INFO] === 正在应用网卡: \$IFACE ===\""
            appendInterfaceConfigLines(
                lines = lines,
                indent = "  ",
                profile = profile,
                v4Gw = v4Gw,
                v6Gw = v6Gw,
                kernelCapabilities = kernelCapabilities,
            )
            if (allDns.isNotEmpty()) {
                appendNdcDnsLines(
                    lines = lines,
                    indent = "  ",
                    allDns = allDns,
                    sanitizedNetId = null,
                    profileV4Dns = profileV4Dns,
                    profileV6Dns = profileV6Dns,
                    v4Dns = v4Dns,
                    v6Dns = v6Dns,
                    setNeedNatFlag = true,
                    kernelCapabilities = kernelCapabilities,
                )
            }
            lines += "done"
            lines += "if [ \"\$MATCHED_ANY\" -eq 0 ]; then"
            lines += "  echo \"[ERROR] 所选网卡 (${selectedIfaces.joinToString(", ")}) 均未处于 UP 状态\" >&2"
            lines += "  exit 1"
            lines += "fi"
            if (allDns.isNotEmpty()) {
                lines += "if [ \"\$NEED_NAT_DNS\" -ne 0 ]; then"
                appendNatDnsLines(
                    lines = lines,
                    indent = "  ",
                    profileV4Dns = profileV4Dns,
                    profileV6Dns = profileV6Dns,
                    v4Dns = v4Dns,
                    kernelCapabilities = kernelCapabilities,
                )
                lines += "fi"
                lines += "PDNS_MODE=\"\$(settings get global private_dns_mode 2>/dev/null || echo off)\""
                lines += "if [ \"\$PDNS_MODE\" = \"hostname\" ]; then"
                lines += "  echo \"[WARN] 系统已开启私人 DNS (DoT: hostname)，会绕过 53 端口 DNS 重定向\""
                lines += "fi"
                lines += "echo \"[NOTE] 本工具直接修改 Linux 内核路由与防火墙表（流量实时生效），Android 系统设置界面仍可能显示原静态/DHCP 记录\""
                lines += "echo \"[DONE] 多网卡网络参数切换完成\""
            } else {
                lines += "echo \"[NOTE] 本工具直接修改 Linux 内核路由表（流量实时生效），Android 系统设置界面仍可能显示原静态/DHCP 记录\""
                lines += "echo \"[DONE] 多网卡路由配置切换完成\""
            }
            return Result.success(lines.joinToString("\n"))
        }

        if (isDynamicAuto) {
            lines += "# 共用配置模式：动态探测当前活跃的局域网网卡（兼容任意网卡名）"
            lines.addAll(buildDetectActiveLanIfaceHelper())
            lines += "IFACE=\"\$(detect_active_lan_iface)\""
            lines += "if [ -z \"\$IFACE\" ]; then"
            lines += "  echo \"[ERROR] 未检测到活跃的局域网网卡（WLAN / 以太网 / USB）\" >&2"
            lines += "  exit 1"
            lines += "fi"
            lines += "echo \"[INFO] 自动匹配活跃网卡: \$IFACE\""
        } else {
            lines += "IFACE='$singleIface'"
        }
        lines += ""
        lines += "# 检查物理链路状态，仅在未 UP 时拉起网卡（避免无谓触发系统 netd/IpClient 重建路由表）"
        lines += "LINK_STATE=\"\$(ip link show dev \$IFACE 2>/dev/null | head -n1 || true)\""
        lines += "case \"\$LINK_STATE\" in"
        lines += "  *\"<UP,\"*|*\",UP,\"*|*\",UP>\"*|*\"<UP>\"*) ;;"
        lines += "  *)"
        lines += "    ip link set dev \$IFACE up 2>/dev/null || true"
        lines += "    LINK_STATE=\"\$(ip link show dev \$IFACE 2>/dev/null | head -n1 || true)\""
        lines += "    ;;"
        lines += "esac"
        lines += "WAS_LOWER_UP=0"
        lines += "case \"\$LINK_STATE\" in"
        lines += "  *NO-CARRIER*)"
        lines += "    echo \"[WARN] 网卡 \$IFACE 当前无物理链路/未关联 (NO-CARRIER)，写入的路由将标记为 linkdown；请先确认 Wi-Fi 或网线已正常连接\""
        lines += "    ;;"
        lines += "  *LOWER_UP*)"
        lines += "    WAS_LOWER_UP=1"
        lines += "    ;;"
        lines += "  *)"
        lines += "    if [ -n \"\$LINK_STATE\" ]; then"
        lines += "      echo \"[WARN] 网卡 \$IFACE 当前链路未就绪 (\$LINK_STATE)，写入的路由可能标记为 linkdown\""
        lines += "    fi"
        lines += "    ;;"
        lines += "esac"
        lines += ""
        appendInterfaceConfigLines(
            lines = lines,
            indent = "",
            profile = profile,
            v4Gw = v4Gw,
            v6Gw = v6Gw,
            kernelCapabilities = kernelCapabilities,
        )
        if (allDns.isNotEmpty()) {
            appendNdcDnsLines(
                lines = lines,
                indent = "",
                allDns = allDns,
                sanitizedNetId = sanitizedNetId,
                profileV4Dns = profileV4Dns,
                profileV6Dns = profileV6Dns,
                v4Dns = v4Dns,
                v6Dns = v6Dns,
                setNeedNatFlag = false,
                kernelCapabilities = kernelCapabilities,
            )
            lines += "if [ \"\$DNS_DONE\" -eq 0 ]; then"
            appendNatDnsLines(
                lines = lines,
                indent = "  ",
                profileV4Dns = profileV4Dns,
                profileV6Dns = profileV6Dns,
                v4Dns = v4Dns,
                kernelCapabilities = kernelCapabilities,
            )
            lines += "fi"
            lines += ""
            lines += "PDNS_MODE=\"\$(settings get global private_dns_mode 2>/dev/null || echo off)\""
            lines += "if [ \"\$PDNS_MODE\" = \"hostname\" ]; then"
            lines += "  echo \"[WARN] 系统已开启私人 DNS (DoT: hostname)，会绕过 53 端口 DNS 重定向\""
            lines += "fi"
            lines += "echo \"[NOTE] 本工具直接修改 Linux 内核路由与防火墙表（流量实时生效），Android 系统设置界面仍可能显示原静态/DHCP 记录\""
            lines += "echo \"[DONE] 网络参数切换完成\""
        } else {
            lines += "echo \"[NOTE] 本工具直接修改 Linux 内核路由表（流量实时生效），Android 系统设置界面仍可能显示原静态/DHCP 记录\""
            lines += "echo \"[DONE] 路由配置切换完成\""
        }
        return Result.success(lines.joinToString("\n"))
    }

    private fun appendInterfaceConfigLines(
        lines: MutableList<String>,
        indent: String,
        profile: GatewayProfile,
        v4Gw: String,
        v6Gw: String,
        kernelCapabilities: KernelCapabilities? = null,
    ) {
        lines += "${indent}ALL_TABLES=\"\$(find_tables | tr '\\n' ' ' | sed 's/ *\$//')\""
        lines += "${indent}TABLE=\"\$(echo \"\$ALL_TABLES\" | awk '{print \$1}')\""
        lines += "${indent}IF_IDX=\"\$(cat \"/sys/class/net/\$IFACE/ifindex\" 2>/dev/null | tr -d '\\r\\n ' || true)\""
        lines += "${indent}TABLE_IDS=\"\""
        lines += "${indent}for _T_ITEM in \$ALL_TABLES; do"
        lines += "${indent}  _TID=\"\$(resolve_table_id \"\$_T_ITEM\")\""
        lines += "${indent}  [ -n \"\$_TID\" ] && TABLE_IDS=\"\${TABLE_IDS:+\$TABLE_IDS }\$_TID\""
        lines += "${indent}done"
        lines += "${indent}echo \"[INFO] iface=\$IFACE ifindex=\${IF_IDX:-unknown} tables=\${ALL_TABLES:-main} table_ids=\${TABLE_IDS:-none} ip_bin=\$( [ -x /system/bin/ip ] && echo /system/bin/ip || command -v ip || echo missing )\""
        lines += ""

        // Step 1: Non-destructive IPv4 address switch
        if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
            val ip = profile.ipv4Address.trim()
            val prefix = profile.ipv4Prefix
            val newCidr = "$ip/$prefix"
            lines += "${indent}# 1. 无缝切换静态 IPv4 地址（若已是目标地址则跳过重复写入，避免触发 Android 11 IpClient/netd 断连并重置策略路由表）"
            lines += "${indent}PRE_V4=\"\$(ip -4 addr show dev \$IFACE scope global 2>/dev/null | awk '/inet /{print \$2}' | tr '\\n' ' ' | sed 's/ *\$//')\""
            lines += "${indent}ADDR_OK=0"
            lines += "${indent}ADDR_ERR=\"\""
            lines += "${indent}ADDR_OUT=\"\""
            lines += "${indent}ADDR_CHANGED=0"
            lines += "${indent}if [ -n \"\$PRE_V4\" ] && printf '%s\\n' \"\$PRE_V4\" | tr ' ' '\\n' | awk -v t='$newCidr' '\$0==t {f=1} END{exit !f}'; then"
            lines += "${indent}  ADDR_OK=1"
            lines += "${indent}  for OLD_ADDR in \$PRE_V4; do"
            lines += "${indent}    if [ \"\$OLD_ADDR\" != '$newCidr' ]; then"
            lines += "${indent}      ip -4 addr del \"\$OLD_ADDR\" dev \$IFACE 2>/dev/null || true"
            lines += "${indent}      ADDR_CHANGED=1"
            lines += "${indent}    fi"
            lines += "${indent}  done"
            lines += "${indent}  if [ \"\$ADDR_CHANGED\" -eq 0 ]; then"
            lines += "${indent}    echo \"[OK] 内核 IPv4 地址已为 $newCidr（跳过重复写入，避免触发系统重建路由表）\""
            lines += "${indent}  fi"
            lines += "${indent}else"
            lines += "${indent}  ADDR_CHANGED=1"
            lines += "${indent}  if ADDR_OUT=\"\$(ip -4 addr replace '$newCidr' brd + dev \$IFACE 2>&1)\"; then"
            lines += "${indent}    ADDR_OK=1"
            lines += "${indent}  else"
            lines += "${indent}    [ -n \"\$ADDR_OUT\" ] && ADDR_ERR=\"\$ADDR_OUT\""
            lines += "${indent}    if ADDR_OUT=\"\$(ip -4 addr add '$newCidr' brd + dev \$IFACE 2>&1)\"; then"
            lines += "${indent}      ADDR_OK=1"
            lines += "${indent}    else"
            lines += "${indent}      [ -n \"\$ADDR_OUT\" ] && ADDR_ERR=\"\$ADDR_OUT\""
            lines += "${indent}      if ADDR_OUT=\"\$(ip -4 addr replace '$newCidr' dev \$IFACE 2>&1)\"; then"
            lines += "${indent}        ADDR_OK=1"
            lines += "${indent}      else"
            lines += "${indent}        [ -n \"\$ADDR_OUT\" ] && ADDR_ERR=\"\$ADDR_OUT\""
            lines += "${indent}        if ADDR_OUT=\"\$(ip -4 addr add '$newCidr' dev \$IFACE 2>&1)\"; then"
            lines += "${indent}          ADDR_OK=1"
            lines += "${indent}        else"
            lines += "${indent}          [ -n \"\$ADDR_OUT\" ] && ADDR_ERR=\"\$ADDR_OUT\""
            lines += "${indent}        fi"
            lines += "${indent}      fi"
            lines += "${indent}    fi"
            lines += "${indent}  fi"
            lines += "${indent}  if [ \"\$ADDR_OK\" -eq 1 ] && ip -4 addr show dev \$IFACE scope global 2>/dev/null | awk -v t='$newCidr' '\$1==\"inet\" && \$2==t {f=1} END{exit !f}'; then"
            lines += "${indent}    for OLD_ADDR in \$(ip -4 addr show dev \$IFACE scope global 2>/dev/null | awk '/inet /{print \$2}'); do"
            lines += "${indent}      if [ \"\$OLD_ADDR\" != '$newCidr' ]; then"
            lines += "${indent}        ip -4 addr del \"\$OLD_ADDR\" dev \$IFACE 2>/dev/null || true"
            lines += "${indent}      fi"
            lines += "${indent}    done"
            lines += "${indent}  elif [ \"\$ADDR_OK\" -eq 0 ]; then"
            lines += "${indent}    echo \"[WARN] 静态 IPv4 地址写入失败 ($newCidr): \${ADDR_ERR:-未知错误}（已保留原有地址）\""
            lines += "${indent}  else"
            lines += "${indent}    echo \"[WARN] 静态 IPv4 地址命令返回成功但内核未保留 ($newCidr): \${ADDR_OUT:-无输出}（可能是网卡正在重连或被系统 IpClient 重置）\""
            lines += "${indent}  fi"
            lines += "${indent}fi"
            lines += "${indent}if [ -z \"\$ALL_TABLES\" ]; then"
            lines += "${indent}  ALL_TABLES=\"\$(find_tables | tr '\\n' ' ' | sed 's/ *\$//')\""
            lines += "${indent}  TABLE=\"\$(echo \"\$ALL_TABLES\" | awk '{print \$1}')\""
            lines += "${indent}fi"
            lines += "${indent}CUR_V4=\"\$(ip -4 addr show dev \$IFACE scope global 2>/dev/null | awk '/inet /{print \$2}' | tr '\\n' ' ' | sed 's/ *\$//')\""
            lines += "${indent}if [ -z \"\$CUR_V4\" ]; then"
            lines += "${indent}  CUR_V4=\"\$(ip -4 addr show dev \$IFACE 2>/dev/null | awk '/inet / && \$2 !~ /^127\\./ {print \$2}' | tr '\\n' ' ' | sed 's/ *\$//')\""
            lines += "${indent}fi"
            lines += "${indent}if [ -n \"\$CUR_V4\" ]; then"
            lines += "${indent}  echo \"[OK] 内核 IPv4 地址: \$CUR_V4\""
            lines += "${indent}else"
            lines += "${indent}  echo \"[WARN] 内核 IPv4 地址: 未获取到（请确认 \$IFACE 已连接且静态 IP 配置正确）\""
            lines += "${indent}fi"
            lines += "${indent}if [ \"\${ADDR_CHANGED:-0}\" -eq 1 ]; then"
            lines += "${indent}  POST_LINK=\"\$(ip link show dev \$IFACE 2>/dev/null | head -n1 || true)\""
            lines += "${indent}  POST_LOST_LINK=0"
            lines += "${indent}  if [ \"\${WAS_LOWER_UP:-0}\" -eq 1 ]; then"
            lines += "${indent}    case \"\$POST_LINK\" in *LOWER_UP*) ;; *) POST_LOST_LINK=1 ;; esac"
            lines += "${indent}  fi"
            lines += "${indent}  if [ -z \"\$CUR_V4\" ] || [ \"\$POST_LOST_LINK\" -eq 1 ]; then"
            lines += "${indent}    echo \"[WARN] 检测到修改静态 IPv4 后网卡 \$IFACE 链路中断或地址被清空；部分 Android 11 机型会触发系统 IpClient 重置策略路由表 \$ALL_TABLES（覆盖回主路由网关）。建议在方案中勾选「保持当前 IPv4」，或在系统 Wi-Fi 设置中配置该静态 IP\""
            lines += "${indent}  fi"
            lines += "${indent}fi"
            lines += ""
        }

        // Step 2: IPv4 gateway (ensure subnet & host route exist in target table + add/onlink/numeric-ID fallbacks)
        if (v4Gw.isNotEmpty()) {
            lines += "${indent}# 2. 配置 IPv4 默认网关（先补全直连子网/主机路由，兼容 Linux 4.14 add/replace/onlink 与数字表 ID）"
            val subnetCidr = if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
                IpValidator.ipv4NetworkCidr(profile.ipv4Address, profile.ipv4Prefix)
            } else null
            val staticIp = if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
                profile.ipv4Address.trim()
            } else null

            lines += "${indent}try_v4_gw_in_table() {"
            lines += "${indent}  _T=\"\$1\""
            lines += "${indent}  _ERR=\"\""
            lines += "${indent}  _SAW_EXIST=0"
            if (subnetCidr != null && staticIp != null) {
                lines += "${indent}  ip -4 route replace '$subnetCidr' dev \$IFACE scope link src '$staticIp' table \"\$_T\" 2>/dev/null || ip -4 route replace '$subnetCidr' dev \$IFACE scope link table \"\$_T\" 2>/dev/null || ip -4 route add '$subnetCidr' dev \$IFACE scope link table \"\$_T\" 2>/dev/null || true"
            }
            lines += "${indent}  ip -4 route replace '$v4Gw/32' dev \$IFACE scope link table \"\$_T\" 2>/dev/null || ip -4 route add '$v4Gw/32' dev \$IFACE scope link table \"\$_T\" 2>/dev/null || true"
            lines += "${indent}  for _STYLE in r_m a_m r_mo a_mo r_t r_p a_p r_o a_o; do"
            lines += "${indent}    case \"\$_STYLE\" in"
            lines += "${indent}      r_m)  _OUT=\"\$(ip -4 route replace default via '$v4Gw' dev \$IFACE metric 100 table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      a_m)  _OUT=\"\$(ip -4 route add default via '$v4Gw' dev \$IFACE metric 100 table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_mo) _OUT=\"\$(ip -4 route replace default via '$v4Gw' dev \$IFACE metric 100 onlink table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      a_mo) _OUT=\"\$(ip -4 route add default via '$v4Gw' dev \$IFACE metric 100 onlink table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_t)  _OUT=\"\$(ip -4 route replace default via '$v4Gw' dev \$IFACE table \"\$_T\" metric 100 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_p)  _OUT=\"\$(ip -4 route replace default via '$v4Gw' dev \$IFACE table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      a_p)  _OUT=\"\$(ip -4 route add default via '$v4Gw' dev \$IFACE table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_o)  _OUT=\"\$(ip -4 route replace default via '$v4Gw' dev \$IFACE onlink table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      a_o)  _OUT=\"\$(ip -4 route add default via '$v4Gw' dev \$IFACE onlink table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}    esac"
            lines += "${indent}    [ -n \"\$_OUT\" ] && _ERR=\"\$_OUT\""
            lines += "${indent}    case \"\$_OUT\" in *\"File exists\"*) _SAW_EXIST=1 ;; esac"
            lines += "${indent}  done"
            lines += "${indent}  if [ \"\$_SAW_EXIST\" -eq 1 ]; then"
            lines += "${indent}    while ip -4 route del default dev \$IFACE table \"\$_T\" 2>/dev/null; do :; done"
            lines += "${indent}    if _OUT=\"\$(ip -4 route add default via '$v4Gw' dev \$IFACE metric 100 table \"\$_T\" 2>&1)\"; then return 0; fi"
            lines += "${indent}    if _OUT=\"\$(ip -4 route add default via '$v4Gw' dev \$IFACE metric 100 onlink table \"\$_T\" 2>&1)\"; then return 0; fi"
            lines += "${indent}    if _OUT=\"\$(ip -4 route add default via '$v4Gw' dev \$IFACE table \"\$_T\" 2>&1)\"; then return 0; fi"
            lines += "${indent}    [ -n \"\$_OUT\" ] && _ERR=\"\$_OUT\""
            lines += "${indent}  fi"
            lines += "${indent}  ROUTE4_ERR=\"\$_ERR\""
            lines += "${indent}  return 1"
            lines += "${indent}}"

            if (subnetCidr != null && staticIp != null) {
                lines += "${indent}ip -4 route replace '$subnetCidr' dev \$IFACE scope link src '$staticIp' 2>/dev/null || ip -4 route replace '$subnetCidr' dev \$IFACE scope link 2>/dev/null || true"
            }
            lines += "${indent}ip -4 route replace '$v4Gw/32' dev \$IFACE scope link 2>/dev/null || true"
            lines += "${indent}ROUTE4_ERR=\"\""
            lines += "${indent}if ! ip -4 route replace default via '$v4Gw' dev \$IFACE metric 100 2>/dev/null; then"
            lines += "${indent}  if ! ip -4 route replace default via '$v4Gw' dev \$IFACE metric 100 onlink 2>/dev/null; then"
            lines += "${indent}    if ! try_v4_gw_in_table main; then"
            lines += "${indent}      echo \"[WARN] 无法写入 IPv4 主路由表 main: \${ROUTE4_ERR:-未知错误}\""
            lines += "${indent}    fi"
            lines += "${indent}  fi"
            lines += "${indent}fi"

            if (kernelCapabilities?.shouldSkipIpv4PolicyTables == true) {
                lines += "${indent}echo \"[INFO] 检测到内核不支持 IPv4 策略路由，已自动忽略策略路由表写入\""
            } else {
                lines += "${indent}for TBL in \$ALL_TABLES; do"
                lines += "${indent}  if [ -z \"\$TBL\" ] || [ \"\$TBL\" = \"main\" ]; then continue; fi"
                if (subnetCidr != null && staticIp != null) {
                    lines += "${indent}  ip -4 route replace '$subnetCidr' dev \$IFACE scope link src '$staticIp' table \"\$TBL\" 2>/dev/null || ip -4 route replace '$subnetCidr' dev \$IFACE scope link table \"\$TBL\" 2>/dev/null || true"
                }
                lines += "${indent}  ip -4 route replace '$v4Gw/32' dev \$IFACE scope link table \"\$TBL\" 2>/dev/null || true"
                lines += "${indent}  TARGET_TBL=\"\$TBL\""
                lines += "${indent}  ROUTE4_ERR=\"\""
                lines += "${indent}  if ! ip -4 route replace default via '$v4Gw' dev \$IFACE metric 100 table \"\$TBL\" 2>/dev/null; then"
                lines += "${indent}    if ! ip -4 route replace default via '$v4Gw' dev \$IFACE metric 100 onlink table \"\$TBL\" 2>/dev/null; then"
                lines += "${indent}      if ! ip -4 route replace default via '$v4Gw' dev \$IFACE onlink table \"\$TBL\" 2>/dev/null; then"
                lines += "${indent}        if ! try_v4_gw_in_table \"\$TBL\"; then"
                lines += "${indent}          TBL_ID=\"\$(resolve_table_id \"\$TBL\")\""
                lines += "${indent}          if [ -n \"\$TBL_ID\" ] && [ \"\$TBL_ID\" != \"\$TBL\" ] && try_v4_gw_in_table \"\$TBL_ID\"; then"
                lines += "${indent}            TARGET_TBL=\"\$TBL_ID\""
                lines += "${indent}          elif [ \"\$TBL\" != \"\$IFACE\" ] && try_v4_gw_in_table \"\$IFACE\"; then"
                lines += "${indent}            TARGET_TBL=\"\$IFACE\""
                lines += "${indent}          else"
                lines += "${indent}            echo \"[WARN] 无法写入 IPv4 策略路由表 \$TBL: \${ROUTE4_ERR:-请确认 /system/bin/ip 可用}\""
                lines += "${indent}            TARGET_TBL=\"\""
                lines += "${indent}          fi"
                lines += "${indent}        fi"
                lines += "${indent}      fi"
                lines += "${indent}    fi"
                lines += "${indent}  fi"
                lines += "${indent}  if [ -n \"\$TARGET_TBL\" ]; then"
                lines += "${indent}    # 清理该策略路由表中残留的其他默认网关（防止不同 metric 的旧主路由抢占 APP fwmark 流量）"
                lines += "${indent}    for OLD_GW in \$(ip -4 route show table \"\$TARGET_TBL\" dev \$IFACE default 2>/dev/null | awk '{for(i=1;i<=NF;i++) if(\$i==\"via\") print \$(i+1)}'); do"
                lines += "${indent}      if [ \"\$OLD_GW\" != '$v4Gw' ]; then"
                lines += "${indent}        ip -4 route del default via \"\$OLD_GW\" dev \$IFACE table \"\$TARGET_TBL\" 2>/dev/null || true"
                lines += "${indent}      fi"
                lines += "${indent}    done"
                lines += "${indent}    CUR_TBL_GW4=\"\$(ip -4 route show table \"\$TARGET_TBL\" dev \$IFACE default 2>/dev/null | tr '\\n' '; ')\""
                lines += "${indent}    if [ -n \"\$CUR_TBL_GW4\" ]; then"
                lines += "${indent}      echo \"[OK] 策略路由表 \$TARGET_TBL (APP/fwmark): \$CUR_TBL_GW4\""
                lines += "${indent}    else"
                lines += "${indent}      echo \"[WARN] 策略路由表 \$TARGET_TBL (APP/fwmark): 未获取到\""
                lines += "${indent}    fi"
                lines += "${indent}  fi"
                lines += "${indent}done"
            }
            lines += "${indent}CUR_MAIN_GW4=\"\$(ip -4 route show table main dev \$IFACE default 2>/dev/null | head -n1)\""
            lines += "${indent}if [ -n \"\$CUR_MAIN_GW4\" ]; then"
            lines += "${indent}  echo \"[OK] 主路由表 main (终端/无标记): \$CUR_MAIN_GW4\""
            lines += "${indent}else"
            lines += "${indent}  echo \"[WARN] 主路由表 main (终端/无标记): 未获取到\""
            lines += "${indent}fi"
            lines += ""
        }

        // Step 3: IPv6 gateway (metric 100 + pref high with Linux 4.14 add/no-pref/numeric-ID/EEXIST fallbacks)
        if (v6Gw.isNotEmpty() && kernelCapabilities?.shouldSkipIpv6 == true) {
            lines += "${indent}# 3. 检测到内核不支持 IPv6，自动忽略 IPv6 默认网关配置"
            lines += "${indent}echo \"[INFO] 检测到内核不支持 IPv6，已自动忽略 IPv6 默认网关配置\""
            lines += ""
        } else if (v6Gw.isNotEmpty()) {
            lines += "${indent}# 3. 配置 IPv6 默认网关（优先写入 metric 100 pref high；兼容 Linux 4.14 不支持 IPv6 onlink 或 replace 返回异常的情况）"
            lines += "${indent}try_v6_gw_in_table() {"
            lines += "${indent}  _T=\"\$1\""
            lines += "${indent}  _ERR=\"\""
            lines += "${indent}  _FIRST_ERR=\"\""
            lines += "${indent}  _SAW_EXIST=0"
            lines += "${indent}  ip -6 route replace '$v6Gw/128' dev \$IFACE table \"\$_T\" 2>/dev/null || ip -6 route add '$v6Gw/128' dev \$IFACE table \"\$_T\" 2>/dev/null || true"
            lines += "${indent}  for _STYLE in r_mp a_mp r_tmp r_m a_m r_tm r_p a_p r_mo r_o; do"
            lines += "${indent}    case \"\$_STYLE\" in"
            lines += "${indent}      r_mp)  _OUT=\"\$(ip -6 route replace default via '$v6Gw' dev \$IFACE metric 100 pref high table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      a_mp)  _OUT=\"\$(ip -6 route add default via '$v6Gw' dev \$IFACE metric 100 pref high table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_tmp) _OUT=\"\$(ip -6 route replace default via '$v6Gw' dev \$IFACE table \"\$_T\" metric 100 pref high 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_m)   _OUT=\"\$(ip -6 route replace default via '$v6Gw' dev \$IFACE metric 100 table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      a_m)   _OUT=\"\$(ip -6 route add default via '$v6Gw' dev \$IFACE metric 100 table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_tm)  _OUT=\"\$(ip -6 route replace default via '$v6Gw' dev \$IFACE table \"\$_T\" metric 100 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_p)   _OUT=\"\$(ip -6 route replace default via '$v6Gw' dev \$IFACE table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      a_p)   _OUT=\"\$(ip -6 route add default via '$v6Gw' dev \$IFACE table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_mo)  _OUT=\"\$(ip -6 route replace default via '$v6Gw' dev \$IFACE metric 100 onlink table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}      r_o)   _OUT=\"\$(ip -6 route replace default via '$v6Gw' dev \$IFACE onlink table \"\$_T\" 2>&1)\" && return 0 ;;"
            lines += "${indent}    esac"
            lines += "${indent}    if [ -n \"\$_OUT\" ]; then"
            lines += "${indent}      [ -z \"\$_FIRST_ERR\" ] && _FIRST_ERR=\"\$_OUT\""
            lines += "${indent}      _ERR=\"\$_OUT\""
            lines += "${indent}    fi"
            lines += "${indent}    case \"\$_OUT\" in *\"File exists\"*) _SAW_EXIST=1 ;; esac"
            lines += "${indent}  done"
            lines += "${indent}  if [ \"\$_SAW_EXIST\" -eq 1 ]; then"
            lines += "${indent}    while ip -6 route del default dev \$IFACE table \"\$_T\" 2>/dev/null; do :; done"
            lines += "${indent}    if _OUT=\"\$(ip -6 route add default via '$v6Gw' dev \$IFACE metric 100 pref high table \"\$_T\" 2>&1)\"; then return 0; fi"
            lines += "${indent}    if _OUT=\"\$(ip -6 route add default via '$v6Gw' dev \$IFACE metric 100 table \"\$_T\" 2>&1)\"; then return 0; fi"
            lines += "${indent}    if _OUT=\"\$(ip -6 route add default via '$v6Gw' dev \$IFACE table \"\$_T\" 2>&1)\"; then return 0; fi"
            lines += "${indent}    [ -n \"\$_OUT\" ] && _ERR=\"\$_OUT\""
            lines += "${indent}  fi"
            lines += "${indent}  ROUTE6_ERR=\"\${_FIRST_ERR:-\$_ERR}\""
            lines += "${indent}  return 1"
            lines += "${indent}}"

            lines += "${indent}ip -6 route replace '$v6Gw/128' dev \$IFACE 2>/dev/null || ip -6 route add '$v6Gw/128' dev \$IFACE 2>/dev/null || true"
            lines += "${indent}ROUTE6_ERR=\"\""
            lines += "${indent}if ! ip -6 route replace default via '$v6Gw' dev \$IFACE metric 100 pref high 2>/dev/null; then"
            lines += "${indent}  if ! try_v6_gw_in_table main; then"
            lines += "${indent}    echo \"[WARN] 无法写入 IPv6 主路由表 main: \${ROUTE6_ERR:-未知错误}\""
            lines += "${indent}  fi"
            lines += "${indent}fi"
            lines += "${indent}ip -6 route del default via '$v6Gw' dev \$IFACE metric 1024 2>/dev/null || true"
            if (kernelCapabilities?.shouldSkipIpv6PolicyTables == true) {
                lines += "${indent}echo \"[INFO] 检测到内核不支持 IPv6 策略路由，已自动忽略 IPv6 策略路由表写入\""
            } else {
                lines += "${indent}for TBL in \$ALL_TABLES; do"
                lines += "${indent}  if [ -z \"\$TBL\" ] || [ \"\$TBL\" = \"main\" ]; then continue; fi"
                lines += "${indent}  TARGET_TBL=\"\$TBL\""
                lines += "${indent}  ROUTE6_ERR=\"\""
                lines += "${indent}  TBL_ID=\"\$(resolve_table_id \"\$TBL\")\""
                lines += "${indent}  if ! try_v6_gw_in_table \"\$TBL\"; then"
                lines += "${indent}    if [ -n \"\$TBL_ID\" ] && [ \"\$TBL_ID\" != \"\$TBL\" ] && try_v6_gw_in_table \"\$TBL_ID\"; then"
                lines += "${indent}      TARGET_TBL=\"\$TBL_ID\""
                lines += "${indent}    elif [ \"\$TBL\" != \"\$IFACE\" ] && try_v6_gw_in_table \"\$IFACE\"; then"
                lines += "${indent}      TARGET_TBL=\"\$IFACE\""
                lines += "${indent}    else"
                lines += "${indent}      echo \"[WARN] 无法写入 IPv6 策略路由表 \$TBL (id=\${TBL_ID:-none}, ifindex=\${IF_IDX:-unknown}): \${ROUTE6_ERR:-未知错误}（若主路由表 main 成功，可能是 4.14 内核未启用或限制了独立 IPv6 策略表）\""
                lines += "${indent}      TARGET_TBL=\"\""
                lines += "${indent}    fi"
                lines += "${indent}  fi"
                lines += "${indent}  if [ -n \"\$TARGET_TBL\" ]; then"
                lines += "${indent}    ip -6 route del default via '$v6Gw' dev \$IFACE metric 1024 table \"\$TARGET_TBL\" 2>/dev/null || true"
                lines += "${indent}    for OLD_GW6 in \$(ip -6 route show table \"\$TARGET_TBL\" dev \$IFACE default 2>/dev/null | awk '{for(i=1;i<=NF;i++) if(\$i==\"via\") print \$(i+1)}'); do"
                lines += "${indent}      if [ \"\$OLD_GW6\" != '$v6Gw' ]; then"
                lines += "${indent}        ip -6 route del default via \"\$OLD_GW6\" dev \$IFACE table \"\$TARGET_TBL\" 2>/dev/null || true"
                lines += "${indent}      fi"
                lines += "${indent}    done"
                lines += "${indent}    CUR_TBL_GW6=\"\$(ip -6 route show table \"\$TARGET_TBL\" dev \$IFACE default 2>/dev/null | tr '\\n' '; ')\""
                lines += "${indent}    if [ -n \"\$CUR_TBL_GW6\" ]; then"
                lines += "${indent}      echo \"[OK] IPv6 策略路由表 \$TARGET_TBL: \$CUR_TBL_GW6\""
                lines += "${indent}    else"
                lines += "${indent}      echo \"[WARN] IPv6 策略路由表 \$TARGET_TBL: 未获取到\""
                lines += "${indent}    fi"
                lines += "${indent}  fi"
                lines += "${indent}done"
            }
            lines += "${indent}CUR_MAIN_GW6=\"\$(ip -6 route show table main dev \$IFACE default 2>/dev/null | head -n1)\""
            lines += "${indent}if [ -n \"\$CUR_MAIN_GW6\" ]; then"
            lines += "${indent}  echo \"[OK] IPv6 主路由表 main: \$CUR_MAIN_GW6\""
            lines += "${indent}else"
            lines += "${indent}  echo \"[WARN] IPv6 主路由表 main: 未获取到\""
            lines += "${indent}fi"
            lines += ""
        }
    }

    private fun appendNdcDnsLines(
        lines: MutableList<String>,
        indent: String,
        allDns: List<String>,
        sanitizedNetId: Int?,
        profileV4Dns: List<String>,
        profileV6Dns: List<String>,
        v4Dns: List<String>,
        v6Dns: List<String>,
        setNeedNatFlag: Boolean,
        kernelCapabilities: KernelCapabilities? = null,
    ) {
        val dnsArgs = allDns.joinToString(" ") { "'$it'" }
        lines += "${indent}# 4. 更新 DNS（优先尝试 ndc resolver；Android 10+ 移除该命令后自动改用 NAT 53 端口重定向）"
        if (profileV4Dns.isEmpty() && v4Dns.isNotEmpty()) {
            lines += "${indent}echo \"[INFO] 未指定 IPv4 DNS，保留现有 IPv4 DNS: ${v4Dns.joinToString(", ")}\""
        }
        if (profileV6Dns.isEmpty() && v6Dns.isNotEmpty()) {
            lines += "${indent}echo \"[INFO] 未指定 IPv6 DNS，保留现有 IPv6 DNS: ${v6Dns.joinToString(", ")}\""
        }
        lines += "${indent}NETID=\"${sanitizedNetId?.toString() ?: ""}\""
        lines += "${indent}if [ -z \"\$NETID\" ]; then"
        lines += "${indent}  NETID=\"\$(dumpsys connectivity 2>/dev/null | awk -v iface=\"\$IFACE\" '"
        lines += "${indent}    /network\\{[0-9]+\\}/ { match(\$0, /network\\{[0-9]+\\}/); cur=substr(\$0, RSTART+8, RLENGTH-9) }"
        lines += "${indent}    /netId=[0-9]+/ { match(\$0, /netId=[0-9]+/); cur=substr(\$0, RSTART+6, RLENGTH-6) }"
        lines += "${indent}    /NetId: [0-9]+/ { match(\$0, /NetId: [0-9]+/); cur=substr(\$0, RSTART+7, RLENGTH-7) }"
        lines += "${indent}    \$0 ~ (\"InterfaceName: \" iface \"([ ,}]|\$)\") && cur != \"\" { print cur; exit }"
        lines += "${indent}  ')\""
        lines += "${indent}fi"
        lines += "${indent}DNS_DONE=0"
        if (kernelCapabilities?.shouldSkipNdcSetNetDns == true) {
            lines += "${indent}echo \"[INFO] 检测到系统不支持 ndc resolver setnetdns，已自动跳过并使用内核 NAT DNS 重定向\""
        } else {
            lines += "${indent}if [ -n \"\$NETID\" ] && command -v ndc >/dev/null 2>&1; then"
            lines += "${indent}  if NDC_OUT=\"\$(ndc resolver setnetdns \"\$NETID\" \"\" $dnsArgs 2>&1)\"; then"
            lines += "${indent}    case \"\$NDC_OUT\" in"
            lines += "${indent}      400*|500*)"
            lines += "${indent}        echo \"[INFO] 系统 ndc 不支持 resolver setnetdns (\$NDC_OUT)，切换至内核 NAT DNS 重定向\""
            lines += "${indent}        ;;"
            lines += "${indent}      *)"
            lines += "${indent}        ndc resolver flushnet \"\$NETID\" >/dev/null 2>&1 || true"
            lines += "${indent}        # 清理此前遗留的 NAT 重定向避免覆盖 ndc 设置"
            lines += "${indent}        iptables -t nat -D OUTPUT -j $NAT_CHAIN_NAME 2>/dev/null || true"
            lines += "${indent}        ip6tables -t nat -D OUTPUT -j $NAT_CHAIN_NAME 2>/dev/null || true"
            lines += "${indent}        echo \"[OK] ndc DNS 已更新 (netId=\$NETID): ${allDns.joinToString(", ")}\""
            lines += "${indent}        DNS_DONE=1"
            lines += "${indent}        ;;"
            lines += "${indent}    esac"
            lines += "${indent}  else"
            lines += "${indent}    echo \"[INFO] ndc 调用失败，切换至内核 NAT DNS 重定向\""
            lines += "${indent}  fi"
            lines += "${indent}fi"
        }
        if (setNeedNatFlag) {
            lines += "${indent}if [ \"\$DNS_DONE\" -eq 0 ]; then NEED_NAT_DNS=1; fi"
        }
        lines += ""
    }

    private fun appendNatDnsLines(
        lines: MutableList<String>,
        indent: String,
        profileV4Dns: List<String>,
        profileV6Dns: List<String>,
        v4Dns: List<String>,
        kernelCapabilities: KernelCapabilities? = null,
    ) {
        lines += "${indent}# 使用独立链 $NAT_CHAIN_NAME 将本机 DNS 查询 (UDP/TCP 53) 重定向到目标 DNS，恢复 DHCP 时自动卸载"
        lines += "${indent}DNS_ERR=0"
        if (profileV4Dns.isNotEmpty() || v4Dns.isNotEmpty()) {
            if (kernelCapabilities?.shouldSkipIpv4Nat == true) {
                lines += "${indent}echo \"[INFO] 检测到内核不支持 iptables nat，已自动忽略 IPv4 DNS NAT 重定向\""
            } else {
                val primaryV4Dns = (profileV4Dns.ifEmpty { v4Dns }).first()
                lines += "${indent}if command -v iptables >/dev/null 2>&1; then"
                lines += "${indent}  iptables -t nat -N $NAT_CHAIN_NAME 2>/dev/null || true"
                lines += "${indent}  iptables -t nat -F $NAT_CHAIN_NAME"
                lines += "${indent}  iptables -t nat -C OUTPUT -j $NAT_CHAIN_NAME 2>/dev/null || iptables -t nat -I OUTPUT 1 -j $NAT_CHAIN_NAME"
                lines += "${indent}  iptables -t nat -A $NAT_CHAIN_NAME -d '$primaryV4Dns' -j RETURN"
                lines += "${indent}  iptables -t nat -A $NAT_CHAIN_NAME -p udp --dport 53 -j DNAT --to-destination '$primaryV4Dns:53'"
                lines += "${indent}  iptables -t nat -A $NAT_CHAIN_NAME -p tcp --dport 53 -j DNAT --to-destination '$primaryV4Dns:53'"
                lines += "${indent}  echo \"[OK] IPv4 DNS NAT 重定向已启用 -> $primaryV4Dns:53\""
                lines += "${indent}else"
                lines += "${indent}  echo \"[WARN] 缺少 iptables 命令，无法启用 IPv4 DNS 重定向\""
                lines += "${indent}  DNS_ERR=1"
                lines += "${indent}fi"
            }
        }
        if (profileV6Dns.isNotEmpty()) {
            if (kernelCapabilities?.shouldSkipIpv6 == true) {
                lines += "${indent}echo \"[INFO] 检测到内核不支持 IPv6，已自动忽略 IPv6 DNS NAT 重定向\""
            } else if (kernelCapabilities?.shouldSkipIpv6Nat == true) {
                lines += "${indent}echo \"[INFO] 检测到内核不支持 ip6tables nat，已自动忽略 IPv6 DNS NAT 重定向\""
            } else {
                val primaryV6Dns = IpValidator.stripZoneId(profileV6Dns.first())
                lines += "${indent}if command -v ip6tables >/dev/null 2>&1 && ip6tables -t nat -L OUTPUT >/dev/null 2>&1; then"
                lines += "${indent}  ip6tables -t nat -N $NAT_CHAIN_NAME 2>/dev/null || true"
                lines += "${indent}  ip6tables -t nat -F $NAT_CHAIN_NAME"
                lines += "${indent}  ip6tables -t nat -C OUTPUT -j $NAT_CHAIN_NAME 2>/dev/null || ip6tables -t nat -I OUTPUT 1 -j $NAT_CHAIN_NAME"
                lines += "${indent}  ip6tables -t nat -A $NAT_CHAIN_NAME -d '$primaryV6Dns' -j RETURN"
                lines += "${indent}  ip6tables -t nat -A $NAT_CHAIN_NAME -p udp --dport 53 -j DNAT --to-destination '[$primaryV6Dns]:53'"
                lines += "${indent}  ip6tables -t nat -A $NAT_CHAIN_NAME -p tcp --dport 53 -j DNAT --to-destination '[$primaryV6Dns]:53'"
                lines += "${indent}  echo \"[OK] IPv6 DNS NAT 重定向已启用 -> [$primaryV6Dns]:53\""
                lines += "${indent}else"
                lines += "${indent}  echo \"[WARN] 当前内核不支持 ip6tables nat 表，无法重定向 IPv6 DNS；请优先使用 IPv4 DNS 或在系统设置中修改\""
                lines += "${indent}  DNS_ERR=1"
                lines += "${indent}fi"
            }
        }
        lines += "${indent}if [ \"\$DNS_ERR\" -ne 0 ]; then"
        lines += "${indent}  echo \"[WARN] 部分 DNS 规则未能写入，详见上方提示\""
        lines += "${indent}fi"
        lines += "${indent}# 尝试刷新系统 netd DNS 缓存，减少切换网关/DNS 后命中旧缓存（如污染记录）的情况"
        lines += "${indent}if command -v ndc >/dev/null 2>&1; then"
        lines += "${indent}  if [ -n \"\$NETID\" ]; then"
        lines += "${indent}    ndc resolver flushnet \"\$NETID\" >/dev/null 2>&1 || true"
        lines += "${indent}  fi"
        lines += "${indent}  ndc resolver flushdefaultif >/dev/null 2>&1 || true"
        lines += "${indent}  echo \"[INFO] 已尝试刷新系统 DNS 缓存\""
        lines += "${indent}fi"
    }

    fun buildRestoreDhcpScript(interfaceName: String): Result<String> {
        val iface = interfaceName.trim()
        if (!IpValidator.isValidInterfaceName(iface)) {
            return Result.failure(IllegalArgumentException("网卡接口名称格式无效：$iface"))
        }

        val isWifi = isWifiInterfaceName(iface)
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("set -e")
            appendLine("IFACE='$iface'")
            appendLine("# 1. 卸载本工具添加的 DNS NAT 重定向链")
            appendLine("if command -v iptables >/dev/null 2>&1; then")
            appendLine("  while iptables -t nat -D OUTPUT -j $NAT_CHAIN_NAME 2>/dev/null; do :; done")
            appendLine("  iptables -t nat -F $NAT_CHAIN_NAME 2>/dev/null || true")
            appendLine("  iptables -t nat -X $NAT_CHAIN_NAME 2>/dev/null || true")
            appendLine("fi")
            appendLine("if command -v ip6tables >/dev/null 2>&1; then")
            appendLine("  while ip6tables -t nat -D OUTPUT -j $NAT_CHAIN_NAME 2>/dev/null; do :; done")
            appendLine("  ip6tables -t nat -F $NAT_CHAIN_NAME 2>/dev/null || true")
            appendLine("  ip6tables -t nat -X $NAT_CHAIN_NAME 2>/dev/null || true")
            appendLine("fi")
            appendLine("echo \"[OK] 已清理 DNS NAT 重定向规则\"")
            if (isWifi) {
                appendLine("# 2. 重启 Wi-Fi 以重新触发 DHCP 自动获取")
                appendLine("svc wifi disable")
                appendLine("sleep 1")
                appendLine("svc wifi enable")
                appendLine("echo \"[NOTE] 若曾在系统 Wi-Fi 详情中手动保存了静态 IP，请在系统设置中将该网络切回 DHCP\"")
                appendLine("echo \"[DONE] 已重启 Wi-Fi 接口，正在重新获取 DHCP 配置\"")
            } else {
                appendLine("# 2. 备份并移除以太网系统静态 IP 配置文件（避免重连时重新应用旧静态配置）")
                appendLine("REMOVED_CFG=0")
                appendLine("for CFG in /data/misc/apexdata/com.android.ethernet/ipconfig.txt /data/misc/ethernet/ipconfig.txt; do")
                appendLine("  if [ -f \"\$CFG\" ]; then")
                appendLine("    cp -f \"\$CFG\" \"\$CFG.gwsw.bak\" 2>/dev/null || true")
                appendLine("    rm -f \"\$CFG\"")
                appendLine("    echo \"[OK] 已备份并移除静态配置: \$CFG\"")
                appendLine("    REMOVED_CFG=1")
                appendLine("  fi")
                appendLine("done")
                appendLine("# 3. 刷新有线网卡并触发链路重协商")
                appendLine("ip -4 addr flush dev \$IFACE scope global 2>/dev/null || true")
                appendLine("ip link set dev \$IFACE down")
                appendLine("sleep 1")
                appendLine("ip link set dev \$IFACE up")
                appendLine("if [ \"\$REMOVED_CFG\" -eq 1 ]; then")
                appendLine("  echo \"[NOTE] 已清除以太网静态配置文件；若系统设置内存中仍保留旧静态 IP，请重启设备后自动恢复为 DHCP\"")
                appendLine("fi")
                appendLine("echo \"[DONE] 已重置接口 \$IFACE\"")
            }
        }.trimEnd()
        return Result.success(script)
    }

    /**
     * Generates a safe automatic DHCP-restore script triggered on Wi-Fi disconnect or SSID mismatch.
     * Unlike manual restore, this preserves `/data/adb/service.d/` scripts and only toggles Wi-Fi
     * when [reconnectWifi] is true (so intentionally turning off Wi-Fi never forces it back on).
     */
    fun buildAutoRestoreDhcpScript(
        interfaceName: String,
        reconnectWifi: Boolean,
    ): Result<String> {
        val iface = interfaceName.trim()
        if (!IpValidator.isValidInterfaceName(iface)) {
            return Result.failure(IllegalArgumentException("网卡接口名称格式无效：$iface"))
        }
        val isWifi = isWifiInterfaceName(iface)
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("set -e")
            appendLine("IFACE='$iface'")
            appendLine("# 1. 卸载本工具添加的 DNS NAT 重定向链")
            appendLine("if command -v iptables >/dev/null 2>&1; then")
            appendLine("  while iptables -t nat -D OUTPUT -j $NAT_CHAIN_NAME 2>/dev/null; do :; done")
            appendLine("  iptables -t nat -F $NAT_CHAIN_NAME 2>/dev/null || true")
            appendLine("  iptables -t nat -X $NAT_CHAIN_NAME 2>/dev/null || true")
            appendLine("fi")
            appendLine("if command -v ip6tables >/dev/null 2>&1; then")
            appendLine("  while ip6tables -t nat -D OUTPUT -j $NAT_CHAIN_NAME 2>/dev/null; do :; done")
            appendLine("  ip6tables -t nat -F $NAT_CHAIN_NAME 2>/dev/null || true")
            appendLine("  ip6tables -t nat -X $NAT_CHAIN_NAME 2>/dev/null || true")
            appendLine("fi")
            appendLine("echo \"[OK] 已清理 DNS NAT 重定向规则\"")
            if (isWifi && reconnectWifi) {
                appendLine("# 2. 切换至未匹配 Wi-Fi：重启 Wi-Fi 以重新获取干净的 DHCP 配置")
                appendLine("svc wifi disable")
                appendLine("sleep 1")
                appendLine("svc wifi enable")
                appendLine("echo \"[DONE] 已重新触发 Wi-Fi DHCP 自动获取\"")
            } else {
                appendLine("# 2. 断连模式：不强制重启 Wi-Fi，避免在用户关闭 Wi-Fi 时自动重开")
                appendLine("echo \"[DONE] Wi-Fi 断连已自动清理覆盖规则，等待下次连接自动恢复 DHCP\"")
            }
        }.trimEnd()
        return Result.success(script)
    }

    fun buildRouteDumpScript(interfaceName: String): String {
        val iface = interfaceName.trim().takeIf { IpValidator.isValidInterfaceName(it) } ?: "wlan0"
        return """
            echo "=== IP RULE ==="
            ip rule show
            echo ""
            echo "=== IPv4 ROUTES ($iface) ==="
            ip -4 route show table all dev '$iface' 2>/dev/null || ip -4 route show
            echo ""
            echo "=== IPv6 ROUTES ($iface) ==="
            ip -6 route show table all dev '$iface' 2>/dev/null || ip -6 route show
            echo ""
            echo "=== IP ADDR ($iface) ==="
            ip addr show dev '$iface' 2>/dev/null
            echo ""
            echo "=== DNS NAT ($NAT_CHAIN_NAME) ==="
            iptables -t nat -S $NAT_CHAIN_NAME 2>/dev/null || echo "(no IPv4 NAT rule)"
            ip6tables -t nat -S $NAT_CHAIN_NAME 2>/dev/null || echo "(no IPv6 NAT rule)"
        """.trimIndent()
    }

    fun buildPingScript(
        target: String,
        isIpv6: Boolean,
        interfaceName: String? = null,
    ): Result<String> {
        val clean = IpValidator.unwrapIpv6Brackets(target)
        val valid = if (isIpv6) IpValidator.isValidIpv6(clean) else IpValidator.isValidIpv4(clean)
        if (!valid) {
            return Result.failure(IllegalArgumentException("目标 IP 格式无效：$clean"))
        }
        if (!isIpv6) {
            return Result.success("ping -c 2 -W 2 '$clean'")
        }
        val bareAddr = clean.substringBefore("%")
        val explicitZone = clean.substringAfter("%", "").takeIf { it.isNotEmpty() }
        val fallbackIface = explicitZone
            ?: interfaceName?.trim()?.takeIf { IpValidator.isValidInterfaceName(it) && !isAutoInterface(it) }
        val isLinkLocal = IpValidator.isLinkLocalIpv6(clean)
        if (!isLinkLocal) {
            return Result.success("ping6 -c 2 -W 2 '$clean'")
        }
        if (fallbackIface == null) {
            return Result.failure(IllegalArgumentException("IPv6 链路本地地址 ($bareAddr) 需要指定网卡接口（例如 $bareAddr%wlan0）"))
        }
        val scoped = "$bareAddr%$fallbackIface"
        val script = """
            OUT="${'$'}(ping6 -c 2 -W 2 '$scoped' 2>&1)"
            RC=${'$'}?
            case "${'$'}OUT" in
              *"Invalid argument"*|*"invalid argument"*|*"unknown host"*|*"bad address"*)
                OUT="${'$'}(ping6 -c 2 -W 2 -I '$fallbackIface' '$bareAddr' 2>&1)"
                RC=${'$'}?
                ;;
            esac
            printf '%s\n' "${'$'}OUT"
            exit ${'$'}RC
        """.trimIndent()
        return Result.success(script)
    }

    /**
     * Builds a self-contained Magisk / KernelSU / APatch `service.d` fallback boot script.
     * Instead of applying static gateway/DNS rules directly, it waits for boot completion
     * and starts the app's background Wi-Fi monitor service (serving as a fallback when OEM
     * auto-start blocks `BOOT_COMPLETED`).
     * Execution runs inside a background subshell so boot completion is never blocked.
     */
    fun buildServiceDBootScript(
        packageName: String,
        serviceClassName: String = DEFAULT_MONITOR_SERVICE_CLASS,
        startAction: String = DEFAULT_MONITOR_START_ACTION,
        delaySeconds: Int = 15,
    ): Result<String> {
        val cleanPkg = packageName.trim()
        val cleanSvc = serviceClassName.trim()
        val cleanAction = startAction.trim()
        if (!COMPONENT_ID_REGEX.matches(cleanPkg)) {
            return Result.failure(IllegalArgumentException("包名格式无效：$cleanPkg"))
        }
        if (!COMPONENT_ID_REGEX.matches(cleanSvc)) {
            return Result.failure(IllegalArgumentException("服务类名格式无效：$cleanSvc"))
        }
        if (!COMPONENT_ID_REGEX.matches(cleanAction)) {
            return Result.failure(IllegalArgumentException("启动 Action 格式无效：$cleanAction"))
        }

        val safeDelay = delaySeconds.coerceIn(5, 120)
        val quotedPkg = shellSingleQuote(cleanPkg)
        val quotedComponent = shellSingleQuote("$cleanPkg/$cleanSvc")
        val quotedAction = shellSingleQuote(cleanAction)

        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("# 由「网关切换器」自动生成，供 Magisk / KernelSU / APatch service.d 开机拉起应用后台")
            appendLine("# 作用: 作为系统自启动失效时的保底措施；连上 Wi-Fi 后由应用自动匹配方案或恢复 DHCP")
            appendLine("# 目标服务: $cleanPkg/$cleanSvc | 延迟: ${safeDelay}s")
            appendLine("export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\"")
            appendLine("LOG_FILE='$SERVICE_D_LOG_PATH'")
            appendLine("BOOT_DELAY=$safeDelay")
            appendLine("TARGET_PKG=$quotedPkg")
            appendLine("TARGET_COMPONENT=$quotedComponent")
            appendLine("START_ACTION=$quotedAction")
            appendLine("")
            appendLine("(")
            appendLine("  printf '=== [%s] 开机拉起后台监听开始 ===\\n' \"\$(date '+%Y-%m-%d %H:%M:%S')\"")
            appendLine("  # 1. 等待系统开机完成")
            appendLine("  WAIT_BOOT=0")
            appendLine("  while [ \"\$(getprop sys.boot_completed)\" != \"1\" ] && [ \"\$WAIT_BOOT\" -lt 120 ]; do")
            appendLine("    sleep 2")
            appendLine("    WAIT_BOOT=\$((WAIT_BOOT + 2))")
            appendLine("  done")
            appendLine("  # 2. 按用户设置延迟等待系统服务稳定")
            appendLine("  sleep \"\$BOOT_DELAY\"")
            appendLine("  # 2.5 等待用户 0 完成首次解锁（避免 FBE 加密设备上 CE 存储未就绪导致启动失败）")
            appendLine("  WAIT_UNLOCK=0")
            appendLine("  UNLOCKED=0")
            appendLine("  while [ \"\$WAIT_UNLOCK\" -lt 180 ]; do")
            appendLine("    if [ \"\$(getprop sys.user.0.ce_available)\" = \"true\" ]; then")
            appendLine("      UNLOCKED=1")
            appendLine("      break")
            appendLine("    fi")
            appendLine("    if dumpsys user 2>/dev/null | grep -q 'RUNNING_UNLOCKED'; then")
            appendLine("      UNLOCKED=1")
            appendLine("      break")
            appendLine("    fi")
            appendLine("    sleep 2")
            appendLine("    WAIT_UNLOCK=\$((WAIT_UNLOCK + 2))")
            appendLine("  done")
            appendLine("  if [ \"\$UNLOCKED\" -eq 1 ]; then")
            appendLine("    echo \"[INFO] 用户 0 存储已解锁\"")
            appendLine("  else")
            appendLine("    echo \"[WARN] 等待用户 0 解锁超时，仍继续尝试拉起\"")
            appendLine("  fi")
            appendLine("  # 3. 等待 PackageManager 就绪且应用已挂载（最多 30 秒）")
            appendLine("  WAIT_PM=0")
            appendLine("  while [ \"\$WAIT_PM\" -lt 30 ]; do")
            appendLine("    if pm path \"\$TARGET_PKG\" >/dev/null 2>&1; then")
            appendLine("      break")
            appendLine("    fi")
            appendLine("    sleep 2")
            appendLine("    WAIT_PM=\$((WAIT_PM + 2))")
            appendLine("  done")
            appendLine("  # 4. 以 Root 调用 am 拉起后台 Wi-Fi 监测前台服务（最多重试 5 次）")
            appendLine("  ATTEMPT=1")
            appendLine("  RC=1")
            appendLine("  while [ \"\$ATTEMPT\" -le 5 ]; do")
            appendLine("    echo \"[INFO] 第 \$ATTEMPT 次尝试启动后台服务: \$TARGET_COMPONENT\"")
            appendLine("    OUT=\"\$(am start-foreground-service --user 0 -n \"\$TARGET_COMPONENT\" -a \"\$START_ACTION\" 2>&1)\"")
            appendLine("    RC=\$?")
            appendLine("    if [ \"\$RC\" -eq 0 ]; then")
            appendLine("      [ -n \"\$OUT\" ] && printf '%s\\n' \"\$OUT\"")
            appendLine("      echo \"[OK] 已通过 start-foreground-service 启动后台监听服务\"")
            appendLine("      break")
            appendLine("    fi")
            appendLine("    echo \"[WARN] start-foreground-service 返回 rc=\$RC: \$OUT\"")
            appendLine("    OUT_FALLBACK=\"\$(am startservice --user 0 -n \"\$TARGET_COMPONENT\" -a \"\$START_ACTION\" 2>&1)\"")
            appendLine("    RC=\$?")
            appendLine("    if [ \"\$RC\" -eq 0 ]; then")
            appendLine("      [ -n \"\$OUT_FALLBACK\" ] && printf '%s\\n' \"\$OUT_FALLBACK\"")
            appendLine("      echo \"[OK] 已通过 startservice 启动后台监听服务\"")
            appendLine("      break")
            appendLine("    fi")
            appendLine("    echo \"[WARN] startservice 返回 rc=\$RC: \$OUT_FALLBACK\"")
            appendLine("    ATTEMPT=\$((ATTEMPT + 1))")
            appendLine("    [ \"\$ATTEMPT\" -le 5 ] && sleep 3")
            appendLine("  done")
            appendLine("  printf '=== [%s] 执行结束 (rc=%s) ===\\n' \"\$(date '+%Y-%m-%d %H:%M:%S')\" \"\$RC\"")
            appendLine(") >\"\$LOG_FILE\" 2>&1 &")
        }.trimEnd()

        return Result.success(script)
    }

    fun buildInstallServiceDScript(bootScript: String): Result<String> {
        if (bootScript.contains(HEREDOC_EOF)) {
            return Result.failure(IllegalArgumentException("脚本内容包含保留分隔符，已拒绝写入"))
        }
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("set -e")
            appendLine("if [ ! -d /data/adb ]; then")
            appendLine("  echo '[ERROR] 未找到 /data/adb 目录，当前 Root 方案可能不支持 service.d 开机脚本' >&2")
            appendLine("  exit 1")
            appendLine("fi")
            appendLine("mkdir -p '$SERVICE_D_DIR'")
            appendLine("cat <<'$HEREDOC_EOF' > '$SERVICE_D_SCRIPT_PATH'")
            appendLine(bootScript)
            appendLine(HEREDOC_EOF)
            appendLine("chmod 755 '$SERVICE_D_SCRIPT_PATH'")
            appendLine("chown 0:0 '$SERVICE_D_SCRIPT_PATH' 2>/dev/null || true")
            appendLine("if [ -x '$SERVICE_D_SCRIPT_PATH' ]; then")
            appendLine("  echo \"[OK] 已写入开机脚本: $SERVICE_D_SCRIPT_PATH\"")
            appendLine("  ls -l '$SERVICE_D_SCRIPT_PATH'")
            appendLine("else")
            appendLine("  echo '[ERROR] 开机脚本写入或赋权失败' >&2")
            appendLine("  exit 1")
            appendLine("fi")
        }.trimEnd()
        return Result.success(script)
    }

    fun buildRemoveServiceDScript(): String {
        return """
            #!/system/bin/sh
            if [ -f '$SERVICE_D_SCRIPT_PATH' ]; then
              rm -f '$SERVICE_D_SCRIPT_PATH'
              echo '[OK] 已移除开机脚本: $SERVICE_D_SCRIPT_PATH'
            else
              echo '[OK] 开机脚本不存在，无需移除'
            fi
        """.trimIndent()
    }

    fun buildCheckServiceDScript(): String {
        return """
            if [ -x '$SERVICE_D_SCRIPT_PATH' ]; then
              echo 'INSTALLED'
              ls -l '$SERVICE_D_SCRIPT_PATH'
            else
              echo 'NOT_INSTALLED'
            fi
        """.trimIndent()
    }

    fun buildReadServiceDLogScript(): String {
        return """
            if [ -f '$SERVICE_D_LOG_PATH' ]; then
              tail -n 120 '$SERVICE_D_LOG_PATH'
            else
              echo '暂无开机脚本执行日志（$SERVICE_D_LOG_PATH 尚未生成，设备重启执行后会写入此处）。'
            fi
        """.trimIndent()
    }

    fun buildNslookupScript(domain: String, dnsServer: String = ""): Result<String> {
        val cleanDomain = domain.trim()
        val cleanServer = dnsServer.trim()
        if (!IpValidator.isValidHostnameOrIp(cleanDomain)) {
            return Result.failure(IllegalArgumentException("域名或 IP 格式无效：$cleanDomain"))
        }
        if (cleanServer.isNotEmpty() &&
            !IpValidator.isValidIpv4(cleanServer) &&
            !IpValidator.isValidIpv6(cleanServer)
        ) {
            return Result.failure(IllegalArgumentException("DNS 服务器地址无效：$cleanServer"))
        }
        val args = if (cleanServer.isNotEmpty()) "'$cleanDomain' '$cleanServer'" else "'$cleanDomain'"
        val script = """
            export PATH="/system/bin:/system/xbin:/vendor/bin:${'$'}PATH"
            if command -v nslookup >/dev/null 2>&1; then
              echo "[METHOD] nslookup"
              nslookup $args
              exit ${'$'}?
            fi
            for BB in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox "${'$'}(command -v busybox 2>/dev/null)"; do
              if [ -n "${'$'}BB" ] && [ -x "${'$'}BB" ] && "${'$'}BB" nslookup -h >/dev/null 2>&1; then
                echo "[METHOD] busybox nslookup"
                "${'$'}BB" nslookup $args
                exit ${'$'}?
              fi
            done
            echo "NSLOOKUP_MISSING"
        """.trimIndent()
        return Result.success(script)
    }

    fun buildTracerouteScript(
        target: String,
        maxHops: Int = 15,
        ipMode: TracerouteIpMode = TracerouteIpMode.AUTO,
        interfaceName: String? = null,
    ): Result<String> {
        val rawTarget = IpValidator.unwrapIpv6Brackets(target)
        if (!IpValidator.isValidHostnameOrIp(rawTarget)) {
            return Result.failure(IllegalArgumentException("目标域名或 IP 格式无效：$rawTarget"))
        }
        val targetIsV4Literal = IpValidator.isValidIpv4(rawTarget)
        val targetIsV6Literal = IpValidator.isValidIpv6(rawTarget)
        if (ipMode == TracerouteIpMode.IPV4 && targetIsV6Literal) {
            return Result.failure(IllegalArgumentException("当前已选 IPv4 模式，请输入域名或 IPv4 地址"))
        }
        if (ipMode == TracerouteIpMode.IPV6 && targetIsV4Literal) {
            return Result.failure(IllegalArgumentException("当前已选 IPv6 模式，请输入域名或 IPv6 地址"))
        }
        val hops = maxHops.coerceIn(1, 30)
        val isV6 = when (ipMode) {
            TracerouteIpMode.IPV6 -> true
            TracerouteIpMode.IPV4 -> false
            TracerouteIpMode.AUTO -> targetIsV6Literal
        }
        val validIface = interfaceName?.trim()?.takeIf { IpValidator.isValidInterfaceName(it) && !isAutoInterface(it) }
        val cleanTarget = if (isV6 && IpValidator.isLinkLocalIpv6(rawTarget) && !rawTarget.contains("%") && validIface != null) {
            "$rawTarget%$validIface"
        } else {
            rawTarget
        }
        val modeTag = if (isV6) "IPv6" else "IPv4"
        val trCmd = if (isV6) "traceroute6" else "traceroute"
        val pingCmd = if (isV6) "ping6" else "ping"
        val familyFlag = if (isV6) "-6" else "-4"
        val pingIfaceFlag = if (isV6 && IpValidator.isLinkLocalIpv6(rawTarget) && validIface != null && !rawTarget.contains("%")) {
            "-I '$validIface' "
        } else {
            ""
        }
        val barePingTarget = if (pingIfaceFlag.isNotEmpty()) rawTarget else cleanTarget
        val script = """
            export PATH="/system/bin:/system/xbin:/vendor/bin:${'$'}PATH"
            if command -v $trCmd >/dev/null 2>&1; then
              echo "[METHOD] $trCmd ($modeTag)"
              TR_FLAG=""
              if [ "$ipMode" != "AUTO" ] && $trCmd --help 2>&1 | grep -q -- '$familyFlag'; then
                TR_FLAG="$familyFlag"
              fi
              $trCmd ${'$'}TR_FLAG -n -m $hops -w 2 '$cleanTarget'
              exit ${'$'}?
            fi
            for BB in /data/adb/magisk/busybox /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox "${'$'}(command -v busybox 2>/dev/null)"; do
              if [ -n "${'$'}BB" ] && [ -x "${'$'}BB" ] && "${'$'}BB" --list 2>/dev/null | grep -qx '$trCmd'; then
                echo "[METHOD] busybox $trCmd ($modeTag)"
                "${'$'}BB" $trCmd -n -m $hops -w 2 '$cleanTarget'
                exit ${'$'}?
              fi
            done
            echo "[METHOD] $pingCmd TTL 探测 ($modeTag · 最多 $hops 跳)"
            echo "traceroute ($modeTag) to $cleanTarget, $hops hops max"
            TTL=1
            while [ "${'$'}TTL" -le $hops ]; do
              OUT="${'$'}($pingCmd -n -c 1 -W 1 -t "${'$'}TTL" '$cleanTarget' 2>&1)"
              RC=${'$'}?
              case "${'$'}OUT" in
                *"Invalid argument"*|*"invalid argument"*|*"unknown host"*|*"bad address"*)
                  if [ -n "$pingIfaceFlag" ]; then
                    OUT="${'$'}($pingCmd $pingIfaceFlag-n -c 1 -W 1 -t "${'$'}TTL" '$barePingTarget' 2>&1)"
                    RC=${'$'}?
                  fi
                  ;;
              esac
              HOP_IP="${'$'}(printf '%s\n' "${'$'}OUT" | awk '
                /^[Ff]rom / { ip=${'$'}2; sub(/:.*/, "", ip); print ip; exit }
                /bytes from / { for(i=1;i<=NF;i++) if(${'$'}i=="from") { ip=${'$'}(i+1); sub(/:.*/, "", ip); print ip; exit } }
              ')"
              RTT="${'$'}(printf '%s\n' "${'$'}OUT" | sed -n 's/.*time=\([0-9.]*[[:space:]]*ms\).*/\1/p' | head -n1)"
              if [ -n "${'$'}HOP_IP" ]; then
                if [ -n "${'$'}RTT" ]; then
                  printf '%2d  %s  %s\n' "${'$'}TTL" "${'$'}HOP_IP" "${'$'}RTT"
                else
                  printf '%2d  %s\n' "${'$'}TTL" "${'$'}HOP_IP"
                fi
              else
                printf '%2d  *\n' "${'$'}TTL"
              fi
              if [ "${'$'}RC" -eq 0 ]; then
                echo "[DONE] 已到达目标"
                exit 0
              fi
              TTL=${'$'}((TTL + 1))
            done
            echo "[DONE] 已达到最大跳数 ($hops)"
        """.trimIndent()
        return Result.success(script)
    }
}

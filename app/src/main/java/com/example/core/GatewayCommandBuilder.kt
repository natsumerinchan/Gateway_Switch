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
    private const val HEREDOC_EOF = "__GWSW_SERVICE_D_EOF__"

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
    ): Result<String> {
        val errors = IpValidator.validateProfile(profile)
        if (errors.isNotEmpty()) {
            return Result.failure(IllegalArgumentException(errors.first()))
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
        lines += "      if [ -f /data/misc/net/rt_tables ]; then"
        lines += "        MAPPED=\"\$(awk -v id=\"\$RAW\" '\$1==id {print \$2; exit}' /data/misc/net/rt_tables 2>/dev/null | tr -d '\\r\\n ')\""
        lines += "        if [ -n \"\$MAPPED\" ]; then echo \"\$MAPPED\"; return; fi"
        lines += "      fi"
        lines += "      echo \"\$RAW\""
        lines += "      ;;"
        lines += "  esac"
        lines += "}"
        lines += "find_tables() {"
        lines += "  {"
        lines += "    ip rule show 2>/dev/null | grep -E \"oif \$IFACE( |\$)|lookup \$IFACE( |\$)\" | awk '{for(i=1;i<=NF;i++) if(\$i==\"lookup\") print \$(i+1)}'"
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
        lines += "# 确保网卡处于 UP 状态"
        lines += "ip link set dev \$IFACE up 2>/dev/null || true"
        lines += ""
        appendInterfaceConfigLines(
            lines = lines,
            indent = "",
            profile = profile,
            v4Gw = v4Gw,
            v6Gw = v6Gw,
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
            )
            lines += "if [ \"\$DNS_DONE\" -eq 0 ]; then"
            appendNatDnsLines(
                lines = lines,
                indent = "  ",
                profileV4Dns = profileV4Dns,
                profileV6Dns = profileV6Dns,
                v4Dns = v4Dns,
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
    ) {
        lines += "${indent}ALL_TABLES=\"\$(find_tables | tr '\\n' ' ' | sed 's/ *\$//')\""
        lines += "${indent}TABLE=\"\$(echo \"\$ALL_TABLES\" | awk '{print \$1}')\""
        lines += "${indent}echo \"[INFO] iface=\$IFACE tables=\${ALL_TABLES:-main} ip_bin=\$( [ -x /system/bin/ip ] && echo /system/bin/ip || command -v ip || echo missing )\""
        lines += ""

        // Step 1: Non-destructive IPv4 address switch
        if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
            val ip = profile.ipv4Address.trim()
            val prefix = profile.ipv4Prefix
            val newCidr = "$ip/$prefix"
            lines += "${indent}# 1. 无缝切换静态 IPv4 地址（先添加后清理旧地址，防止 netd 销毁策略路由表）"
            lines += "${indent}ip -4 addr replace '$newCidr' brd + dev \$IFACE 2>/dev/null || ip -4 addr add '$newCidr' brd + dev \$IFACE 2>/dev/null || true"
            lines += "${indent}for OLD_ADDR in \$(ip -4 addr show dev \$IFACE scope global 2>/dev/null | awk '/inet /{print \$2}'); do"
            lines += "${indent}  if [ \"\$OLD_ADDR\" != '$newCidr' ]; then"
            lines += "${indent}    ip -4 addr del \"\$OLD_ADDR\" dev \$IFACE 2>/dev/null || true"
            lines += "${indent}  fi"
            lines += "${indent}done"
            lines += "${indent}if [ -z \"\$ALL_TABLES\" ]; then"
            lines += "${indent}  ALL_TABLES=\"\$(find_tables | tr '\\n' ' ' | sed 's/ *\$//')\""
            lines += "${indent}  TABLE=\"\$(echo \"\$ALL_TABLES\" | awk '{print \$1}')\""
            lines += "${indent}fi"
            lines += "${indent}CUR_V4=\"\$(ip -4 addr show dev \$IFACE scope global 2>/dev/null | awk '/inet /{print \$2}' | tr '\\n' ' ')\""
            lines += "${indent}echo \"[OK] 内核 IPv4 地址: \${CUR_V4:-未获取到}\""
            lines += ""
        }

        // Step 2: IPv4 gateway (ensure subnet & host route exist in target table + onlink fallback)
        if (v4Gw.isNotEmpty()) {
            lines += "${indent}# 2. 配置 IPv4 默认网关（先补全直连子网/主机路由并支持 onlink，避免 Network is unreachable）"
            val subnetCidr = if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
                IpValidator.ipv4NetworkCidr(profile.ipv4Address, profile.ipv4Prefix)
            } else null
            val staticIp = if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
                profile.ipv4Address.trim()
            } else null

            if (subnetCidr != null && staticIp != null) {
                lines += "${indent}ip -4 route replace '$subnetCidr' dev \$IFACE scope link src '$staticIp' 2>/dev/null || ip -4 route replace '$subnetCidr' dev \$IFACE scope link 2>/dev/null || true"
            }
            lines += "${indent}ip -4 route replace '$v4Gw/32' dev \$IFACE scope link 2>/dev/null || true"
            lines += "${indent}ip -4 route replace default via '$v4Gw' dev \$IFACE 2>/dev/null || ip -4 route replace default via '$v4Gw' dev \$IFACE onlink 2>/dev/null || true"

            lines += "${indent}for TBL in \$ALL_TABLES; do"
            lines += "${indent}  if [ -z \"\$TBL\" ] || [ \"\$TBL\" = \"main\" ]; then continue; fi"
            if (subnetCidr != null && staticIp != null) {
                lines += "${indent}  ip -4 route replace '$subnetCidr' dev \$IFACE scope link src '$staticIp' table \"\$TBL\" 2>/dev/null || ip -4 route replace '$subnetCidr' dev \$IFACE scope link table \"\$TBL\" 2>/dev/null || true"
            }
            lines += "${indent}  ip -4 route replace '$v4Gw/32' dev \$IFACE scope link table \"\$TBL\" 2>/dev/null || true"
            lines += "${indent}  TARGET_TBL=\"\$TBL\""
            lines += "${indent}  if ! ip -4 route replace default via '$v4Gw' dev \$IFACE table \"\$TBL\" 2>/dev/null; then"
            lines += "${indent}    if ! ip -4 route replace default via '$v4Gw' dev \$IFACE onlink table \"\$TBL\" 2>/dev/null; then"
            lines += "${indent}      if [ \"\$TBL\" != \"\$IFACE\" ] && ip -4 route replace default via '$v4Gw' dev \$IFACE onlink table \"\$IFACE\" 2>/dev/null; then"
            lines += "${indent}        ip -4 route replace '$v4Gw/32' dev \$IFACE scope link table \"\$IFACE\" 2>/dev/null || true"
            lines += "${indent}        TARGET_TBL=\"\$IFACE\""
            lines += "${indent}      else"
            lines += "${indent}        echo \"[WARN] 无法写入 IPv4 策略路由表 \$TBL（请确认 /system/bin/ip 可用）\""
            lines += "${indent}        TARGET_TBL=\"\""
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
            lines += "${indent}    echo \"[OK] 策略路由表 \$TARGET_TBL (APP/fwmark): \${CUR_TBL_GW4:-未获取到}\""
            lines += "${indent}  fi"
            lines += "${indent}done"
            lines += "${indent}CUR_MAIN_GW4=\"\$(ip -4 route show table main dev \$IFACE default 2>/dev/null | head -n1)\""
            lines += "${indent}echo \"[OK] 主路由表 main (终端/无标记): \${CUR_MAIN_GW4:-未获取到}\""
            lines += ""
        }

        // Step 3: IPv6 gateway
        if (v6Gw.isNotEmpty()) {
            lines += "${indent}# 3. 配置 IPv6 默认网关（支持 fe80:: 链路本地与全球单播，兼容 onlink）"
            lines += "${indent}ip -6 route replace '$v6Gw/128' dev \$IFACE 2>/dev/null || true"
            lines += "${indent}ip -6 route replace default via '$v6Gw' dev \$IFACE 2>/dev/null || ip -6 route replace default via '$v6Gw' dev \$IFACE onlink 2>/dev/null || true"
            lines += "${indent}for TBL in \$ALL_TABLES; do"
            lines += "${indent}  if [ -z \"\$TBL\" ] || [ \"\$TBL\" = \"main\" ]; then continue; fi"
            lines += "${indent}  ip -6 route replace '$v6Gw/128' dev \$IFACE table \"\$TBL\" 2>/dev/null || true"
            lines += "${indent}  TARGET_TBL=\"\$TBL\""
            lines += "${indent}  if ! ip -6 route replace default via '$v6Gw' dev \$IFACE table \"\$TBL\" 2>/dev/null; then"
            lines += "${indent}    if ! ip -6 route replace default via '$v6Gw' dev \$IFACE onlink table \"\$TBL\" 2>/dev/null; then"
            lines += "${indent}      if [ \"\$TBL\" != \"\$IFACE\" ] && ip -6 route replace default via '$v6Gw' dev \$IFACE onlink table \"\$IFACE\" 2>/dev/null; then"
            lines += "${indent}        ip -6 route replace '$v6Gw/128' dev \$IFACE table \"\$IFACE\" 2>/dev/null || true"
            lines += "${indent}        TARGET_TBL=\"\$IFACE\""
            lines += "${indent}      else"
            lines += "${indent}        echo \"[WARN] 无法写入 IPv6 策略路由表 \$TBL\""
            lines += "${indent}        TARGET_TBL=\"\""
            lines += "${indent}      fi"
            lines += "${indent}    fi"
            lines += "${indent}  fi"
            lines += "${indent}  if [ -n \"\$TARGET_TBL\" ]; then"
            lines += "${indent}    for OLD_GW6 in \$(ip -6 route show table \"\$TARGET_TBL\" dev \$IFACE default 2>/dev/null | awk '{for(i=1;i<=NF;i++) if(\$i==\"via\") print \$(i+1)}'); do"
            lines += "${indent}      if [ \"\$OLD_GW6\" != '$v6Gw' ]; then"
            lines += "${indent}        ip -6 route del default via \"\$OLD_GW6\" dev \$IFACE table \"\$TARGET_TBL\" 2>/dev/null || true"
            lines += "${indent}      fi"
            lines += "${indent}    done"
            lines += "${indent}    CUR_TBL_GW6=\"\$(ip -6 route show table \"\$TARGET_TBL\" dev \$IFACE default 2>/dev/null | tr '\\n' '; ')\""
            lines += "${indent}    echo \"[OK] IPv6 策略路由表 \$TARGET_TBL: \${CUR_TBL_GW6:-未获取到}\""
            lines += "${indent}  fi"
            lines += "${indent}done"
            lines += "${indent}CUR_MAIN_GW6=\"\$(ip -6 route show table main dev \$IFACE default 2>/dev/null | head -n1)\""
            lines += "${indent}echo \"[OK] IPv6 主路由表 main: \${CUR_MAIN_GW6:-未获取到}\""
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
    ) {
        lines += "${indent}# 使用独立链 $NAT_CHAIN_NAME 将本机 DNS 查询 (UDP/TCP 53) 重定向到目标 DNS，恢复 DHCP 时自动卸载"
        lines += "${indent}DNS_ERR=0"
        if (profileV4Dns.isNotEmpty() || v4Dns.isNotEmpty()) {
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
        if (profileV6Dns.isNotEmpty()) {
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
        lines += "${indent}if [ \"\$DNS_ERR\" -ne 0 ]; then"
        lines += "${indent}  echo \"[WARN] 部分 DNS 规则未能写入，详见上方提示\""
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
            appendLine("# 1.5 移除开机自动应用脚本（如存在），防止重启后再次覆盖 DHCP")
            appendLine("if [ -f '$SERVICE_D_SCRIPT_PATH' ]; then")
            appendLine("  rm -f '$SERVICE_D_SCRIPT_PATH'")
            appendLine("  echo \"[OK] 已移除开机脚本: $SERVICE_D_SCRIPT_PATH\"")
            appendLine("fi")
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

    private fun buildDetectWifiSsidHelper(): List<String> = listOf(
        "detect_wifi_ssid() {",
        "  CUR_STATUS=\"\$(cmd wifi status 2>/dev/null || true)\"",
        "  case \"\$CUR_STATUS\" in",
        "    *\"Wifi is not connected\"*|*\"Wifi is disabled\"*)",
        "      echo \"\"; return ;;",
        "  esac",
        "  SSID=\"\$(printf '%s\\n' \"\$CUR_STATUS\" | sed -n 's/.*Wifi is connected to \"\\([^\"]*\\)\".*/\\1/p' | head -n1)\"",
        "  if [ -n \"\$SSID\" ] && [ \"\$SSID\" != \"<unknown ssid>\" ]; then",
        "    printf '%s' \"\$SSID\"; return",
        "  fi",
        "  if [ -n \"\$TARGET_IFACE\" ] && command -v iw >/dev/null 2>&1; then",
        "    SSID=\"\$(iw dev \"\$TARGET_IFACE\" link 2>/dev/null | sed -n 's/^[[:space:]]*SSID:[[:space:]]*//p' | head -n1)\"",
        "    if [ -n \"\$SSID\" ]; then printf '%s' \"\$SSID\"; return; fi",
        "  fi",
        "  if [ -n \"\$TARGET_IFACE\" ] && command -v wpa_cli >/dev/null 2>&1; then",
        "    SSID=\"\$(wpa_cli -i \"\$TARGET_IFACE\" status 2>/dev/null | sed -n 's/^ssid=//p' | head -n1)\"",
        "    if [ -n \"\$SSID\" ]; then printf '%s' \"\$SSID\"; return; fi",
        "  fi",
        "  echo \"\"",
        "}",
    )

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
     * Builds a self-contained Magisk / KernelSU / APatch `service.d` boot script.
     * Execution runs inside a background subshell so boot completion is never blocked.
     * `knownNetId` is intentionally omitted so Android's freshly assigned post-boot netId is detected dynamically.
     */
    fun buildServiceDBootScript(
        profile: GatewayProfile,
        delaySeconds: Int,
        existingIpv4Dns: List<String> = emptyList(),
        existingIpv6Dns: List<String> = emptyList(),
    ): Result<String> {
        val applyResult = buildApplyScript(
            profile = profile,
            knownNetId = null,
            existingIpv4Dns = existingIpv4Dns,
            existingIpv6Dns = existingIpv6Dns,
        )
        if (applyResult.isFailure) return applyResult

        val safeDelay = delaySeconds.coerceIn(5, 120)
        val safeNameComment = profile.name.replace("\n", " ").replace("\r", " ")
        val safeNameSingleQuoted = safeNameComment.replace("'", "'\"'\"'")
        val selectedIfaces = IpValidator.parseInterfaceList(profile.interfaceName)
        val isAuto = isAutoInterface(profile.interfaceName)
        val isMulti = !isAuto && selectedIfaces.size > 1
        val iface = selectedIfaces.first()
        val applyBody = applyResult.getOrThrow()
            .lineSequence()
            .filterNot { it == "#!/system/bin/sh" }
            .joinToString("\n")

        val ifaceComment = when {
            isAuto -> "自动检测 ($AUTO_INTERFACE)"
            isMulti -> selectedIfaces.joinToString(", ")
            else -> iface
        }
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("# 由「网关切换」自动生成，供 Magisk / KernelSU / APatch service.d 开机执行")
            appendLine("# 方案: $safeNameComment | 接口: $ifaceComment | 延迟: ${safeDelay}s")
            appendLine("export PATH=\"/system/bin:/system/xbin:/vendor/bin:\$PATH\"")
            appendLine("if [ -x /system/bin/ip ]; then")
            appendLine("  ip() { /system/bin/ip \"\$@\"; }")
            appendLine("fi")
            appendLine("LOG_FILE='$SERVICE_D_LOG_PATH'")
            appendLine("BOOT_DELAY=$safeDelay")
            when {
                isAuto -> {
                    buildDetectActiveLanIfaceHelper().forEach { appendLine(it) }
                    appendLine("TARGET_IFACE=''")
                }
                isMulti -> {
                    appendLine("TARGET_IFACES='${selectedIfaces.joinToString(" ")}'")
                    appendLine("TARGET_IFACE=''")
                }
                else -> {
                    appendLine("TARGET_IFACE='$iface'")
                }
            }
            val matchedSsids = if (profile.wifiSsidMatchEnabled) {
                IpValidator.parseSsidList(profile.matchedWifiSsids)
                    .filter { IpValidator.isValidWifiSsid(it) }
            } else {
                emptyList()
            }
            if (matchedSsids.isNotEmpty()) {
                buildDetectWifiSsidHelper().forEach { appendLine(it) }
                appendLine("ssid_matches() {")
                appendLine("  case \"\$1\" in")
                val pattern = matchedSsids.joinToString("|") { shellSingleQuote(it) }
                appendLine("    $pattern) return 0 ;;")
                appendLine("    *) return 1 ;;")
                appendLine("  esac")
                appendLine("}")
            }
            appendLine("")
            appendLine("(")
            appendLine("  printf '=== [%s] 开机自动应用开始: %s ===\\n' \"\$(date '+%Y-%m-%d %H:%M:%S')\" '$safeNameSingleQuoted'")
            appendLine("  # 1. 等待系统开机完成")
            appendLine("  WAIT_BOOT=0")
            appendLine("  while [ \"\$(getprop sys.boot_completed)\" != \"1\" ] && [ \"\$WAIT_BOOT\" -lt 120 ]; do")
            appendLine("    sleep 2")
            appendLine("    WAIT_BOOT=\$((WAIT_BOOT + 2))")
            appendLine("  done")
            appendLine("  # 2. 按用户设置延迟等待网络栈稳定")
            appendLine("  sleep \"\$BOOT_DELAY\"")
            when {
                isAuto -> {
                    appendLine("  # 3. 动态探测并等待活跃局域网网卡出现并 UP（最多 40 秒，兼容任意网卡名）")
                    appendLine("  WAIT_IF=0")
                    appendLine("  while [ \"\$WAIT_IF\" -lt 40 ]; do")
                    appendLine("    CAND_IF=\"\$(detect_active_lan_iface)\"")
                    appendLine("    if [ -n \"\$CAND_IF\" ] && ip link show dev \"\$CAND_IF\" 2>/dev/null | grep -q 'UP'; then")
                    appendLine("      TARGET_IFACE=\"\$CAND_IF\"")
                    appendLine("      break")
                    appendLine("    fi")
                    appendLine("    sleep 2")
                    appendLine("    WAIT_IF=\$((WAIT_IF + 2))")
                    appendLine("  done")
                    appendLine("  echo \"[INFO] 开机探测到的活跃网卡: \${TARGET_IFACE:-暂未就绪}\"")
                }
                isMulti -> {
                    appendLine("  # 3. 轮询等待任一勾选网卡出现并 UP（最多 40 秒）")
                    appendLine("  WAIT_IF=0")
                    appendLine("  while [ \"\$WAIT_IF\" -lt 40 ]; do")
                    appendLine("    for CAND_IF in \$TARGET_IFACES; do")
                    appendLine("      if ip link show dev \"\$CAND_IF\" 2>/dev/null | grep -q 'UP'; then")
                    appendLine("        TARGET_IFACE=\"\$CAND_IF\"")
                    appendLine("        break 2")
                    appendLine("      fi")
                    appendLine("    done")
                    appendLine("    sleep 2")
                    appendLine("    WAIT_IF=\$((WAIT_IF + 2))")
                    appendLine("  done")
                    appendLine("  echo \"[INFO] 开机就绪的首个目标网卡: \${TARGET_IFACE:-暂未就绪}\"")
                }
                else -> {
                    appendLine("  # 3. 轮询等待目标网卡出现并 UP（最多 30 秒）")
                    appendLine("  WAIT_IF=0")
                    appendLine("  while [ \"\$WAIT_IF\" -lt 30 ]; do")
                    appendLine("    if ip link show dev \"\$TARGET_IFACE\" 2>/dev/null | grep -q 'UP'; then")
                    appendLine("      break")
                    appendLine("    fi")
                    appendLine("    sleep 2")
                    appendLine("    WAIT_IF=\$((WAIT_IF + 2))")
                    appendLine("  done")
                }
            }
            appendLine("  # 4. 简要等待 Android netd 创建策略路由表（最多 10 秒）")
            appendLine("  WAIT_TBL=0")
            appendLine("  while [ -n \"\$TARGET_IFACE\" ] && [ \"\$WAIT_TBL\" -lt 10 ]; do")
            appendLine("    if ip rule show 2>/dev/null | grep -qE \"oif \$TARGET_IFACE( |\$)|lookup \$TARGET_IFACE( |\$)\"; then")
            appendLine("      break")
            appendLine("    fi")
            appendLine("    sleep 2")
            appendLine("    WAIT_TBL=\$((WAIT_TBL + 2))")
            appendLine("  done")
            if (profile.wifiSsidMatchEnabled && IpValidator.parseSsidList(profile.matchedWifiSsids).isNotEmpty()) {
                appendLine("  # 4.5 检查当前 Wi-Fi 名称（SSID）是否匹配方案要求")
                appendLine("  WAIT_SSID=0")
                appendLine("  CUR_SSID=\"\"")
                appendLine("  while [ \"\$WAIT_SSID\" -lt 16 ]; do")
                appendLine("    CUR_SSID=\"\$(detect_wifi_ssid)\"")
                appendLine("    if [ -n \"\$CUR_SSID\" ] && ssid_matches \"\$CUR_SSID\"; then")
                appendLine("      break")
                appendLine("    fi")
                appendLine("    sleep 2")
                appendLine("    WAIT_SSID=\$((WAIT_SSID + 2))")
                appendLine("  done")
                appendLine("  if [ -z \"\$CUR_SSID\" ] || ! ssid_matches \"\$CUR_SSID\"; then")
                appendLine("    echo \"[INFO] 当前 Wi-Fi (\${CUR_SSID:-未连接}) 未匹配方案限定名称，跳过自动应用\"")
                appendLine("    printf '=== [%s] 执行结束 (skipped) ===\\n' \"\$(date '+%Y-%m-%d %H:%M:%S')\"")
                appendLine("    exit 0")
                appendLine("  fi")
                appendLine("  echo \"[OK] Wi-Fi 名称匹配成功: \$CUR_SSID\"")
            }
            appendLine("  # 5. 在独立子 Shell 中执行方案切换（确保即使出错也能记录退出码）")
            appendLine("  (")
            appendLine(applyBody)
            appendLine("  )")
            appendLine("  RC=\$?")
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

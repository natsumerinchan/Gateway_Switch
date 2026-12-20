package com.example.core

/**
 * Generates injection-safe Root shell scripts for Android policy-routing & netd DNS updates.
 * Every interpolated token is strictly validated via [IpValidator] before being emitted.
 */
object GatewayCommandBuilder {

    fun buildApplyScript(profile: GatewayProfile): Result<String> {
        val errors = IpValidator.validateProfile(profile)
        if (errors.isNotEmpty()) {
            return Result.failure(IllegalArgumentException(errors.first()))
        }

        val iface = profile.interfaceName.trim()
        val v4Dns = IpValidator.parseDnsList(profile.ipv4Dns)
        val v6Dns = if (profile.ipv6Enabled) IpValidator.parseDnsList(profile.ipv6Dns) else emptyList()
        val allDns = (v4Dns + v6Dns).distinct()
        val v4Gw = profile.ipv4Gateway.trim()
        val v6Gw = if (profile.ipv6Enabled) IpValidator.stripZoneId(profile.ipv6Gateway) else ""

        val lines = mutableListOf<String>()
        lines += "#!/system/bin/sh"
        lines += "# 方案: ${profile.name.replace("\n", " ").replace("\r", " ")}"
        lines += "set -e"
        lines += "IFACE='$iface'"
        lines += ""
        lines += "# 确保网卡处于 UP 状态"
        lines += "ip link set dev \$IFACE up 2>/dev/null || true"
        lines += ""
        lines += "# 查找 Android 策略路由对应的接口路由表（排除 main/local/default）"
        lines += "find_table() {"
        lines += "  ip rule show 2>/dev/null | grep -E \"oif \$IFACE( |\$)|lookup \$IFACE( |\$)\" | awk '{for(i=1;i<=NF;i++) if(\$i==\"lookup\" && \$(i+1)!=\"local\" && \$(i+1)!=\"main\" && \$(i+1)!=\"default\" && \$(i+1)!=\"unspec\") {print \$(i+1); exit}}'"
        lines += "}"
        lines += "TABLE=\"\$(find_table)\""
        lines += "if [ -z \"\$TABLE\" ]; then"
        lines += "  TABLE=\"\$(ip -4 route show table all dev \$IFACE 2>/dev/null | awk '/default/{for(i=1;i<=NF;i++) if(\$i==\"table\" && \$(i+1)!=\"main\" && \$(i+1)!=\"local\") {print \$(i+1); exit}}')\""
        lines += "fi"
        lines += "if [ -z \"\$TABLE\" ]; then"
        lines += "  TABLE=\"\$(ip -6 route show table all dev \$IFACE 2>/dev/null | awk '/default/{for(i=1;i<=NF;i++) if(\$i==\"table\" && \$(i+1)!=\"main\" && \$(i+1)!=\"local\") {print \$(i+1); exit}}')\""
        lines += "fi"
        lines += "echo \"[INFO] iface=\$IFACE table=\${TABLE:-main}\""
        lines += ""

        // Step 1: Non-destructive IPv4 address switch (avoids dropping netd routing table)
        if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
            val ip = profile.ipv4Address.trim()
            val prefix = profile.ipv4Prefix
            val newCidr = "$ip/$prefix"
            lines += "# 1. 无缝切换静态 IPv4 地址（先添加后清理旧地址，防止 netd 销毁策略路由表）"
            lines += "ip -4 addr replace '$newCidr' brd + dev \$IFACE 2>/dev/null || ip -4 addr add '$newCidr' brd + dev \$IFACE 2>/dev/null || true"
            lines += "for OLD_ADDR in \$(ip -4 addr show dev \$IFACE scope global 2>/dev/null | awk '/inet /{print \$2}'); do"
            lines += "  if [ \"\$OLD_ADDR\" != '$newCidr' ]; then"
            lines += "    ip -4 addr del \"\$OLD_ADDR\" dev \$IFACE 2>/dev/null || true"
            lines += "  fi"
            lines += "done"
            lines += "if [ -z \"\$TABLE\" ]; then"
            lines += "  TABLE=\"\$(find_table)\""
            lines += "fi"
            lines += "echo \"[OK] IPv4 地址已设置为 $newCidr\""
            lines += ""
        }

        // Step 2: IPv4 gateway (ensure subnet & host route exist in target table + onlink fallback)
        if (v4Gw.isNotEmpty()) {
            lines += "# 2. 配置 IPv4 默认网关（先补全直连子网/主机路由并支持 onlink，避免 Network is unreachable）"
            val subnetCidr = if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
                IpValidator.ipv4NetworkCidr(profile.ipv4Address, profile.ipv4Prefix)
            } else null
            val staticIp = if (!profile.keepCurrentIpv4 && profile.ipv4Address.isNotBlank()) {
                profile.ipv4Address.trim()
            } else null

            // Main table
            if (subnetCidr != null && staticIp != null) {
                lines += "ip -4 route replace '$subnetCidr' dev \$IFACE scope link src '$staticIp' 2>/dev/null || ip -4 route replace '$subnetCidr' dev \$IFACE scope link 2>/dev/null || true"
            }
            lines += "ip -4 route replace '$v4Gw/32' dev \$IFACE scope link 2>/dev/null || true"
            lines += "ip -4 route replace default via '$v4Gw' dev \$IFACE 2>/dev/null || ip -4 route replace default via '$v4Gw' dev \$IFACE onlink 2>/dev/null || true"

            // Android per-interface policy routing table
            lines += "if [ -n \"\$TABLE\" ] && [ \"\$TABLE\" != \"main\" ]; then"
            if (subnetCidr != null && staticIp != null) {
                lines += "  ip -4 route replace '$subnetCidr' dev \$IFACE scope link src '$staticIp' table \"\$TABLE\" 2>/dev/null || ip -4 route replace '$subnetCidr' dev \$IFACE scope link table \"\$TABLE\" 2>/dev/null || true"
            }
            lines += "  ip -4 route replace '$v4Gw/32' dev \$IFACE scope link table \"\$TABLE\" 2>/dev/null || true"
            lines += "  ip -4 route replace default via '$v4Gw' dev \$IFACE table \"\$TABLE\" 2>/dev/null || ip -4 route replace default via '$v4Gw' dev \$IFACE onlink table \"\$TABLE\""
            lines += "fi"
            lines += "echo \"[OK] IPv4 网关已设置为 $v4Gw\""
            lines += ""
        }

        // Step 3: IPv6 gateway (ensure host route & onlink fallback to avoid Network is unreachable)
        if (v6Gw.isNotEmpty()) {
            lines += "# 3. 配置 IPv6 默认网关（支持 fe80:: 链路本地与全球单播，兼容 onlink）"
            lines += "ip -6 route replace '$v6Gw/128' dev \$IFACE 2>/dev/null || true"
            lines += "ip -6 route replace default via '$v6Gw' dev \$IFACE 2>/dev/null || ip -6 route replace default via '$v6Gw' dev \$IFACE onlink 2>/dev/null || true"
            lines += "if [ -n \"\$TABLE\" ] && [ \"\$TABLE\" != \"main\" ]; then"
            lines += "  ip -6 route replace '$v6Gw/128' dev \$IFACE table \"\$TABLE\" 2>/dev/null || true"
            lines += "  ip -6 route replace default via '$v6Gw' dev \$IFACE table \"\$TABLE\" 2>/dev/null || ip -6 route replace default via '$v6Gw' dev \$IFACE onlink table \"\$TABLE\""
            lines += "fi"
            lines += "echo \"[OK] IPv6 网关已设置为 $v6Gw\""
            lines += ""
        }

        // Step 4: IPv4 & IPv6 DNS via ndc resolver (Android 7-15+ compatible)
        if (allDns.isNotEmpty()) {
            val dnsArgs = allDns.joinToString(" ") { "'$it'" }
            lines += "# 4. 通过 Android netd/ndc 动态更新 DNS"
            lines += "NETID=\"\""
            lines += "if command -v ndc >/dev/null 2>&1; then"
            lines += "  NETID=\"\$(ndc network interface list 2>/dev/null | awk -v i=\"\$IFACE\" '\$2==i{print \$1}' | head -n1)\""
            lines += "fi"
            lines += "if [ -z \"\$NETID\" ]; then"
            lines += "  NETID=\"\$(dumpsys connectivity 2>/dev/null | grep -B 4 -A 8 \"InterfaceName: \$IFACE\" | grep -oE 'netId=[0-9]+' | head -n1 | cut -d= -f2)\""
            lines += "fi"
            lines += "if [ -n \"\$NETID\" ] && command -v ndc >/dev/null 2>&1; then"
            lines += "  ndc resolver setnetdns \"\$NETID\" \"\" $dnsArgs"
            lines += "  echo \"[OK] ndc DNS 已更新 (netId=\$NETID): ${allDns.joinToString(", ")}\""
            lines += "else"
            lines += "  echo \"[WARN] 未获取到 netId，尝试兼容方式写入 net.dns 属性\""
            allDns.take(4).forEachIndexed { idx, dns ->
                lines += "  setprop net.dns${idx + 1} '$dns' || true"
            }
            lines += "fi"
            // Always update interface property hint for debugging compatibility
            if (v4Dns.isNotEmpty()) {
                lines += "setprop dhcp.\$IFACE.dns1 '${v4Dns[0]}' 2>/dev/null || true"
                if (v4Dns.size > 1) {
                    lines += "setprop dhcp.\$IFACE.dns2 '${v4Dns[1]}' 2>/dev/null || true"
                }
            }
            lines += "echo \"[DONE] 网络参数切换完成\""
        } else {
            lines += "echo \"[DONE] 路由配置切换完成\""
        }

        return Result.success(lines.joinToString("\n"))
    }

    fun buildRestoreDhcpScript(interfaceName: String): Result<String> {
        val iface = interfaceName.trim()
        if (!IpValidator.isValidInterfaceName(iface)) {
            return Result.failure(IllegalArgumentException("网卡接口名称格式无效：$iface"))
        }

        val isWifi = iface.startsWith("wlan") || iface.startsWith("wifi")
        val script = buildString {
            appendLine("#!/system/bin/sh")
            appendLine("set -e")
            appendLine("IFACE='$iface'")
            if (isWifi) {
                appendLine("# 重启 Wi-Fi 以重新触发 DHCP 自动获取")
                appendLine("svc wifi disable")
                appendLine("sleep 1")
                appendLine("svc wifi enable")
                appendLine("echo \"[DONE] 已重启 Wi-Fi 接口，正在重新获取 DHCP 配置\"")
            } else {
                appendLine("# 刷新有线网卡并触发链路重协商")
                appendLine("ip -4 addr flush dev \$IFACE scope global || true")
                appendLine("ip link set dev \$IFACE down")
                appendLine("sleep 1")
                appendLine("ip link set dev \$IFACE up")
                appendLine("if command -v ndc >/dev/null 2>&1; then")
                appendLine("  ndc interface clearaddrs \$IFACE 2>/dev/null || true")
                appendLine("fi")
                appendLine("echo \"[DONE] 已重置接口 \$IFACE，等待 DHCP 重新分配\"")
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
        """.trimIndent()
    }

    fun buildPingScript(target: String, isIpv6: Boolean): Result<String> {
        val clean = target.trim()
        val valid = if (isIpv6) IpValidator.isValidIpv6(clean) else IpValidator.isValidIpv4(clean)
        if (!valid) {
            return Result.failure(IllegalArgumentException("目标 IP 格式无效：$clean"))
        }
        val cmd = if (isIpv6) "ping6 -c 2 -W 2 '$clean'" else "ping -c 2 -W 2 '$clean'"
        return Result.success(cmd)
    }
}

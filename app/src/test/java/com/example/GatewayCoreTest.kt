package com.example

import com.example.core.ActiveVpnInfo
import com.example.core.DnsQueryClient
import com.example.core.GatewayCommandBuilder
import com.example.core.GatewayProfile
import com.example.core.InterfaceSnapshot
import com.example.core.IpValidator
import com.example.core.Ipv6AddressScope
import com.example.core.KernelCapabilities
import com.example.core.KernelCapabilityChecker
import com.example.core.KernelCapabilityDisplayState
import com.example.core.KernelCapabilityKey
import com.example.core.KernelConfigValueState
import com.example.core.MacAddressMode
import com.example.core.MonitorNotificationFormatter
import com.example.core.MonitorNotificationStrings
import com.example.core.NetworkInspector
import com.example.core.NotificationDisplayConfig
import com.example.core.RootShell
import com.example.core.SavedVpnState
import com.example.core.TracerouteIpMode
import com.example.core.VpnController
import com.example.core.WebAccessChecker
import com.example.core.WebCheckFamily
import com.example.core.WebCheckIpMode
import com.example.core.WifiAutomationCoordinator
import com.example.data.ThemeMode
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayCoreTest {

    @Test
    fun ipv4Validation() {
        assertTrue(IpValidator.isValidIpv4("192.168.1.2"))
        assertTrue(IpValidator.isValidIpv4("10.0.0.1"))
        assertTrue(IpValidator.isValidIpv4("0.0.0.0"))
        assertFalse(IpValidator.isValidIpv4("256.1.1.1"))
        assertFalse(IpValidator.isValidIpv4("192.168.01.1"))
        assertFalse(IpValidator.isValidIpv4("192.168.1.1; rm -rf /"))
        assertFalse(IpValidator.isValidIpv4(""))
    }

    @Test
    fun ipv6Validation() {
        assertTrue(IpValidator.isValidIpv6("fe80::1"))
        assertTrue(IpValidator.isValidIpv6("fe80::1%wlan0"))
        assertTrue(IpValidator.isValidIpv6("2400:3200::1"))
        assertTrue(IpValidator.isValidIpv6("2606:4700:4700::1111"))
        assertFalse(IpValidator.isValidIpv6("fe80:::1"))
        assertFalse(IpValidator.isValidIpv6("2400::3200::1"))
        assertFalse(IpValidator.isValidIpv6("fe80::1;id"))
        assertFalse(IpValidator.isValidIpv6("192.168.1.1"))
    }

    @Test
    fun cidrAndMaskConversion() {
        assertEquals("255.255.255.0", IpValidator.prefixToSubnetMask(24))
        assertEquals("255.255.0.0", IpValidator.prefixToSubnetMask(16))
        assertEquals(24, IpValidator.subnetMaskToPrefix("255.255.255.0"))
        assertEquals(25, IpValidator.subnetMaskToPrefix("255.255.255.128"))
        assertNull(IpValidator.subnetMaskToPrefix("255.0.255.0"))
    }

    @Test
    fun commandBuilderGeneratesFullDualStackScript() {
        val profile = GatewayProfile(
            name = "旁路由 OpenWrt",
            interfaceName = "wlan0",
            keepCurrentIpv4 = false,
            ipv4Address = "192.168.1.150",
            ipv4Prefix = 24,
            ipv4Gateway = "192.168.1.2",
            ipv4Dns = "192.168.1.2, 223.5.5.5",
            ipv6Enabled = true,
            ipv6Gateway = "fe80::1",
            ipv6Dns = "2400:3200::1",
        )
        val result = GatewayCommandBuilder.buildApplyScript(profile)
        assertTrue(result.isSuccess)
        val script = result.getOrThrow()
        assertFalse(script.contains("ip -4 addr flush"))
        assertFalse(script.contains("ip -4 addr replace"))
        assertFalse(script.contains("ip -4 addr add"))
        assertFalse(script.contains("ip -4 addr del"))
        assertTrue(script.contains("ip -4 route replace '192.168.1.2/32' dev \$IFACE scope link"))
        assertTrue(script.contains("ip -4 route replace default via '192.168.1.2' dev \$IFACE metric 100"))
        assertTrue(script.contains("onlink table \"\$TBL\""))
        assertTrue(script.contains("ALL_TABLES="))
        assertTrue(script.contains("ip -4 route del default via \"\$OLD_GW\""))
        assertTrue(script.contains("ip -6 route replace default via 'fe80::1' dev \$IFACE metric 100 pref high"))
        assertTrue(script.contains("ip -6 route del default via 'fe80::1' dev \$IFACE metric 1024"))
        assertTrue(script.contains("ndc resolver setnetdns"))
        assertTrue(script.contains("'192.168.1.2' '223.5.5.5' '2400:3200::1'"))
    }

    @Test
    fun commandBuilderKeepCurrentIpv4SkipsAddrChangeAndAddsHostRoute() {
        val profile = GatewayProfile(
            name = "仅切旁路由网关",
            interfaceName = "wlan0",
            keepCurrentIpv4 = true,
            ipv4Gateway = "192.168.1.2",
            ipv4Dns = "192.168.1.2",
        )
        val script = GatewayCommandBuilder.buildApplyScript(profile).getOrThrow()
        assertFalse(script.contains("ip -4 addr flush"))
        assertFalse(script.contains("ip -4 addr replace"))
        assertTrue(script.contains("ip -4 route replace '192.168.1.2/32' dev \$IFACE scope link"))
        assertTrue(script.contains("ip -4 route replace default via '192.168.1.2'"))
    }

    @Test
    fun commandBuilderRejectsShellInjection() {
        val evil = GatewayProfile(
            name = "Bad",
            interfaceName = "wlan0; id",
            ipv4Gateway = "192.168.1.1",
        )
        assertTrue(GatewayCommandBuilder.buildApplyScript(evil).isFailure)
        assertTrue(GatewayCommandBuilder.buildRestoreDhcpScript("wlan0 && reboot").isFailure)
    }

    @Test
    fun commandBuilderAddsHostRouteWhenGatewayOutsideSubnet() {
        val profile = GatewayProfile(
            name = "Cross Subnet",
            interfaceName = "eth0",
            keepCurrentIpv4 = false,
            ipv4Address = "10.0.1.50",
            ipv4Prefix = 24,
            ipv4Gateway = "10.0.2.1",
        )
        val script = GatewayCommandBuilder.buildApplyScript(profile).getOrThrow()
        assertFalse(script.contains("ip -4 addr replace"))
        assertFalse(script.contains("ip -4 addr add"))
        assertTrue(script.contains("ip -4 route replace '10.0.2.1/32' dev \$IFACE scope link"))
        assertTrue(script.contains("onlink"))
    }

    @Test
    fun ipv6DnsOnlyPreservesExistingIpv4DnsAndUsesKnownNetId() {
        val profile = GatewayProfile(
            name = "仅改 IPv6 DNS",
            interfaceName = "wlan0",
            keepCurrentIpv4 = true,
            ipv6Enabled = true,
            ipv6Dns = "2400:3200::1, 2402:4e00::",
        )
        val script = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = 104,
            existingIpv4Dns = listOf("192.168.1.1"),
        ).getOrThrow()
        assertTrue(script.contains("NETID=\"104\""))
        assertTrue(script.contains("'192.168.1.1' '2400:3200::1' '2402:4e00::'"))
        assertTrue(script.contains("ndc resolver flushnet"))
        assertTrue(script.contains("GWSW_DNS"))
        assertTrue(script.contains("ip6tables -t nat -A GWSW_DNS -p udp --dport 53 -j DNAT --to-destination '[2400:3200::1]:53'"))
    }

    @Test
    fun restoreDhcpCleansNatAndEthernetStaticConfig() {
        val script = GatewayCommandBuilder.buildRestoreDhcpScript("eth0").getOrThrow()
        assertTrue(script.contains("iptables -t nat -X GWSW_DNS"))
        assertTrue(script.contains("ip6tables -t nat -X GWSW_DNS"))
        assertFalse(script.contains("rm -f '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))
        assertTrue(script.contains("/data/misc/apexdata/com.android.ethernet/ipconfig.txt"))
        assertTrue(script.contains("rm -f \"\$CFG\""))
    }

    @Test
    fun serviceDBootScriptLaunchesBackgroundServiceSafely() {
        val bootScript = GatewayCommandBuilder.buildServiceDBootScript(
            packageName = "com.aistudio.gatewayswitch.rkpwzm",
            delaySeconds = 15,
        ).getOrThrow()

        assertTrue(bootScript.startsWith("#!/system/bin/sh"))
        assertTrue(bootScript.contains("BOOT_DELAY=15"))
        assertTrue(bootScript.contains("sys.boot_completed"))
        assertTrue(bootScript.contains("sys.user.0.ce_available"))
        assertTrue(bootScript.contains("RUNNING_UNLOCKED"))
        assertTrue(bootScript.contains("pm path \"\$TARGET_PKG\""))
        assertTrue(bootScript.contains("TARGET_PKG='com.aistudio.gatewayswitch.rkpwzm'"))
        assertTrue(
            bootScript.contains(
                "TARGET_COMPONENT='com.aistudio.gatewayswitch.rkpwzm/${GatewayCommandBuilder.DEFAULT_MONITOR_SERVICE_CLASS}'",
            ),
        )
        assertTrue(bootScript.contains("START_ACTION='${GatewayCommandBuilder.DEFAULT_MONITOR_START_ACTION}'"))
        assertTrue(bootScript.contains("am start-foreground-service --user 0 -n \"\$TARGET_COMPONENT\" -a \"\$START_ACTION\""))
        assertTrue(bootScript.contains("am startservice --user 0 -n \"\$TARGET_COMPONENT\" -a \"\$START_ACTION\""))
        assertTrue(bootScript.contains("LOG_FILE='${GatewayCommandBuilder.SERVICE_D_LOG_PATH}'"))
        assertTrue(bootScript.contains(") >\"\$LOG_FILE\" 2>&1 &"))
        assertFalse(bootScript.contains("ip route"))
        assertFalse(bootScript.contains("GWSW_DNS"))

        // Reject shell injection in identifiers
        assertTrue(
            GatewayCommandBuilder.buildServiceDBootScript("com.example;id").isFailure,
        )
        assertTrue(
            GatewayCommandBuilder.buildServiceDBootScript(
                packageName = "com.example.app",
                serviceClassName = "com.example.Svc && reboot",
            ).isFailure,
        )
        assertTrue(
            GatewayCommandBuilder.buildServiceDBootScript(
                packageName = "com.example.app",
                startAction = "bad action",
            ).isFailure,
        )

        val installScript = GatewayCommandBuilder.buildInstallServiceDScript(bootScript).getOrThrow()
        assertTrue(installScript.contains("mkdir -p '${GatewayCommandBuilder.SERVICE_D_DIR}'"))
        assertTrue(installScript.contains("chmod 755 '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))
        assertTrue(installScript.contains("cat <<'__GWSW_SERVICE_D_EOF__' > '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))

        assertTrue(GatewayCommandBuilder.buildInstallServiceDScript("__GWSW_SERVICE_D_EOF__").isFailure)

        val removeScript = GatewayCommandBuilder.buildRemoveServiceDScript()
        assertTrue(removeScript.contains("rm -f '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))
    }

    @Test
    fun hostnameValidationAndDiagnosticScriptsRejectInjection() {
        assertTrue(IpValidator.isValidHostname("www.baidu.com"))
        assertTrue(IpValidator.isValidHostname("example-1.local"))
        assertFalse(IpValidator.isValidHostname("192.168.1.1"))
        assertFalse(IpValidator.isValidHostname("-v"))
        assertFalse(IpValidator.isValidHostname("baidu.com;id"))
        assertTrue(IpValidator.isValidHostnameOrIp("223.5.5.5"))
        assertTrue(IpValidator.isValidHostnameOrIp("2400:3200::1"))

        val nsScript = GatewayCommandBuilder.buildNslookupScript("www.baidu.com", "223.5.5.5").getOrThrow()
        assertTrue(nsScript.contains("nslookup 'www.baidu.com' '223.5.5.5'"))
        assertTrue(nsScript.contains("NSLOOKUP_MISSING"))
        assertTrue(GatewayCommandBuilder.buildNslookupScript("baidu.com;id").isFailure)
        assertTrue(GatewayCommandBuilder.buildNslookupScript("baidu.com", "1.1.1.1 && id").isFailure)

        val trV4 = GatewayCommandBuilder.buildTracerouteScript("223.5.5.5", 15).getOrThrow()
        assertTrue(trV4.contains("-n -m 15 -w 2 '223.5.5.5'"))
        assertTrue(trV4.contains("ping -n -c 1 -W 1 -t"))
        assertTrue(trV4.contains("[[:space:]]*ms"))

        val trV6 = GatewayCommandBuilder.buildTracerouteScript("2400:3200::1", 8).getOrThrow()
        assertTrue(trV6.contains("traceroute6"))
        assertTrue(trV6.contains("ping6 -n -c 1 -W 1 -t"))
        assertTrue(GatewayCommandBuilder.buildTracerouteScript("-h").isFailure)

        val trHostV6 = GatewayCommandBuilder.buildTracerouteScript(
            "www.baidu.com",
            12,
            TracerouteIpMode.IPV6,
        ).getOrThrow()
        assertTrue(trHostV6.contains("traceroute6"))
        assertTrue(trHostV6.contains("ping6 -n -c 1 -W 1 -t"))
        assertTrue(trHostV6.contains("(IPv6)"))

        val trHostV4 = GatewayCommandBuilder.buildTracerouteScript(
            "www.baidu.com",
            12,
            TracerouteIpMode.IPV4,
        ).getOrThrow()
        assertTrue(trHostV4.contains("traceroute "))
        assertTrue(trHostV4.contains("ping -n -c 1 -W 1 -t"))
        assertTrue(trHostV4.contains("(IPv4)"))

        assertTrue(
            GatewayCommandBuilder.buildTracerouteScript("223.5.5.5", 10, TracerouteIpMode.IPV6).isFailure,
        )
        assertTrue(
            GatewayCommandBuilder.buildTracerouteScript("2400:3200::1", 10, TracerouteIpMode.IPV4).isFailure,
        )
    }

    @Test
    fun dnsQueryClientBuildsAndParsesARecordPacket() {
        val query = DnsQueryClient.buildQueryPacket(0x1234, "example.com", DnsQueryClient.TYPE_A)
        assertEquals(0x12.toByte(), query[0])
        assertEquals(0x34.toByte(), query[1])
        assertEquals(7.toByte(), query[12]) // "example"

        // Construct a synthetic DNS response echoing the query with 1 A record (93.184.216.34, TTL 60)
        val resp = query.copyOf(query.size + 16)
        resp[2] = 0x81.toByte() // QR=1, RD=1
        resp[3] = 0x80.toByte() // RA=1, RCODE=0
        resp[7] = 0x01.toByte() // ANCOUNT=1
        var p = query.size
        resp[p++] = 0xC0.toByte() // pointer to offset 12
        resp[p++] = 0x0C.toByte()
        resp[p++] = 0x00; resp[p++] = 0x01 // TYPE A
        resp[p++] = 0x00; resp[p++] = 0x01 // CLASS IN
        resp[p++] = 0x00; resp[p++] = 0x00; resp[p++] = 0x00; resp[p++] = 60 // TTL 60
        resp[p++] = 0x00; resp[p++] = 0x04 // RDLENGTH 4
        resp[p++] = 93.toByte(); resp[p++] = 184.toByte(); resp[p++] = 216.toByte(); resp[p] = 34.toByte()

        val parsed = DnsQueryClient.parseResponsePacket(resp, expectedTxId = 0x1234, durationMs = 12)
        assertEquals(0, parsed.rcode)
        assertEquals("NOERROR", parsed.rcodeName)
        assertEquals(1, parsed.records.size)
        assertEquals("93.184.216.34", parsed.records.first().value)
        assertEquals(60L, parsed.records.first().ttlSeconds)
    }

    @Test
    fun autoSharedInterfaceAndArbitraryLanNames() {
        val autoProfile = GatewayProfile(
            name = "共用旁路由",
            interfaceName = GatewayCommandBuilder.AUTO_INTERFACE,
            keepCurrentIpv4 = true,
            ipv4Gateway = "192.168.1.10",
            ipv4Dns = "192.168.1.10",
        )

        // 1. Dynamic script (preview / boot) uses detect_active_lan_iface and excludes cellular/VPN
        val dynamicScript = GatewayCommandBuilder.buildApplyScript(autoProfile).getOrThrow()
        assertTrue(dynamicScript.contains("detect_active_lan_iface()"))
        assertTrue(dynamicScript.contains("IFACE=\"\$(detect_active_lan_iface)\""))
        assertTrue(dynamicScript.contains("rmnet*|ccmni*"))
        assertTrue(dynamicScript.contains("tun*|tap*|ppp*"))

        // 2. Explicit override targets arbitrary interface name directly
        val overrideScript = GatewayCommandBuilder.buildApplyScript(
            profile = autoProfile,
            overrideInterfaceName = "enx00e04c680123",
        ).getOrThrow()
        assertTrue(overrideScript.contains("IFACE='enx00e04c680123'"))
        assertFalse(overrideScript.contains("IFACE=\"\$(detect_active_lan_iface)\""))

        // 3. Invalid override or literal "auto" override rejected
        assertTrue(
            GatewayCommandBuilder.buildApplyScript(autoProfile, overrideInterfaceName = "eth0;id").isFailure,
        )
        assertTrue(
            GatewayCommandBuilder.buildApplyScript(autoProfile, overrideInterfaceName = "auto").isFailure,
        )

        // 4. Restore DHCP treats non-wlan* wireless names as Wi-Fi
        val wlpRestore = GatewayCommandBuilder.buildRestoreDhcpScript("wlp2s0").getOrThrow()
        assertTrue(wlpRestore.contains("svc wifi disable"))
        assertTrue(wlpRestore.contains("svc wifi enable"))

        // 6. Denylist-based LAN interface discovery accepts arbitrary physical/USB LAN names
        listOf(
            "wlan0",
            "eth0",
            "enp0s3",
            "enx00e04c680123",
            "ens33",
            "eno1",
            "wlp2s0",
            "mlan0",
            "swlan0",
            "usb0",
            "rndis0",
            "lan0",
            "br0",
        ).forEach { name ->
            assertTrue("Expected LAN interface accepted: $name", NetworkInspector.isRelevantLanInterface(name))
        }

        // Rejects loopback, cellular, VPN, tunnel, dummy interfaces
        listOf(
            "",
            "lo",
            "rmnet_data0",
            "r_rmnet_data0",
            "rev_rmnet0",
            "vgate0",
            "epdg0",
            "ims0",
            "p2p0",
            "veth0",
            "ccmni0",
            "pdp0",
            "clat4",
            "v4-rmnet_data0",
            "tun0",
            "tap0",
            "ppp0",
            "dummy0",
            "ip_vti0",
            "ip6tnl0",
            "sit0",
            "wlan0;id",
        ).forEach { name ->
            assertFalse("Expected non-LAN interface rejected: $name", NetworkInspector.isRelevantLanInterface(name))
        }
    }

    @Test
    fun multiInterfaceSelectionAndScripts() {
        // 1. Validation accepts comma-separated valid names and deduplicates
        assertEquals(
            listOf("wlan0", "eth0", "enx00e04c680123"),
            IpValidator.parseInterfaceList("wlan0, eth0，enx00e04c680123, wlan0"),
        )

        // 2. Rejects mixing auto with manual interfaces
        val mixed = GatewayProfile(
            name = "Mixed",
            interfaceName = "auto, wlan0",
            keepCurrentIpv4 = true,
            ipv4Gateway = "192.168.1.10",
        )
        assertTrue(IpValidator.validateProfileMessages(mixed).any { it.resId == R.string.val_auto_iface_exclusive })
        assertTrue(GatewayCommandBuilder.buildApplyScript(mixed).isFailure)

        // 3. Rejects shell separators (never split on ';' or whitespace)
        val injected = GatewayProfile(
            name = "Bad",
            interfaceName = "wlan0; id",
            keepCurrentIpv4 = true,
            ipv4Gateway = "192.168.1.10",
        )
        assertTrue(GatewayCommandBuilder.buildApplyScript(injected).isFailure)

        // 4. Multi-interface apply script iterates over selected interfaces and shares NAT DNS
        val multi = GatewayProfile(
            name = "双网卡旁路由",
            interfaceName = "wlan0, enx00e04c680123",
            keepCurrentIpv4 = true,
            ipv4Gateway = "192.168.1.10",
            ipv4Dns = "192.168.1.10",
        )
        assertTrue(IpValidator.validateProfile(multi).isEmpty())
        val applyScript = GatewayCommandBuilder.buildApplyScript(multi, knownNetId = 105).getOrThrow()
        assertTrue(applyScript.contains("TARGET_IFACES='wlan0 enx00e04c680123'"))
        assertTrue(applyScript.contains("for IFACE in \$TARGET_IFACES; do"))
        assertTrue(applyScript.contains("NEED_NAT_DNS=1"))
        assertTrue(applyScript.contains("if [ \"\$NEED_NAT_DNS\" -ne 0 ]; then"))
        // Should NOT reuse single knownNetId across multiple interfaces
        assertFalse(applyScript.contains("NETID=\"105\""))
    }

    @Test
    fun linkLocalIpv6PingAndTracerouteScope() {
        assertEquals("fe80::1", IpValidator.unwrapIpv6Brackets("[fe80::1]"))
        assertEquals("fe80::1%wlan0", IpValidator.unwrapIpv6Brackets(" [fe80::1%wlan0] "))
        assertTrue(IpValidator.isLinkLocalIpv6("fe80::1"))
        assertTrue(IpValidator.isLinkLocalIpv6("[fe80::1]"))
        assertTrue(IpValidator.isLinkLocalIpv6("fe80::1%wlan0"))
        assertFalse(IpValidator.isLinkLocalIpv6("2400:3200::1"))

        val pingScoped = GatewayCommandBuilder.buildPingScript("fe80::1", isIpv6 = true, interfaceName = "wlan0").getOrThrow()
        assertTrue(pingScoped.contains("ping6 -c 2 -W 2 'fe80::1%wlan0'"))
        assertTrue(pingScoped.contains("ping6 -c 2 -W 2 -I 'wlan0' 'fe80::1'"))

        val pingBracketed = GatewayCommandBuilder.buildPingScript("[fe80::1]", isIpv6 = true, interfaceName = "enx00e04c680123").getOrThrow()
        assertTrue(pingBracketed.contains("ping6 -c 2 -W 2 'fe80::1%enx00e04c680123'"))
        assertFalse(pingBracketed.contains("[fe80::1]"))

        val pingNoIface = GatewayCommandBuilder.buildPingScript("fe80::1", isIpv6 = true, interfaceName = null)
        assertTrue(pingNoIface.isFailure)

        val pingGlobal = GatewayCommandBuilder.buildPingScript("[2400:3200::1]", isIpv6 = true, interfaceName = "wlan0").getOrThrow()
        assertEquals("ping6 -c 2 -W 2 '2400:3200::1'", pingGlobal)

        val trScoped = GatewayCommandBuilder.buildTracerouteScript(
            target = "[fe80::1]",
            maxHops = 8,
            ipMode = TracerouteIpMode.IPV6,
            interfaceName = "wlan0",
        ).getOrThrow()
        assertTrue(trScoped.contains("'fe80::1%wlan0'"))
        assertTrue(trScoped.contains("-I 'wlan0'"))
    }

    @Test
    fun parseAndClassifyAllIpv6Addresses() {
        assertTrue(IpValidator.isUlaIpv6("fd12:3456:789a::1"))
        assertTrue(IpValidator.isUlaIpv6("fc00::1"))
        assertFalse(IpValidator.isUlaIpv6("fe80::1"))
        assertFalse(IpValidator.isUlaIpv6("240e:3b1::1"))

        val sample = """
            3: wlan0: <BROADCAST,MULTICAST,UP,LOWER_UP> mtu 1500 state UP qlen 3000
                inet6 240e:3b1:5c53:b1e0:abcd:1234:5678:90ab/64 scope global temporary dynamic
                   valid_lft 258123sec preferred_lft 85123sec
                inet6 240e:3b1:5c53:b1e0:1111:2222:3333:4444/64 scope global dynamic mngtmpaddr noprefixroute
                   valid_lft 259199sec preferred_lft 172799sec
                inet6 fd12:3456:789a::42/64 scope global temporary deprecated dynamic
                   valid_lft 123sec preferred_lft 0sec
                inet6 fd12:3456:789a::10/64 scope global noprefixroute
                   valid_lft forever preferred_lft forever
                inet6 fe80::2b:d1ff:fecb:c08f/64 scope link
                   valid_lft forever preferred_lft forever
        """.trimIndent()

        val parsed = NetworkInspector.parseIp6AddrShow(sample)
        assertEquals(5, parsed.size)

        // Order: GLOBAL -> GLOBAL_TEMP -> ULA (active before deprecated) -> LINK_LOCAL
        assertEquals(Ipv6AddressScope.GLOBAL, parsed[0].scope)
        assertEquals("240e:3b1:5c53:b1e0:1111:2222:3333:4444", parsed[0].address)
        assertFalse(parsed[0].isTemporary) // mngtmpaddr must NOT be marked temporary

        assertEquals(Ipv6AddressScope.GLOBAL_TEMP, parsed[1].scope)
        assertTrue(parsed[1].isTemporary)
        assertEquals(64, parsed[1].prefixLength)

        assertEquals(Ipv6AddressScope.ULA, parsed[2].scope)
        assertEquals("fd12:3456:789a::10", parsed[2].address)
        assertFalse(parsed[2].isDeprecated)

        assertEquals(Ipv6AddressScope.ULA, parsed[3].scope)
        assertEquals("fd12:3456:789a::42", parsed[3].address)
        assertTrue(parsed[3].isTemporary)
        assertTrue(parsed[3].isDeprecated)

        assertEquals(Ipv6AddressScope.LINK_LOCAL, parsed[4].scope)
        assertEquals("fe80::2b:d1ff:fecb:c08f", parsed[4].address)
    }

    @Test
    fun parsePublicIpResponseValidatesStrictly() {
        assertEquals("203.0.113.42", NetworkInspector.parsePublicIpResponse("203.0.113.42\n", isIpv6 = false))
        assertEquals("203.0.113.42", NetworkInspector.parsePublicIpResponse("  203.0.113.42 \r\n", isIpv6 = false))
        assertEquals(
            "240e:3b1:5c53:b1e0::1",
            NetworkInspector.parsePublicIpResponse("240e:3b1:5c53:b1e0::1\n", isIpv6 = true),
        )

        // Family mismatch rejected
        assertNull(NetworkInspector.parsePublicIpResponse("240e:3b1::1\n", isIpv6 = false))
        assertNull(NetworkInspector.parsePublicIpResponse("203.0.113.42\n", isIpv6 = true))

        // Zone ID, HTML/error pages, empty/null rejected
        assertNull(NetworkInspector.parsePublicIpResponse("fe80::1%wlan0\n", isIpv6 = true))
        assertNull(NetworkInspector.parsePublicIpResponse("<html>502 Bad Gateway</html>", isIpv6 = false))
        assertNull(NetworkInspector.parsePublicIpResponse("error", isIpv6 = true))
        assertNull(NetworkInspector.parsePublicIpResponse("   \n", isIpv6 = false))
        assertNull(NetworkInspector.parsePublicIpResponse(null, isIpv6 = true))
    }

    @Test
    fun wifiSsidParsingMatchingAndAutoDhcpScripts() {
        // Parsing SSID outputs across Android shell tools
        assertEquals("HomeWiFi_5G", NetworkInspector.parseWifiSsidFromOutput("""Wifi is connected to "HomeWiFi_5G""""))
        assertEquals("客厅 Wi-Fi", NetworkInspector.parseWifiSsidFromOutput("""Wifi is connected to "客厅 Wi-Fi""""))
        assertNull(NetworkInspector.parseWifiSsidFromOutput("Wifi is not connected"))
        assertNull(NetworkInspector.parseWifiSsidFromOutput("Wifi is disabled"))
        assertEquals("OfficeAP", NetworkInspector.parseWifiSsidFromOutput("bssid=aa:bb\nssid=OfficeAP\nmode=station"))
        assertEquals(
            "MyRouter",
            NetworkInspector.parseWifiSsidFromOutput("Connected to aa:bb:cc:dd:ee:ff (on wlan0)\n\tSSID: MyRouter"),
        )
        assertEquals(
            "Lab-5G",
            NetworkInspector.parseWifiSsidFromOutput("""mWifiInfo SSID: "Lab-5G", BSSID: 11:22:33:44:55:66"""),
        )
        assertNull(NetworkInspector.cleanWifiSsid("<unknown ssid>"))
        assertNull(NetworkInspector.cleanWifiSsid("0x"))
        assertTrue(NetworkInspector.isWifiExplicitlyDisabledOrTurningOff("Wifi is disabled"))
        assertTrue(NetworkInspector.isWifiExplicitlyDisabledOrTurningOff("Wifi is turning off"))
        assertFalse(NetworkInspector.isWifiExplicitlyDisabledOrTurningOff("Wifi is not connected"))
        assertFalse(NetworkInspector.isWifiExplicitlyDisabledOrTurningOff("Wifi is turning on"))

        // Profile SSID list & validation
        assertEquals(listOf("Home", "Home_5G"), IpValidator.parseSsidList("\"Home\", Home_5G，\"Home\""))
        val invalidEmpty = GatewayProfile(
            name = "WiFi限定",
            interfaceName = "wlan0",
            ipv4Gateway = "192.168.1.2",
            wifiSsidMatchEnabled = true,
            matchedWifiSsids = "",
        )
        assertTrue(IpValidator.validateProfile(invalidEmpty).any { it.contains("Wi-Fi") })

        val matchedProfile = invalidEmpty.copy(
            matchedWifiSsids = "Home, Home's 5G",
            autoRestoreDhcpOnDisconnect = true,
        )
        assertTrue(IpValidator.validateProfile(matchedProfile).isEmpty())
        assertTrue(IpValidator.matchesWifiSsid(matchedProfile, "Home"))
        assertTrue(IpValidator.matchesWifiSsid(matchedProfile, "Home's 5G"))
        assertFalse(IpValidator.matchesWifiSsid(matchedProfile, "CoffeeShop"))
        assertFalse(IpValidator.matchesWifiSsid(matchedProfile, null))

        // Auto-restore DHCP on disconnect must NOT toggle Wi-Fi back on
        val disconnectScript = GatewayCommandBuilder.buildAutoRestoreDhcpScript("wlan0", reconnectWifi = false).getOrThrow()
        assertTrue(disconnectScript.contains("GWSW_DNS"))
        assertFalse(disconnectScript.contains("svc wifi enable"))
        assertFalse(disconnectScript.contains("rm -f '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))

        // Auto-restore DHCP on switch to unmatched Wi-Fi DOES renew Wi-Fi DHCP while preserving service.d
        val switchScript = GatewayCommandBuilder.buildAutoRestoreDhcpScript("wlan0", reconnectWifi = true).getOrThrow()
        assertTrue(switchScript.contains("svc wifi disable"))
        assertTrue(switchScript.contains("svc wifi enable"))
        assertFalse(switchScript.contains("rm -f '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))
    }

    @Test
    fun isProfileActiveOnSnapshotDetectsPostRebootResetAndNatDns() {
        val profile = GatewayProfile(
            name = "旁路由",
            interfaceName = "wlan0",
            keepCurrentIpv4 = true,
            ipv4Gateway = "192.168.1.2",
            ipv4Dns = "192.168.1.2, 223.5.5.5",
            ipv6Enabled = true,
            ipv6Gateway = "fe80::2",
            ipv6Dns = "fe80::2",
            wifiSsidMatchEnabled = true,
            matchedWifiSsids = "Home",
            isLastApplied = true, // Stale persisted flag from before reboot!
        )

        // Fresh post-reboot DHCP state: MUST return false so auto-apply re-runs!
        val dhcpSnap = InterfaceSnapshot(
            interfaceName = "wlan0",
            isUp = true,
            ipv4Address = "192.168.1.120",
            ipv4Gateway = "192.168.1.1",
            ipv4DnsServers = listOf("192.168.1.1"),
            ipv6Gateway = "fe80::1",
            ipv6DnsServers = listOf("fe80::1"),
        )
        assertFalse(WifiAutomationCoordinator.isProfileActiveOnSnapshot(profile, dhcpSnap))

        // NAT DNS redirect active + gateways match -> returns true (no duplicate apply)
        val natActiveSnap = InterfaceSnapshot(
            interfaceName = "wlan0",
            isUp = true,
            ipv4Address = "192.168.1.120",
            ipv4Gateway = "192.168.1.2",
            ipv4DnsServers = listOf("192.168.1.2"),
            ipv6Gateway = "FE80::2%wlan0",
            ipv6DnsServers = listOf("fe80::2"),
            activeDnsOverrideNote = "IPv4 DNS NAT 重定向 · IPv6 DNS NAT 重定向",
        )
        assertTrue(WifiAutomationCoordinator.isProfileActiveOnSnapshot(profile, natActiveSnap))

        // Gateway matches but DNS reverted to DHCP -> returns false
        val partialSnap = natActiveSnap.copy(
            ipv4DnsServers = listOf("192.168.1.1"),
            activeDnsOverrideNote = "",
        )
        assertFalse(WifiAutomationCoordinator.isProfileActiveOnSnapshot(profile, partialSnap))
    }

    private fun testNotificationStrings(): MonitorNotificationStrings = MonitorNotificationStrings(
        noRootDetail = "未获取 Root 权限",
        noRootShort = "未获 Root",
        autoPausedDetail = "自动配置：已暂停",
        autoPausedShort = "自动配置已暂停",
        activeProfile = { "当前方案：$it" },
        autoWaitingDetail = "自动配置：等待匹配 Wi-Fi",
        autoWaitingShort = "等待匹配",
        wifiConnected = { "Wi-Fi：$it" },
        wifiDisconnectedDetail = "Wi-Fi：未连接",
        wifiDisconnectedShort = "未连 Wi-Fi",
        ifaceName = { "网卡：$it" },
        ipv4Addr = { "IPv4 地址：$it" },
        ipv4Gw = { "IPv4 网关：$it" },
        ipv4GwShort = { "GW $it" },
        ipv4Dns = { "IPv4 DNS：$it" },
        ipv6Gw = { "IPv6 网关：$it" },
        ipv6Dns = { "IPv6 DNS：$it" },
        updatedAt = { "更新于：$it" },
        valueNone = "无",
        monitoringNetwork = "正在监听网络变化",
    )

    @Test
    fun monitorNotificationFormatterFormatsAllModes() {
        val strings = testNotificationStrings()
        val snap = InterfaceSnapshot(
            interfaceName = "wlan0",
            isUp = true,
            ipv4Address = "192.168.1.120",
            ipv4Prefix = 24,
            ipv4Gateway = "192.168.1.2",
            ipv4DnsServers = listOf("192.168.1.2", "223.5.5.5"),
            ipv6Gateway = "fe80::2",
            ipv6DnsServers = listOf("2400:3200::1"),
        )
        val full = MonitorNotificationFormatter.format(
            config = NotificationDisplayConfig(
                showWifiSsid = true,
                showInterfaceName = true,
                showIpv4Address = true,
                showIpv4Gateway = true,
                showIpv4Dns = true,
                showIpv6Gateway = true,
                showIpv6Dns = true,
                showAutoConfigAndProfile = true,
                showUpdatedTime = true,
            ),
            hasRoot = true,
            autoConfigEnabled = true,
            currentWifiSsid = "Home_5G",
            snapshot = snap,
            activeProfileName = "旁路由 OpenWrt",
            updatedAtMillis = 1_700_000_000_000L,
            strings = strings,
        )
        assertTrue(full.summaryText.contains("旁路由 OpenWrt"))
        assertTrue(full.summaryText.contains("Home_5G"))
        assertTrue(full.expandedText.contains("当前方案：旁路由 OpenWrt"))
        assertTrue(full.expandedText.contains("Wi-Fi：Home_5G"))
        assertTrue(full.expandedText.contains("网卡：wlan0\nIPv4 地址：192.168.1.120/24"))
        assertTrue(full.expandedText.contains("IPv4 网关：192.168.1.2"))
        assertTrue(full.expandedText.contains("IPv4 DNS：192.168.1.2, 223.5.5.5"))
        assertTrue(full.expandedText.contains("IPv6 网关：fe80::2"))
        assertTrue(full.expandedText.contains("IPv6 DNS：2400:3200::1"))
        assertTrue(full.expandedText.contains("更新于："))

        val paused = MonitorNotificationFormatter.format(
            config = NotificationDisplayConfig(
                showWifiSsid = true,
                showInterfaceName = false,
                showIpv4Address = false,
                showIpv4Gateway = false,
                showIpv4Dns = false,
                showIpv6Gateway = false,
                showIpv6Dns = false,
                showAutoConfigAndProfile = true,
                showUpdatedTime = false,
            ),
            hasRoot = true,
            autoConfigEnabled = false,
            currentWifiSsid = "Office",
            snapshot = snap,
            activeProfileName = "旁路由 OpenWrt",
            updatedAtMillis = null,
            strings = strings,
        )
        assertTrue(paused.expandedText.contains("自动配置：已暂停"))
        assertFalse(paused.expandedText.contains("旁路由 OpenWrt"))

        val noRoot = MonitorNotificationFormatter.format(
            config = NotificationDisplayConfig(
                showWifiSsid = false,
                showInterfaceName = false,
                showIpv4Address = false,
                showIpv4Gateway = false,
                showIpv4Dns = false,
                showIpv6Gateway = false,
                showIpv6Dns = false,
                showAutoConfigAndProfile = false,
                showUpdatedTime = false,
            ),
            hasRoot = false,
            autoConfigEnabled = true,
            currentWifiSsid = null,
            snapshot = null,
            activeProfileName = null,
            updatedAtMillis = null,
            strings = strings,
        )
        assertTrue(noRoot.summaryText.contains("未获 Root"))
        assertTrue(noRoot.expandedText.contains("未获取 Root 权限"))

        val emptyFallback = MonitorNotificationFormatter.format(
            config = NotificationDisplayConfig(
                showWifiSsid = false,
                showInterfaceName = false,
                showIpv4Address = false,
                showIpv4Gateway = false,
                showIpv4Dns = false,
                showIpv6Gateway = false,
                showIpv6Dns = false,
                showAutoConfigAndProfile = false,
                showUpdatedTime = false,
            ),
            hasRoot = true,
            autoConfigEnabled = false,
            currentWifiSsid = null,
            snapshot = null,
            activeProfileName = null,
            updatedAtMillis = null,
            strings = strings,
        )
        assertEquals("自动配置已暂停", emptyFallback.summaryText)
        assertEquals("自动配置已暂停", emptyFallback.expandedText)

        val ethernetSnap = InterfaceSnapshot(
            interfaceName = "eth0",
            isUp = true,
            isDefaultActive = true,
            ipv4Address = "192.168.1.4",
            ipv4Prefix = 24,
            ipv4Gateway = "192.168.1.1",
            ipv4DnsServers = listOf("192.168.1.1"),
            ipv6Gateway = "fe80::1",
            ipv6DnsServers = listOf("fe80::1%eth0"),
        )
        val ethernetConnected = MonitorNotificationFormatter.format(
            config = NotificationDisplayConfig(
                showWifiSsid = true,
                showInterfaceName = true,
                showIpv4Address = true,
                showIpv4Gateway = true,
                showIpv4Dns = true,
                showIpv6Gateway = true,
                showIpv6Dns = true,
                showAutoConfigAndProfile = true,
                showUpdatedTime = false,
            ),
            hasRoot = true,
            autoConfigEnabled = true,
            currentWifiSsid = null,
            snapshot = ethernetSnap,
            activeProfileName = null,
            updatedAtMillis = null,
            strings = strings,
        )
        assertFalse(ethernetConnected.expandedText.contains("Wi-Fi：未连接"))
        assertFalse(ethernetConnected.summaryText.contains("未连 Wi-Fi"))
        assertTrue(ethernetConnected.expandedText.contains("网卡：eth0\nIPv4 地址：192.168.1.4/24"))
        assertTrue(ethernetConnected.expandedText.contains("IPv4 网关：192.168.1.1"))

        val splitToggles = MonitorNotificationFormatter.format(
            config = NotificationDisplayConfig(
                showWifiSsid = false,
                showInterfaceName = false,
                showIpv4Address = true,
                showIpv4Gateway = false,
                showIpv4Dns = false,
                showIpv6Gateway = true,
                showIpv6Dns = false,
                showAutoConfigAndProfile = false,
                showUpdatedTime = false,
            ),
            hasRoot = true,
            autoConfigEnabled = true,
            currentWifiSsid = null,
            snapshot = ethernetSnap,
            activeProfileName = null,
            updatedAtMillis = null,
            strings = strings,
        )
        assertFalse(splitToggles.expandedText.contains("网卡："))
        assertTrue(splitToggles.expandedText.contains("IPv4 地址：192.168.1.4/24"))
        assertTrue(splitToggles.expandedText.contains("IPv6 网关：fe80::1"))
        assertFalse(splitToggles.expandedText.contains("IPv6 DNS："))

        val ethernetDisconnected = MonitorNotificationFormatter.format(
            config = NotificationDisplayConfig(
                showWifiSsid = true,
                showInterfaceName = true,
                showIpv4Address = true,
                showIpv4Gateway = false,
                showIpv4Dns = false,
                showIpv6Gateway = false,
                showIpv6Dns = false,
                showAutoConfigAndProfile = false,
                showUpdatedTime = false,
            ),
            hasRoot = true,
            autoConfigEnabled = true,
            currentWifiSsid = null,
            snapshot = InterfaceSnapshot(interfaceName = "eth0", isUp = false),
            activeProfileName = null,
            updatedAtMillis = null,
            strings = strings,
        )
        assertTrue(ethernetDisconnected.expandedText.contains("Wi-Fi：未连接"))
        assertTrue(ethernetDisconnected.expandedText.contains("网卡：eth0"))
        assertTrue(ethernetDisconnected.expandedText.contains("IPv4 地址：无"))
    }

    @Test
    fun selectBestMatchedProfilePrefersActiveInterfaceAndLastApplied() {
        val interfaces = listOf(
            InterfaceSnapshot(interfaceName = "wlan0", isUp = true, isDefaultActive = true, ipv4Address = "192.168.1.10"),
            InterfaceSnapshot(interfaceName = "eth0", isUp = true, isDefaultActive = false, ipv4Address = "192.168.2.10"),
        )
        // Profile A has lower sortOrder, B has newer lastAppliedAt (even after DHCP cleared isLastApplied),
        // C is bound to eth0 with an even newer lastAppliedAt.
        val profileA = GatewayProfile(
            id = 1,
            name = "主路由",
            interfaceName = "wlan0",
            wifiSsidMatchEnabled = true,
            matchedWifiSsids = "Home",
            isLastApplied = false,
            lastAppliedAt = 1_000L,
            sortOrder = 0,
            updatedAt = 5_000L,
        )
        val profileB = GatewayProfile(
            id = 2,
            name = "旁路由",
            interfaceName = "wlan0",
            wifiSsidMatchEnabled = true,
            matchedWifiSsids = "Home",
            isLastApplied = false,
            lastAppliedAt = 2_000L,
            sortOrder = 1,
            updatedAt = 3_000L,
        )
        val profileC = GatewayProfile(
            id = 3,
            name = "有线旁路由",
            interfaceName = "eth0",
            wifiSsidMatchEnabled = true,
            matchedWifiSsids = "Home",
            isLastApplied = false,
            lastAppliedAt = 9_000L,
            sortOrder = 0,
            updatedAt = 9_000L,
        )

        // When wlan0 is active, profileC (eth0) is filtered out and profileB (newer lastAppliedAt) wins over A.
        val pickedWifi = WifiAutomationCoordinator.selectBestMatchedProfile(
            profiles = listOf(profileA, profileB, profileC),
            currentSsid = "Home",
            interfaces = interfaces,
            preferredInterfaceName = "wlan0",
        )
        assertEquals(2L, pickedWifi?.id)

        // An `auto` profile with the newest lastAppliedAt beats explicit wlan0 profiles.
        val profileAuto = profileB.copy(id = 4, name = "自动旁路由", interfaceName = "auto", lastAppliedAt = 4_000L)
        val pickedAuto = WifiAutomationCoordinator.selectBestMatchedProfile(
            profiles = listOf(profileA, profileB, profileAuto),
            currentSsid = "Home",
            interfaces = interfaces,
            preferredInterfaceName = "wlan0",
        )
        assertEquals(4L, pickedAuto?.id)

        // When eth0 becomes default active, profileC (eth0) wins.
        val ethActive = listOf(
            InterfaceSnapshot(interfaceName = "wlan0", isUp = true, isDefaultActive = false, ipv4Address = "192.168.1.10"),
            InterfaceSnapshot(interfaceName = "eth0", isUp = true, isDefaultActive = true, ipv4Address = "192.168.2.10"),
        )
        val pickedEth = WifiAutomationCoordinator.selectBestMatchedProfile(
            profiles = listOf(profileA, profileB, profileC),
            currentSsid = "Home",
            interfaces = ethActive,
            preferredInterfaceName = "wlan0",
        )
        assertEquals(3L, pickedEth?.id)

        // When no profile has ever been applied, falls back to sortOrder ASC.
        val neverApplied = listOf(
            profileA.copy(id = 10, lastAppliedAt = null, sortOrder = 2),
            profileB.copy(id = 11, lastAppliedAt = null, sortOrder = 1),
        )
        val pickedFallback = WifiAutomationCoordinator.selectBestMatchedProfile(
            profiles = neverApplied,
            currentSsid = "Home",
            interfaces = interfaces,
            preferredInterfaceName = "wlan0",
        )
        assertEquals(11L, pickedFallback?.id)

        // When no profile matches the active interface, falls back to SSID matches rather than returning null.
        val onlyEth = listOf(profileC.copy(lastAppliedAt = 1_000L))
        val pickedSecondary = WifiAutomationCoordinator.selectBestMatchedProfile(
            profiles = onlyEth,
            currentSsid = "Home",
            interfaces = interfaces,
            preferredInterfaceName = "wlan0",
        )
        assertEquals(3L, pickedSecondary?.id)
    }

    @Test
    fun batchedKernelInspectScriptAndParserWorkSafely() {
        val script = NetworkInspector.buildBatchedKernelInspectScript(listOf("wlan0", "eth0;id", "enx001122"))
        assertTrue(script.contains("IP_BIN=/system/bin/ip"))
        assertTrue(script.contains("ADDR4:wlan0"))
        assertTrue(script.contains("ROUTE6:enx001122"))
        assertFalse(script.contains("eth0;id"))

        val sampleOutput = """
            ===GWSW_SEC:DNSRESOLVER===
            NetId: 101
              DNS servers: 192.168.1.2
            ===GWSW_SEC:NAT4===
            -A GWSW_DNS -p udp --dport 53 -j DNAT --to-destination 192.168.1.2:53
            ===GWSW_SEC:NAT6===
            ===GWSW_SEC:ADDR4:wlan0===
            inet 192.168.1.120/24 brd 192.168.1.255 scope global wlan0
            ===GWSW_SEC:ROUTE4:wlan0===
            default via 192.168.1.2 dev wlan0 table 1020
        """.trimIndent()

        val parsed = NetworkInspector.parseBatchedKernelOutput(sampleOutput)
        assertTrue(parsed["DNSRESOLVER"].orEmpty().contains("NetId: 101"))
        assertTrue(parsed["NAT4"].orEmpty().contains("--to-destination 192.168.1.2:53"))
        assertEquals("", parsed["NAT6"])
        assertTrue(parsed["ADDR4:wlan0"].orEmpty().contains("192.168.1.120/24"))
        assertTrue(parsed["ROUTE4:wlan0"].orEmpty().contains("default via 192.168.1.2"))
    }

    @Test
    fun themeModeFromStorageHandlesAllValuesAndFallback() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("system"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromStorage("light"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromStorage("dark"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage(null))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromStorage("invalid"))
    }

    @Test
    fun rootShellTimeoutPreservesPartialOutputAndReturnsTimeoutCode() = runBlocking {
        val shell = RootShell()
        val result = shell.executeUnprivileged(
            command = listOf("sh", "-c", "echo hop1; echo hop2; sleep 5"),
            timeoutSeconds = 1,
        )
        assertEquals(RootShell.EXIT_TIMEOUT, result.exitCode)
        assertTrue(result.stdout.contains("hop1"))
        assertTrue(result.stdout.contains("hop2"))
        assertTrue(result.stderr.contains("Command timed out"))
        assertFalse(result.stderr.contains("Unable to invoke su"))
    }

    @Test
    fun rootShellMissingExecutableReturnsCannotExecuteCode() = runBlocking {
        val shell = RootShell()
        val result = shell.executeUnprivileged(
            command = listOf("/nonexistent/binary/gwsw_missing_cmd"),
            timeoutSeconds = 2,
        )
        assertEquals(RootShell.EXIT_CANNOT_EXECUTE, result.exitCode)
        assertFalse(result.stderr.contains("Command timed out"))
    }

    @Test
    fun webAccessCheckerParsesUrlsAndHeadersStrictly() {
        val bare = WebAccessChecker.parseUrl("www.google.com").getOrThrow()
        assertEquals("https://www.google.com/", bare.normalizedUrl)
        assertEquals("www.google.com", bare.hostHeader)
        assertEquals(443, bare.port)
        assertTrue(bare.isHttps)
        assertFalse(bare.isIpLiteral)

        val v6 = WebAccessChecker.parseUrl("http://[2001:db8::1]:8080/health?v=1#frag").getOrThrow()
        assertEquals("2001:db8::1", v6.bareHost)
        assertEquals("[2001:db8::1]:8080", v6.hostHeader)
        assertEquals("/health?v=1", v6.requestTarget)
        assertFalse(v6.isHttps)
        assertTrue(v6.isIpLiteral)

        assertTrue(WebAccessChecker.parseUrl("").isFailure)
        assertTrue(WebAccessChecker.parseUrl("ftp://example.com").isFailure)
        assertTrue(WebAccessChecker.parseUrl("https://bad host.com").isFailure)

        val okHeaders = WebAccessChecker.parseHttpHeaders(
            "HTTP/1.1 200 OK\r\nServer: gws\r\nContent-Type: text/html\r\n",
        ).getOrThrow()
        assertEquals(200, okHeaders.statusCode)
        assertEquals("OK", okHeaders.statusMessage)
        assertEquals("gws", okHeaders.serverHeader)

        val redirectHeaders = WebAccessChecker.parseHttpHeaders(
            "HTTP/1.1 301 Moved Permanently\r\nLocation: https://www.google.com/\r\n",
        ).getOrThrow()
        assertEquals(301, redirectHeaders.statusCode)
        assertEquals("https://www.google.com/", redirectHeaders.locationHeader)

        assertTrue(WebAccessChecker.parseHttpHeaders("").isFailure)
        assertTrue(WebAccessChecker.parseHttpHeaders("NOT_HTTP").isFailure)
    }

    @Test
    fun webAccessCheckerRequiresHttp200OnLoopbackServer() = runBlocking {
        val checker = WebAccessChecker()

        // 1. 200 OK counts as success
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val port = server.localPort
            val worker = thread {
                server.accept().use { sock ->
                    val input = sock.getInputStream().bufferedReader()
                    var line = input.readLine()
                    while (!line.isNullOrEmpty()) {
                        line = input.readLine()
                    }
                    val resp = "HTTP/1.1 200 OK\r\nServer: gws\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(resp.toByteArray(Charsets.ISO_8859_1))
                    sock.getOutputStream().flush()
                }
            }
            val result = checker.check("http://127.0.0.1:$port/", WebCheckIpMode.IPV4, timeoutMs = 3000)
            worker.join(2000)
            assertTrue(result.overallSuccess)
            val v4 = result.results.single()
            assertEquals(WebCheckFamily.IPV4, v4.family)
            assertEquals(200, v4.statusCode)
            assertEquals("gws", v4.serverHeader)
            assertEquals("127.0.0.1", v4.resolvedIp)
        }

        // 2. 301 redirect is NOT considered success (strict HTTP 200 rule)
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val port = server.localPort
            val worker = thread {
                server.accept().use { sock ->
                    val input = sock.getInputStream().bufferedReader()
                    var line = input.readLine()
                    while (!line.isNullOrEmpty()) {
                        line = input.readLine()
                    }
                    val resp = "HTTP/1.1 301 Moved Permanently\r\nLocation: https://www.google.com/\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(resp.toByteArray(Charsets.ISO_8859_1))
                    sock.getOutputStream().flush()
                }
            }
            val result = checker.check("http://127.0.0.1:$port/", WebCheckIpMode.IPV4, timeoutMs = 3000)
            worker.join(2000)
            assertFalse(result.overallSuccess)
            val v4 = result.results.single()
            assertFalse(v4.success)
            assertEquals(301, v4.statusCode)
            assertEquals("https://www.google.com/", v4.locationHeader)
        }

        // 3. Requesting IPv6 against an IPv4 literal reports missing IPv6 cleanly
        val mismatch = checker.check("http://127.0.0.1:80/", WebCheckIpMode.IPV6, timeoutMs = 2000)
        assertFalse(mismatch.overallSuccess)
        assertEquals(WebCheckFamily.IPV6, mismatch.results.single().family)
        assertTrue(mismatch.results.single().errorMessage.orEmpty().contains("IPv6"))
    }

    @Test
    fun macAddressParsingAndClassification() {
        // normalizeMac handles casing/whitespace and filters placeholder/broadcast values
        assertEquals("DA:A1:19:11:22:33", NetworkInspector.normalizeMac("  da:a1:19:11:22:33  "))
        assertNull(NetworkInspector.normalizeMac("00:00:00:00:00:00"))
        assertNull(NetworkInspector.normalizeMac("02:00:00:00:00:00"))
        assertNull(NetworkInspector.normalizeMac("ff:ff:ff:ff:ff:ff"))
        assertNull(NetworkInspector.normalizeMac("not-a-mac"))
        assertNull(NetworkInspector.normalizeMac(null))

        // IEEE 802 locally administered unicast bit check
        assertTrue(NetworkInspector.isLocallyAdministeredMac("DA:A1:19:11:22:33"))
        assertTrue(NetworkInspector.isLocallyAdministeredMac("6E:12:34:56:78:9A"))
        assertFalse(NetworkInspector.isLocallyAdministeredMac("AC:BC:32:11:22:33"))
        assertFalse(NetworkInspector.isLocallyAdministeredMac("03:00:00:00:00:01")) // multicast bit set

        // parseLinkEtherMac prefers link/ether and falls back to SYS_MAC
        val ipLinkOutput = """
            12: wlan0: <BROADCAST,MULTICAST,UP,LOWER_UP> mtu 1500 qdisc mq state UP qlen 3000
                link/ether 7a:b1:22:33:44:55 brd ff:ff:ff:ff:ff:ff
            SYS_MAC: ac:bc:32:99:88:77
        """.trimIndent()
        assertEquals("7A:B1:22:33:44:55", NetworkInspector.parseLinkEtherMac(ipLinkOutput))
        assertEquals(
            "AC:BC:32:99:88:77",
            NetworkInspector.parseLinkEtherMac("SYS_MAC: ac:bc:32:99:88:77\n"),
        )
        assertNull(NetworkInspector.parseLinkEtherMac("link/ether 00:00:00:00:00:00"))

        // parsePermanentMac extracts ethtool -P output
        assertEquals(
            "AC:BC:32:11:22:33",
            NetworkInspector.parsePermanentMac("Permanent address: ac:bc:32:11:22:33"),
        )
        assertNull(NetworkInspector.parsePermanentMac("Permanent address: 02:00:00:00:00:00"))

        // parseActiveWifiMacInfo matches active network by Net ID
        val dumpsysById = """
            mWifiInfo SSID: "Home_5G", BSSID: 11:22:33:44:55:66, MAC: de:ad:be:ef:00:01, Net ID: 7
             ID: 3 SSID: "Guest" PROVIDER-NAME: null
               macRandomizationSetting: 0
               mRandomizedMacAddress: 02:00:00:00:00:00
            * ID: 7 SSID: "Home_5G" PROVIDER-NAME: null
               macRandomizationSetting: 1
               mRandomizedMacAddress: de:ad:be:ef:00:01
        """.trimIndent()
        val infoById = NetworkInspector.parseActiveWifiMacInfo(dumpsysById)
        assertEquals("DE:AD:BE:EF:00:01", infoById.wifiInfoMac)
        assertEquals(1, infoById.randomizationSetting)
        assertEquals("DE:AD:BE:EF:00:01", infoById.randomizedMacHint)

        // parseActiveWifiMacInfo matches by SSID when Net ID is absent
        val dumpsysBySsid = """
            mWifiInfo SSID: "Office", BSSID: aa:bb:cc:dd:ee:ff, MAC: 02:00:00:00:00:00
             ID: 1 SSID: "Office"
               macRandomizationSetting: 0
        """.trimIndent()
        val infoBySsid = NetworkInspector.parseActiveWifiMacInfo(dumpsysBySsid)
        assertNull(infoBySsid.wifiInfoMac) // placeholder masked out
        assertEquals(0, infoBySsid.randomizationSetting)
        assertNull(infoBySsid.randomizedMacHint)

        // classifyMacAddressMode precedence rules
        assertEquals(
            MacAddressMode.NOT_APPLICABLE,
            NetworkInspector.classifyMacAddressMode("eth0", "DA:A1:19:11:22:33"),
        )
        assertEquals(
            MacAddressMode.UNKNOWN,
            NetworkInspector.classifyMacAddressMode("custom0", "AC:BC:32:11:22:33"),
        )
        assertEquals(
            MacAddressMode.DEVICE,
            NetworkInspector.classifyMacAddressMode(
                interfaceName = "wlan0",
                currentMac = "AC:BC:32:11:22:33",
                permanentMac = "ac:bc:32:11:22:33",
                randomizationSetting = 1, // permanent MAC match takes precedence
            ),
        )
        assertEquals(
            MacAddressMode.RANDOMIZED,
            NetworkInspector.classifyMacAddressMode(
                interfaceName = "wlan0",
                currentMac = "7A:B1:22:33:44:55",
                permanentMac = "AC:BC:32:11:22:33",
                randomizationSetting = 0, // permanent MAC mismatch takes precedence
            ),
        )
        assertEquals(
            MacAddressMode.DEVICE,
            NetworkInspector.classifyMacAddressMode(
                interfaceName = "wlan0",
                currentMac = "DA:A1:19:11:22:33",
                randomizationSetting = 0, // dumpsys explicit device MAC overrides LAA bit
            ),
        )
        assertEquals(
            MacAddressMode.RANDOMIZED,
            NetworkInspector.classifyMacAddressMode(
                interfaceName = "wlan0",
                currentMac = "AC:BC:32:11:22:33",
                randomizationSetting = 3,
            ),
        )
        assertEquals(
            MacAddressMode.RANDOMIZED,
            NetworkInspector.classifyMacAddressMode(
                interfaceName = "wlan0",
                currentMac = "AC:BC:32:11:22:33",
                randomizedMacHint = "ac:bc:32:11:22:33",
            ),
        )
        // LAA fallback when no permanent MAC or dumpsys setting is present
        assertEquals(
            MacAddressMode.RANDOMIZED,
            NetworkInspector.classifyMacAddressMode("wlan0", "DA:A1:19:11:22:33"),
        )
        assertEquals(
            MacAddressMode.DEVICE,
            NetworkInspector.classifyMacAddressMode("wlan0", "AC:BC:32:11:22:33"),
        )
        // Masked/placeholder MAC without dumpsys info -> UNKNOWN
        assertEquals(
            MacAddressMode.UNKNOWN,
            NetworkInspector.classifyMacAddressMode("wlan0", "02:00:00:00:00:00"),
        )
    }

    @Test
    fun android11Kernel414ScriptFallbacksAndSyntax() = runBlocking {
        val profile = GatewayProfile(
            name = "旁路由 4.14",
            interfaceName = "wlan0",
            keepCurrentIpv4 = false,
            ipv4Address = "192.168.1.150",
            ipv4Prefix = 24,
            ipv4Gateway = "192.168.1.10",
            ipv4Dns = "192.168.1.10",
            ipv6Enabled = true,
            ipv6Gateway = "fe80::2b:d1ff:fecb:c08f",
            ipv6Dns = "fe80::2b:d1ff:fecb:c08f",
        )
        val script = GatewayCommandBuilder.buildApplyScript(profile).getOrThrow()

        // Must check NO-CARRIER/LOWER_UP, resolve numeric table IDs via rt_tables & ifindex+1000,
        // inspect ip -6 rules, never mutate IPv4 addresses even for legacy profiles,
        // and fallback to `ip -6 route add` / `del` on File exists.
        assertTrue(script.contains("find_rt_tables_files()"))
        assertTrue(script.contains("resolve_table_id()"))
        assertTrue(script.contains("IDX + 1000"))
        assertTrue(script.contains("table_ids="))
        assertTrue(script.contains("ip -6 rule show"))
        assertTrue(script.contains("NO-CARRIER"))
        assertTrue(script.contains("LOWER_UP"))
        assertFalse(script.contains("ip -4 addr replace"))
        assertFalse(script.contains("ip -4 addr add"))
        assertFalse(script.contains("ip -4 addr del"))
        assertFalse(script.contains("ip -4 addr flush"))
        assertTrue(script.contains("try_v4_gw_in_table()"))
        assertTrue(script.contains("try_v6_gw_in_table()"))
        assertTrue(script.contains("ip -6 route add default via 'fe80::2b:d1ff:fecb:c08f' dev \$IFACE metric 100 pref high table \"\$_T\""))
        assertTrue(script.contains("ip -6 route add default via 'fe80::2b:d1ff:fecb:c08f' dev \$IFACE metric 100 table \"\$_T\""))
        assertTrue(script.contains("4.14 内核未启用或限制了独立 IPv6 策略表"))

        // Legacy static IPv4 profile fields must also be ignored by active snapshot matching.
        val snap = InterfaceSnapshot(
            interfaceName = "wlan0",
            isUp = true,
            ipv4Address = "192.168.1.64",
            ipv4Gateway = "192.168.1.10",
            ipv4DnsServers = listOf("192.168.1.10"),
            ipv6Gateway = "fe80::2b:d1ff:fecb:c08f",
            ipv6DnsServers = listOf("fe80::2b:d1ff:fecb:c08f"),
        )
        assertTrue(WifiAutomationCoordinator.isProfileActiveOnSnapshot(profile, snap))

        // Validate POSIX shell syntax for single, auto, and multi-interface scripts.
        val shell = RootShell()
        val autoScript = GatewayCommandBuilder.buildApplyScript(
            profile.copy(interfaceName = GatewayCommandBuilder.AUTO_INTERFACE),
        ).getOrThrow()
        val multiScript = GatewayCommandBuilder.buildApplyScript(
            profile.copy(interfaceName = "wlan0, eth0"),
        ).getOrThrow()
        listOf(script, autoScript, multiScript).forEach { s ->
            val syntaxCheck = shell.executeUnprivileged(listOf("sh", "-n", "-c", s), timeoutSeconds = 5)
            assertEquals("Shell syntax error: ${syntaxCheck.stderr}", 0, syntaxCheck.exitCode)
        }
    }

    @Test
    fun kernelCapabilitiesProbeAndAutoSkip() = runBlocking {
        val shell = RootShell()
        val probeScript = KernelCapabilityChecker.buildProbeScript()
        val probeSyntax = shell.executeUnprivileged(listOf("sh", "-n", "-c", probeScript), timeoutSeconds = 5)
        assertEquals("Probe script syntax error: ${probeSyntax.stderr}", 0, probeSyntax.exitCode)

        val sampleOutput = """
            KERNEL_VERSION=4.14.186+
            CONFIG_SOURCE=/proc/config.gz
            CFG:CONFIG_IP_ADVANCED_ROUTER=y
            CFG:CONFIG_IP_MULTIPLE_TABLES=y
            CFG:CONFIG_IPV6=y
            CFG:CONFIG_IPV6_MULTIPLE_TABLES=y
            CFG:CONFIG_NF_NAT=m
            CFG:CONFIG_IP_NF_NAT=y
            CFG:CONFIG_IP6_NF_NAT=n
            HAS_IP=1
            DETAIL:has_ip=/system/bin/ip | ip utility, iproute2-ss180129
            IPV4_POLICY=1
            DETAIL:ipv4_policy=ip rule show ok (14 rules)
            IPV6_STACK=1
            DETAIL:ipv6_stack=/proc/net/if_inet6 present (4 addr)
            IPV6_POLICY=1
            DETAIL:ipv6_policy=ip -6 rule show ok (14 rules)
            IPV4_NAT=1
            DETAIL:ipv4_nat=iptables v1.8.4 (legacy) | nat OUTPUT ok
            IPV6_NAT=0
            DETAIL:ipv6_nat=ip6tables v1.8.4 (legacy): can't initialize ip6tables table `nat': Table does not exist
            NDC_SETNETDNS=0
            DETAIL:ndc_setnetdns=SDK=30 | /system/bin/ndc | 500 0 Command not recognized
            MALFORMED_LINE
        """.trimIndent()
        val caps = KernelCapabilityChecker.parseProbeOutput(sampleOutput, checkedAtMillis = 123456L)
        assertEquals("4.14.186+", caps.kernelVersion)
        assertEquals("/proc/config.gz", caps.configSource)
        assertTrue(caps.hasKernelConfigData)
        assertEquals(true, caps.hasIpBinary)
        assertEquals(true, caps.ipv4PolicyRouting)
        assertEquals(true, caps.ipv6Supported)
        assertEquals(true, caps.ipv6PolicyRouting)
        assertEquals(true, caps.ipv4NatSupported)
        assertEquals(false, caps.ipv6NatSupported)
        assertEquals(false, caps.ndcSetNetDnsSupported)
        assertEquals(5, caps.supportedCount)
        assertEquals(1, caps.unsupportedCount)
        assertEquals(1, caps.deprecatedCount)
        assertTrue(caps.isNdcDeprecated())
        assertEquals(
            KernelCapabilityDisplayState.DEPRECATED,
            caps.displayStateFor(KernelCapabilityKey.NDC_SETNETDNS),
        )
        assertEquals(
            KernelCapabilityDisplayState.UNSUPPORTED,
            caps.displayStateFor(KernelCapabilityKey.IPV6_NAT),
        )
        // Older Android (SDK < 29) treats missing ndc as UNSUPPORTED instead of DEPRECATED.
        val legacyCaps = caps.copy(
            probeDetails = caps.probeDetails + (
                KernelCapabilityKey.NDC_SETNETDNS.id to "SDK=28 | /system/bin/ndc | 500 0 Command not recognized"
            ),
        )
        assertFalse(legacyCaps.isNdcDeprecated())
        assertEquals(
            KernelCapabilityDisplayState.UNSUPPORTED,
            legacyCaps.displayStateFor(KernelCapabilityKey.NDC_SETNETDNS),
        )
        assertEquals(2, legacyCaps.unsupportedCount)
        assertEquals(0, legacyCaps.deprecatedCount)
        // Fallback to passed deviceSdkInt when probe details omit SDK=...
        val noDetailCaps = caps.copy(probeDetails = emptyMap())
        assertEquals(
            KernelCapabilityDisplayState.DEPRECATED,
            noDetailCaps.displayStateFor(KernelCapabilityKey.NDC_SETNETDNS, deviceSdkInt = 34),
        )
        assertEquals(
            KernelCapabilityDisplayState.UNSUPPORTED,
            noDetailCaps.displayStateFor(KernelCapabilityKey.NDC_SETNETDNS, deviceSdkInt = 28),
        )
        assertTrue(caps.shouldSkipIpv6Nat)
        assertTrue(caps.shouldSkipNdcSetNetDns)
        assertFalse(caps.shouldSkipIpv4Nat)
        assertFalse(caps.shouldSkipIpv6)

        val v6NatConfigs = caps.configEntriesFor(KernelCapabilityKey.IPV6_NAT).associateBy { it.name }
        assertEquals(KernelConfigValueState.BUILT_IN, v6NatConfigs["CONFIG_IPV6"]?.state)
        assertEquals("CONFIG_IPV6=y", v6NatConfigs["CONFIG_IPV6"]?.formatDisplayLine())
        assertEquals(KernelConfigValueState.MODULE, v6NatConfigs["CONFIG_NF_NAT"]?.state)
        assertEquals("CONFIG_NF_NAT=m", v6NatConfigs["CONFIG_NF_NAT"]?.formatDisplayLine())
        assertEquals(KernelConfigValueState.NOT_SET, v6NatConfigs["CONFIG_IP6_NF_NAT"]?.state)
        assertEquals("# CONFIG_IP6_NF_NAT is not set", v6NatConfigs["CONFIG_IP6_NF_NAT"]?.formatDisplayLine())
        assertEquals(KernelConfigValueState.UNKNOWN, v6NatConfigs["CONFIG_NF_NAT_IPV6"]?.state)
        assertEquals(
            "SDK=30 | /system/bin/ndc | 500 0 Command not recognized",
            caps.probeDetailFor(KernelCapabilityKey.NDC_SETNETDNS),
        )
        assertTrue(caps.probeDetailFor(KernelCapabilityKey.IPV6_NAT).contains("Table does not exist"))

        val profile = GatewayProfile(
            name = "旁路由 4.14",
            interfaceName = "wlan0",
            keepCurrentIpv4 = true,
            ipv4Gateway = "192.168.1.10",
            ipv4Dns = "192.168.1.10",
            ipv6Enabled = true,
            ipv6Gateway = "fe80::2b:d1ff:fecb:c08f",
            ipv6Dns = "fe80::2b:d1ff:fecb:c08f",
        )
        val skippedScript = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            kernelCapabilities = caps,
        ).getOrThrow()
        assertFalse(skippedScript.contains("ndc resolver setnetdns \"\$NETID\""))
        assertTrue(skippedScript.contains("已自动跳过并使用内核 NAT DNS 重定向"))
        assertTrue(skippedScript.contains("iptables -t nat -A GWSW_DNS"))
        assertFalse(skippedScript.contains("ip6tables -t nat -A GWSW_DNS"))
        assertTrue(skippedScript.contains("检测到内核不支持 ip6tables nat，已自动忽略 IPv6 DNS NAT 重定向"))
        assertFalse(skippedScript.contains("[WARN] 当前内核不支持 ip6tables nat 表"))
        val skippedSyntax = shell.executeUnprivileged(listOf("sh", "-n", "-c", skippedScript), timeoutSeconds = 5)
        assertEquals("Skipped script syntax error: ${skippedSyntax.stderr}", 0, skippedSyntax.exitCode)

        // When IPv6 stack and IPv4 policy routing are unsupported, both sections are skipped cleanly.
        val minimalCaps = KernelCapabilities(
            kernelVersion = "4.9.0",
            hasIpBinary = true,
            ipv4PolicyRouting = false,
            ipv6Supported = false,
            ipv6PolicyRouting = false,
            ipv4NatSupported = false,
            ipv6NatSupported = false,
            ndcSetNetDnsSupported = false,
            checkedAtMillis = 999L,
        )
        val minimalScript = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            kernelCapabilities = minimalCaps,
        ).getOrThrow()
        assertTrue(minimalScript.contains("已自动忽略策略路由表写入"))
        assertTrue(minimalScript.contains("已自动忽略 IPv6 默认网关配置"))
        assertTrue(minimalScript.contains("已自动忽略 IPv4 DNS NAT 重定向"))
        assertTrue(minimalScript.contains("已自动忽略 IPv6 DNS NAT 重定向"))
        assertFalse(minimalScript.contains("ip -6 route replace default"))
        assertFalse(minimalScript.contains("iptables -t nat -A GWSW_DNS"))
        val minimalSyntax = shell.executeUnprivileged(listOf("sh", "-n", "-c", minimalScript), timeoutSeconds = 5)
        assertEquals("Minimal script syntax error: ${minimalSyntax.stderr}", 0, minimalSyntax.exitCode)

        // WifiAutomationCoordinator must ignore skipped ipv6Dns so auto-apply does not loop endlessly.
        val snapWithoutV6DnsApplied = InterfaceSnapshot(
            interfaceName = "wlan0",
            isUp = true,
            ipv4Address = "192.168.1.64",
            ipv4Gateway = "192.168.1.10",
            ipv4DnsServers = listOf("192.168.1.10"),
            ipv6Gateway = "fe80::2b:d1ff:fecb:c08f",
            ipv6DnsServers = listOf("fe80::1"),
            activeDnsOverrideNote = "IPv4 DNS NAT 重定向",
        )
        assertFalse(WifiAutomationCoordinator.isProfileActiveOnSnapshot(profile, snapWithoutV6DnsApplied, null))
        assertTrue(WifiAutomationCoordinator.isProfileActiveOnSnapshot(profile, snapWithoutV6DnsApplied, caps))

        // Still returns false if IPv4 gateway doesn't match.
        assertFalse(
            WifiAutomationCoordinator.isProfileActiveOnSnapshot(
                profile,
                snapWithoutV6DnsApplied.copy(ipv4Gateway = "192.168.1.1"),
                caps,
            ),
        )
    }

    @Test
    fun vpnControllerDetectDisconnectRestoreAndSyntax() = runBlocking {
        val sampleOutput = """
            ALWAYS_ON_APP=com.github.metacubex.clash.meta
            ALWAYS_ON_LOCKDOWN=1
            VPN_IFACE=tun0
            VPN_CONN=ni{[type: VPN[], state: CONNECTED/CONNECTED]} lp{{InterfaceName: tun0}}
            VPN_MGR=mPackage = com.github.metacubex.clash.meta
            VPN_SVC=* ServiceRecord{abcd u0 com.github.metacubex.clash.meta/.service.ClashVpnService}
            VPN_UID_PKG=10256:com.github.metacubex.clash.meta
        """.trimIndent()
        val active = VpnController.parseInspectOutput(
            output = sampleOutput,
            connectivityFallbackActive = true,
            connectivityFallbackIface = "tun0",
            selfPackageName = "com.aistudio.gatewayswitch.rkpwzm",
        )
        assertTrue(active.isActive)
        assertEquals("tun0", active.interfaceName)
        assertEquals("com.github.metacubex.clash.meta", active.packageName)
        assertEquals("com.github.metacubex.clash.meta/.service.ClashVpnService", active.serviceComponent)
        assertTrue(active.isAlwaysOn)
        assertTrue(active.isLockdown)
        assertFalse(active.isLegacy)

        // When no tunnel is active, a lingering background service must not trigger false active state.
        val idle = VpnController.parseInspectOutput(
            output = """
                ALWAYS_ON_APP=com.github.metacubex.clash.meta
                VPN_SVC=* ServiceRecord{abcd u0 com.github.metacubex.clash.meta/.service.ClashVpnService}
            """.trimIndent(),
            connectivityFallbackActive = false,
            selfPackageName = "com.aistudio.gatewayswitch.rkpwzm",
        )
        assertFalse(idle.isActive)

        // Legacy VPN detection without package name.
        val legacy = VpnController.parseInspectOutput(
            output = """
                VPN_IFACE=ppp0
                VPN_CONN=ni{[type: VPN[], state: CONNECTED/CONNECTED]} [Legacy VPN]
            """.trimIndent(),
        )
        assertTrue(legacy.isActive)
        assertTrue(legacy.isLegacy)
        assertEquals("ppp0", legacy.interfaceName)
        assertEquals("", legacy.packageName)

        // Shell injection & self-package protection guards.
        assertTrue(
            VpnController.buildDisconnectScript(
                active.copy(packageName = "com.bad;reboot"),
            ).isFailure,
        )
        assertTrue(
            VpnController.buildDisconnectScript(
                active.copy(packageName = "com.aistudio.gatewayswitch.rkpwzm"),
                selfPackageName = "com.aistudio.gatewayswitch.rkpwzm",
            ).isFailure,
        )
        assertTrue(
            VpnController.buildRestoreScript(
                SavedVpnState(packageName = "com.aistudio.gatewayswitch.rkpwzm"),
                selfPackageName = "com.aistudio.gatewayswitch.rkpwzm",
            ).isFailure,
        )

        val saved = SavedVpnState.fromActive(active, ssid = "HomeWiFi", nowMillis = 1000L)
        val inspectScript = VpnController.buildInspectScript()
        val disconnectScript = VpnController.buildDisconnectScript(active, "com.aistudio.gatewayswitch.rkpwzm").getOrThrow()
        val restoreScript = VpnController.buildRestoreScript(saved, "com.aistudio.gatewayswitch.rkpwzm").getOrThrow()
        assertTrue(disconnectScript.contains("settings delete secure always_on_vpn_app"))
        assertTrue(disconnectScript.contains("settings delete secure always_on_vpn_lockdown"))
        assertTrue(disconnectScript.contains("am force-stop 'com.github.metacubex.clash.meta'"))
        assertTrue(restoreScript.contains("settings put secure always_on_vpn_app 'com.github.metacubex.clash.meta'"))
        assertTrue(restoreScript.contains("settings put secure always_on_vpn_lockdown 1"))
        assertTrue(restoreScript.contains("am start-foreground-service -a android.net.VpnService -n 'com.github.metacubex.clash.meta/.service.ClashVpnService'"))

        val shell = RootShell()
        listOf(inspectScript, disconnectScript, restoreScript).forEach { script ->
            val syntaxCheck = shell.executeUnprivileged(listOf("sh", "-n", "-c", script), timeoutSeconds = 5)
            assertEquals("VPN script syntax error: ${syntaxCheck.stderr}", 0, syntaxCheck.exitCode)
        }

        // Transition decision checks.
        assertTrue(
            WifiAutomationCoordinator.shouldRestoreVpnOnTransition(
                savedVpn = saved,
                prevSsid = "HomeWiFi",
                currentSsid = null,
                nowMs = 20_000L,
                lastRestoredAtMs = 0L,
            ),
        )
        assertTrue(
            WifiAutomationCoordinator.shouldRestoreVpnOnTransition(
                savedVpn = saved,
                prevSsid = "HomeWiFi",
                currentSsid = "OfficeWiFi",
                nowMs = 20_000L,
                lastRestoredAtMs = 0L,
            ),
        )
        assertFalse(
            WifiAutomationCoordinator.shouldRestoreVpnOnTransition(
                savedVpn = saved,
                prevSsid = "HomeWiFi",
                currentSsid = "HomeWiFi",
                nowMs = 20_000L,
                lastRestoredAtMs = 0L,
            ),
        )
        assertFalse(
            WifiAutomationCoordinator.shouldRestoreVpnOnTransition(
                savedVpn = null,
                prevSsid = "HomeWiFi",
                currentSsid = null,
                nowMs = 20_000L,
                lastRestoredAtMs = 0L,
            ),
        )
    }

    @Test
    fun vpnControllerHandlesCustomRenamedIfaceAndAndroid12PlusFormats() = runBlocking {
        val selfPkg = "com.aistudio.gatewayswitch.rkpwzm"
        val singBoxPkg = "io.nekohasekai.sfa"
        val singBoxComp = "$singBoxPkg/.bg.VPNService"

        // Simulate Android 12-16 single-line/long NetworkAgentInfo output for sing-box with custom iface "celica0".
        val android14Output = """
            VPN_IFACE=celica0
            VPN_CONN=NetworkAgentInfo{network{104} handle{449918078989} ni{VPN CONNECTED extra: VPN:0} lp{{InterfaceName: celica0 LinkAddresses: [ 172.19.0.1/30 ]}} nc{[ Transports: VPN Capabilities: INTERNET&NOT_RESTRICTED&TRUSTED&VALIDATED OwnerUid: 10256 AdminUids: [10256] ]}}
            VPN_SVC=* ServiceRecord{a1b2c3 u0 $singBoxComp}
            VPN_UID_PKG=10256:$singBoxPkg
        """.trimIndent()
        val active = VpnController.parseInspectOutput(
            output = android14Output,
            connectivityFallbackActive = true,
            connectivityFallbackIface = "celica0",
            selfPackageName = selfPkg,
        )
        assertTrue(active.isActive)
        assertEquals("celica0", active.interfaceName)
        assertEquals(singBoxPkg, active.packageName)
        assertEquals(singBoxComp, active.serviceComponent)
        assertFalse(active.isLegacy)

        // Ensure dumpsys vpn_management interface extraction works for custom names too.
        val mgrOnly = VpnController.parseInspectOutput(
            output = """
                VPN_MGR=packageName=$singBoxPkg
                VPN_MGR=mInterface=celica0
            """.trimIndent(),
            selfPackageName = selfPkg,
        )
        assertTrue(mgrOnly.isActive)
        assertEquals("celica0", mgrOnly.interfaceName)
        assertEquals(singBoxPkg, mgrOnly.packageName)

        // Inspect script must probe tun_flags, OwnerUid, and dumpsys vpn_management, and avoid naive NOT_VPN match.
        val inspectScript = VpnController.buildInspectScript()
        assertTrue(inspectScript.contains("tun_flags"))
        assertTrue(inspectScript.contains("[Oo]wner[Uu]id"))
        assertTrue(inspectScript.contains("dumpsys vpn_management"))
        assertFalse(inspectScript.contains("transports:[^]]*vpn"))

        // Disconnect script with resolved package/component logs details, stops service before force-stop, and skips raw ip link down.
        val disconnectScript = VpnController.buildDisconnectScript(active, selfPkg).getOrThrow()
        assertTrue(disconnectScript.contains("[INFO] VPN 检测详情: iface=celica0 pkg=$singBoxPkg comp=$singBoxComp"))
        val stopSvcIdx = disconnectScript.indexOf("am stopservice -n '$singBoxComp'")
        val forceStopIdx = disconnectScript.indexOf("am force-stop '$singBoxPkg'")
        assertTrue("Expected am stopservice before am force-stop", stopSvcIdx in 0 until forceStopIdx)
        assertFalse(disconnectScript.contains("ip link set dev 'celica0' down"))

        // Fallback disconnect when package is unknown logs explicit warning and brings down celica0.
        val ifaceOnlyDisconnect = VpnController.buildDisconnectScript(
            ActiveVpnInfo(isActive = true, interfaceName = "celica0"),
            selfPkg,
        ).getOrThrow()
        assertTrue(ifaceOnlyDisconnect.contains("ip link set dev 'celica0' down"))
        assertTrue(ifaceOnlyDisconnect.contains("[WARN] 未解析到 VPN 应用包名"))

        // Guard against invalid or self-package serviceComponent.
        assertTrue(
            VpnController.buildDisconnectScript(
                active.copy(serviceComponent = "$singBoxPkg/.VPN;reboot"),
                selfPkg,
            ).isFailure,
        )
        assertTrue(
            VpnController.buildDisconnectScript(
                active.copy(serviceComponent = "$selfPkg/.FakeVpnService"),
                selfPkg,
            ).isFailure,
        )

        // Restore script checks saved custom iface, tun_flags, and scopes connectivity check to NetworkAgentInfo blocks.
        val saved = SavedVpnState.fromActive(active, ssid = "HomeWiFi", nowMillis = 1000L)
        val restoreScript = VpnController.buildRestoreScript(saved, selfPkg).getOrThrow()
        assertTrue(restoreScript.contains("ip link show dev 'celica0'"))
        assertTrue(restoreScript.contains("tun_flags"))
        assertFalse(restoreScript.contains("Transports:[^]]*VPN"))
        assertTrue(restoreScript.contains("_VPN_UP_REASON"))
        assertTrue(restoreScript.contains("NetworkAgentInfo"))
        assertFalse(restoreScript.contains("dumpsys connectivity 2>/dev/null | grep -qE"))

        // Verify shell syntax and that the NOT_VPN regex does not false-positive on Wi-Fi networks.
        val shell = RootShell()
        listOf(inspectScript, disconnectScript, restoreScript).forEach { script ->
            val syntaxCheck = shell.executeUnprivileged(listOf("sh", "-n", "-c", script), timeoutSeconds = 5)
            assertEquals("VPN script syntax error: ${syntaxCheck.stderr}", 0, syntaxCheck.exitCode)
        }

        val wifiLine = "NetworkAgentInfo{network{100} ni{WIFI CONNECTED} nc{[ Transports: WIFI Capabilities: INTERNET&NOT_VPN&VALIDATED ]}}"
        val vpnLine = "NetworkAgentInfo{network{104} ni{VPN CONNECTED} lp{{InterfaceName: celica0}} nc{[ Transports: VPN Capabilities: INTERNET&VALIDATED OwnerUid: 10256 AdminUids: [10256] ]}}"
        val regexTest = shell.executeUnprivileged(
            listOf(
                "sh",
                "-c",
                """
                printf '%s\n' '$wifiLine' | grep -qE 'type: VPN.*CONNECTED|ni\{VPN CONNECTED|[Tt]ransports:[[:space:]]*([A-Za-z0-9_]+\|)*VPN([^A-Za-z0-9_]|$)|TRANSPORT_VPN' && exit 10
                printf '%s\n' '$vpnLine' | grep -qE 'type: VPN.*CONNECTED|ni\{VPN CONNECTED|[Tt]ransports:[[:space:]]*([A-Za-z0-9_]+\|)*VPN([^A-Za-z0-9_]|$)|TRANSPORT_VPN' || exit 20
                UID_OUT="${'$'}(printf '%s\n' '$vpnLine' | grep -oE '([Oo]wner[Uu]id|mOwnerUid|[Aa]dmin(istrator)?[Uu]ids)[=: \[]+[0-9]+' | grep -oE '[0-9]+' | sort -u)"
                [ "${'$'}UID_OUT" = "10256" ] || exit 30
                exit 0
                """.trimIndent(),
            ),
            timeoutSeconds = 5,
        )
        assertEquals("Regex/UID extraction test failed (exit=${regexTest.exitCode}, err=${regexTest.stderr})", 0, regexTest.exitCode)
    }

    @Test
    fun vpnControllerResolvesRootModeTunOwnerAndGuardsSystemPids() = runBlocking {
        val selfPkg = "com.aistudio.gatewayswitch.rkpwzm"
        val singBoxPkg = "io.nekohasekai.sfa"
        val proxyComp = "$singBoxPkg/.bg.ProxyService"

        // Cmdline extraction cases.
        assertEquals(
            singBoxPkg,
            VpnController.extractPackageFromCmdline("/data/user/0/$singBoxPkg/files/sing-box run -c cfg.json", selfPkg),
        )
        assertEquals(
            singBoxPkg,
            VpnController.extractPackageFromCmdline("/data/app/~~abc123==/$singBoxPkg-xyz==/lib/arm64/libbox.so", selfPkg),
        )
        assertEquals(
            singBoxPkg,
            VpnController.extractPackageFromCmdline("$singBoxPkg:bg", selfPkg),
        )
        assertEquals(
            "",
            VpnController.extractPackageFromCmdline("/data/user/0/$selfPkg/files/helper", selfPkg),
        )

        // Root-mode sing-box spawned via su (no VPN NetworkAgentInfo in dumpsys connectivity).
        val rootModeOutput = """
            VPN_IFACE=celica0
            TUN_OWNER_PID=celica0:12345
            TUN_OWNER_UID=celica0:12345:0
            TUN_OWNER_CMD=celica0:12345:/data/adb/box/bin/sing-box run -c /data/user/0/$singBoxPkg/files/config.json
            APP_SVC=* ServiceRecord{deadbeef u0 $proxyComp}
            VPN_DEBUG=conn=0,tun_fd=1
        """.trimIndent()
        val rootActive = VpnController.parseInspectOutput(rootModeOutput, selfPackageName = selfPkg)
        assertTrue(rootActive.isActive)
        assertEquals("celica0", rootActive.interfaceName)
        assertEquals(singBoxPkg, rootActive.packageName)
        assertEquals(proxyComp, rootActive.serviceComponent)
        assertEquals(12345, rootActive.ownerPid)
        assertEquals(0, rootActive.ownerUid)

        // PKG_SVC prefers bg/core services over TileService / WorkManager / JobService helpers.
        val pkgSvcActive = VpnController.parseInspectOutput(
            output = """
                VPN_IFACE=celica0
                TUN_OWNER_PID=celica0:3932
                TUN_OWNER_UID=celica0:3932:10607
                TUN_OWNER_PKG=celica0:3932:10607:$singBoxPkg
                PKG_SVC=* ServiceRecord{111 u0 $singBoxPkg/androidx.work.impl.background.systemjob.SystemJobService}
                PKG_SVC=* ServiceRecord{222 u0 $singBoxPkg/.bg.TileService}
                PKG_SVC=* ServiceRecord{333 u0 $singBoxPkg/.bg.VPNService}
            """.trimIndent(),
            selfPackageName = selfPkg,
        )
        assertEquals("$singBoxPkg/.bg.VPNService", pkgSvcActive.serviceComponent)

        val rootDisconnect = VpnController.buildDisconnectScript(rootActive, selfPkg).getOrThrow()
        assertTrue(rootDisconnect.contains("pid=12345"))
        assertTrue(rootDisconnect.contains("am stopservice -n '$proxyComp'"))
        assertTrue(rootDisconnect.contains("am force-stop '$singBoxPkg'"))
        assertTrue(rootDisconnect.contains("stop_owner_pid '12345'"))

        // Restore script for ProxyService omits -a android.net.VpnService.
        val rootRestore = VpnController.buildRestoreScript(
            SavedVpnState.fromActive(rootActive, ssid = "HomeWiFi", nowMillis = 1000L),
            selfPkg,
        ).getOrThrow()
        assertTrue(rootRestore.contains("am start-foreground-service -n '$proxyComp'"))
        assertFalse(rootRestore.contains("-a android.net.VpnService -n '$proxyComp'"))

        // Parent UID resolution keeps child TUN holder PID while resolving app package.
        val parentResolved = VpnController.parseInspectOutput(
            output = """
                VPN_IFACE=celica0
                TUN_OWNER_PID=celica0:22222
                TUN_OWNER_UID=celica0:22222:0
                TUN_OWNER_CMD=celica0:22222:/data/adb/modules/box/sing-box run
                TUN_OWNER_PKG=celica0:9999:10256:$singBoxPkg
            """.trimIndent(),
            selfPackageName = selfPkg,
        )
        assertEquals(singBoxPkg, parentResolved.packageName)
        assertEquals(22222, parentResolved.ownerPid)

        // Standalone root daemon without Android package terminates by PID safely.
        val daemonOnly = VpnController.parseInspectOutput(
            output = """
                VPN_IFACE=celica0
                TUN_OWNER_PID=celica0:33333
                TUN_OWNER_UID=celica0:33333:0
                TUN_OWNER_CMD=celica0:33333:/data/adb/box/bin/sing-box run -C /data/adb/box/sing-box
            """.trimIndent(),
            selfPackageName = selfPkg,
        )
        assertEquals("", daemonOnly.packageName)
        assertEquals(33333, daemonOnly.ownerPid)
        val daemonDisconnect = VpnController.buildDisconnectScript(daemonOnly, selfPkg).getOrThrow()
        assertTrue(daemonDisconnect.contains("stop_owner_pid '33333'"))
        assertFalse(daemonDisconnect.contains("未解析到 VPN 应用包名"))

        // Protected system processes must never be targeted for kill.
        val protectedProc = VpnController.parseInspectOutput(
            output = """
                VPN_IFACE=celica0
                TUN_OWNER_PID=celica0:555
                TUN_OWNER_CMD=celica0:555:system_server
            """.trimIndent(),
            selfPackageName = selfPkg,
        )
        assertEquals(0, protectedProc.ownerPid)
        assertTrue(
            VpnController.buildDisconnectScript(
                ActiveVpnInfo(isActive = true, interfaceName = "celica0", ownerPid = 1),
                selfPkg,
            ).isFailure,
        )

        // Empty-owner diagnostic clue is emitted when neither package nor PID is found.
        val unresolved = VpnController.parseInspectOutput(
            output = """
                VPN_IFACE=celica0
                VPN_DEBUG=conn=0,tun_fd=0
            """.trimIndent(),
            selfPackageName = selfPkg,
        )
        val unresolvedDisconnect = VpnController.buildDisconnectScript(unresolved, selfPkg).getOrThrow()
        assertTrue(unresolvedDisconnect.contains("[INFO] 诊断线索: conn=0,tun_fd=0,mgr=0,vsvc=0,asvc=0"))

        val shell = RootShell()
        val inspectScript = VpnController.buildInspectScript()
        assertTrue(inspectScript.contains("/fdinfo/"))
        assertTrue(inspectScript.contains("dumpsys activity services \"\$CP\""))
        listOf(inspectScript, rootDisconnect, daemonDisconnect, unresolvedDisconnect, rootRestore).forEach { script ->
            val syntaxCheck = shell.executeUnprivileged(listOf("sh", "-n", "-c", script), timeoutSeconds = 5)
            assertEquals("VPN script syntax error: ${syntaxCheck.stderr}", 0, syntaxCheck.exitCode)
        }

        // Regression test: NetworkRequest/NetworkOffer mentioning Transports: VPN must NOT fool vpn_is_up().
        val awkCheck = shell.executeUnprivileged(
            listOf(
                "sh",
                "-c",
                """
                FAKE_DUMP='NetworkRequest [ LISTEN id=12, [ Transports: VPN Capabilities: INTERNET ] ]
                NetworkAgentInfo{network{100} ni{WIFI CONNECTED} nc{[ Transports: WIFI Capabilities: INTERNET&NOT_VPN ]}}

                NetworkAgentInfo{network{99} ni{VPN DISCONNECTED} nc{[ Transports: VPN Capabilities: INTERNET ]}}'
                HIT="${'$'}(printf '%s\n' "${'$'}FAKE_DUMP" | awk '
                  function flush_b() {
                    if (b != "") {
                      l = tolower(b)
                      if (l !~ /state: disconnected|ni\{vpn disconnected/ && (l ~ /type: vpn.*connected/ || l ~ /ni\{vpn connected/ || l ~ /transports:[[:space:]]*([a-z0-9_]+\|)*vpn([^a-z0-9_]|$)/ || l ~ /transport_vpn/)) {
                        print "1"; exit
                      }
                    }
                    b = ""
                  }
                  /^[[:space:]]*NetworkAgentInfo\{/ { flush_b(); b = ${'$'}0; next }
                  b != "" { if (${'$'}0 ~ /^[[:space:]]*${'$'}/) flush_b(); else if (length(b) < 6144) b = b " " ${'$'}0 }
                  END { flush_b() }
                ')"
                [ -z "${'$'}HIT" ] || exit 11
                REAL_DUMP='NetworkAgentInfo{network{104} ni{VPN CONNECTED} nc{[ Transports: VPN Capabilities: INTERNET ]}}'
                HIT2="${'$'}(printf '%s\n' "${'$'}REAL_DUMP" | awk '
                  function flush_b() {
                    if (b != "") {
                      l = tolower(b)
                      if (l !~ /state: disconnected|ni\{vpn disconnected/ && (l ~ /type: vpn.*connected/ || l ~ /ni\{vpn connected/ || l ~ /transports:[[:space:]]*([a-z0-9_]+\|)*vpn([^a-z0-9_]|$)/ || l ~ /transport_vpn/)) {
                        print "1"; exit
                      }
                    }
                    b = ""
                  }
                  /^[[:space:]]*NetworkAgentInfo\{/ { flush_b(); b = ${'$'}0; next }
                  b != "" { if (${'$'}0 ~ /^[[:space:]]*${'$'}/) flush_b(); else if (length(b) < 6144) b = b " " ${'$'}0 }
                  END { flush_b() }
                ')"
                [ "${'$'}HIT2" = "1" ] || exit 22
                exit 0
                """.trimIndent(),
            ),
            timeoutSeconds = 5,
        )
        assertEquals("NetworkAgentInfo awk regression test failed (exit=${awkCheck.exitCode}, err=${awkCheck.stderr})", 0, awkCheck.exitCode)
    }
}



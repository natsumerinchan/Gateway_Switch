package com.example

import com.example.core.GatewayCommandBuilder
import com.example.core.GatewayProfile
import com.example.core.IpValidator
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
        assertTrue(script.contains("ip -4 addr replace '192.168.1.150/24' brd + dev \$IFACE"))
        assertTrue(script.contains("ip -4 route replace '192.168.1.0/24' dev \$IFACE scope link"))
        assertTrue(script.contains("ip -4 route replace '192.168.1.2/32' dev \$IFACE scope link"))
        assertTrue(script.contains("ip -4 route replace default via '192.168.1.2' dev \$IFACE"))
        assertTrue(script.contains("onlink table \"\$TBL\""))
        assertTrue(script.contains("ALL_TABLES="))
        assertTrue(script.contains("ip -4 route del default via \"\$OLD_GW\""))
        assertTrue(script.contains("ip -6 route replace default via 'fe80::1' dev \$IFACE"))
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
        assertEquals("10.0.1.0/24", IpValidator.ipv4NetworkCidr("10.0.1.50", 24))
        assertTrue(script.contains("ip -4 route replace '10.0.1.0/24' dev \$IFACE scope link"))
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
        assertTrue(script.contains("rm -f '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))
        assertTrue(script.contains("/data/misc/apexdata/com.android.ethernet/ipconfig.txt"))
        assertTrue(script.contains("rm -f \"\$CFG\""))
    }

    @Test
    fun serviceDBootScriptRunsInBackgroundAndInstallsSafely() {
        val profile = GatewayProfile(
            name = "旁路由 \"测试\" \$(id)",
            interfaceName = "eth0",
            keepCurrentIpv4 = false,
            ipv4Address = "192.168.1.2",
            ipv4Prefix = 24,
            ipv4Gateway = "192.168.1.10",
            ipv4Dns = "192.168.1.10",
        )
        val bootScript = GatewayCommandBuilder.buildServiceDBootScript(
            profile = profile,
            delaySeconds = 15,
        ).getOrThrow()

        assertTrue(bootScript.startsWith("#!/system/bin/sh"))
        assertTrue(bootScript.contains("ip() { /system/bin/ip \"\$@\"; }"))
        assertTrue(bootScript.contains("/data/misc/net/rt_tables"))
        assertTrue(bootScript.contains("BOOT_DELAY=15"))
        assertTrue(bootScript.contains("sys.boot_completed"))
        assertTrue(bootScript.contains("LOG_FILE='${GatewayCommandBuilder.SERVICE_D_LOG_PATH}'"))
        assertTrue(bootScript.contains(") >\"\$LOG_FILE\" 2>&1 &"))
        assertTrue(bootScript.contains("NETID=\"\""))
        assertTrue(bootScript.contains("printf '=== [%s] 开机自动应用开始: %s ===\\n'"))
        assertTrue(bootScript.contains("'旁路由 \"测试\" \$(id)'"))

        val installScript = GatewayCommandBuilder.buildInstallServiceDScript(bootScript).getOrThrow()
        assertTrue(installScript.contains("mkdir -p '${GatewayCommandBuilder.SERVICE_D_DIR}'"))
        assertTrue(installScript.contains("chmod 755 '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))
        assertTrue(installScript.contains("cat <<'__GWSW_SERVICE_D_EOF__' > '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))

        assertTrue(GatewayCommandBuilder.buildInstallServiceDScript("__GWSW_SERVICE_D_EOF__").isFailure)

        val removeScript = GatewayCommandBuilder.buildRemoveServiceDScript()
        assertTrue(removeScript.contains("rm -f '${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}'"))
    }
}

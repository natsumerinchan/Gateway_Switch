package com.example.core

import androidx.annotation.StringRes
import com.example.R

enum class RootStatus {
    CHECKING,
    GRANTED,
    DENIED_OR_MISSING,
}

data class GatewayProfile(
    val id: Long = 0L,
    val name: String,
    val description: String = "",
    val interfaceName: String = "wlan0",
    val keepCurrentIpv4: Boolean = true,
    val ipv4Address: String = "",
    val ipv4Prefix: Int = 24,
    val ipv4Gateway: String = "",
    val ipv4Dns: String = "",
    val ipv6Enabled: Boolean = false,
    val ipv6Gateway: String = "",
    val ipv6Dns: String = "",
    val wifiSsidMatchEnabled: Boolean = false,
    val matchedWifiSsids: String = "",
    val autoRestoreDhcpOnDisconnect: Boolean = false,
    val autoDisconnectVpn: Boolean = false,
    val colorTag: Int = 0,
    val isLastApplied: Boolean = false,
    val lastAppliedAt: Long? = null,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

enum class Ipv6AddressScope(@StringRes val labelRes: Int) {
    GLOBAL(R.string.ipv6_scope_global),
    GLOBAL_TEMP(R.string.ipv6_scope_global_temp),
    ULA(R.string.ipv6_scope_ula),
    LINK_LOCAL(R.string.ipv6_scope_link_local),
    LOOPBACK(R.string.ipv6_scope_loopback),
    OTHER(R.string.ipv6_scope_other),
}

data class Ipv6AddressInfo(
    val address: String,
    val prefixLength: Int = 64,
    val scope: Ipv6AddressScope = Ipv6AddressScope.OTHER,
    val isTemporary: Boolean = false,
    val isDeprecated: Boolean = false,
    val isTentative: Boolean = false,
)

enum class MacAddressMode {
    NOT_APPLICABLE,
    UNKNOWN,
    DEVICE,
    RANDOMIZED,
}

data class InterfaceSnapshot(
    val interfaceName: String,
    val netId: Int? = null,
    val isUp: Boolean = false,
    val isDefaultActive: Boolean = false,
    // Effective runtime values (kernel ip addr/route, dnsresolver, or NAT redirect)
    val ipv4Address: String = "",
    val ipv4Prefix: Int = 24,
    val ipv4Gateway: String = "",
    val ipv4DnsServers: List<String> = emptyList(),
    val ipv6Addresses: List<String> = emptyList(),
    val ipv6AddressDetails: List<Ipv6AddressInfo> = emptyList(),
    val ipv6Gateway: String = "",
    val ipv6DnsServers: List<String> = emptyList(),
    // Android ConnectivityService / System Settings values (LinkProperties)
    val systemIpv4Address: String = "",
    val systemIpv4Prefix: Int = 24,
    val systemIpv4Gateway: String = "",
    val systemIpv4DnsServers: List<String> = emptyList(),
    val systemIpv6Gateway: String = "",
    val systemIpv6DnsServers: List<String> = emptyList(),
    val activeDnsOverrideNote: String = "",
    val macAddress: String = "",
    val macAddressMode: MacAddressMode = MacAddressMode.UNKNOWN,
    val refreshedAt: Long = System.currentTimeMillis(),
)

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long,
    val command: String,
) {
    val isSuccess: Boolean get() = exitCode == 0
}

data class PingResult(
    val target: String,
    val success: Boolean,
    val summary: String,
    val latencyMs: Long? = null,
)

enum class TracerouteIpMode(@StringRes val labelRes: Int) {
    AUTO(R.string.tools_traceroute_mode_auto),
    IPV4(R.string.tools_traceroute_mode_ipv4),
    IPV6(R.string.tools_traceroute_mode_ipv6),
}

data class DiagnosticResult(
    val target: String,
    val methodLabel: String,
    val success: Boolean,
    val output: String,
    val durationMs: Long? = null,
)

data class PublicIpState(
    val ipv4: String? = null,
    val ipv6: String? = null,
    val isFetching: Boolean = false,
    val fetchedAt: Long? = null,
)

enum class WebCheckIpMode(@StringRes val labelRes: Int) {
    BOTH(R.string.tools_web_check_mode_both),
    IPV4(R.string.tools_web_check_mode_ipv4),
    IPV6(R.string.tools_web_check_mode_ipv6),
}

enum class WebCheckFamily(val label: String) {
    IPV4("IPv4"),
    IPV6("IPv6"),
}

data class WebCheckFamilyResult(
    val family: WebCheckFamily,
    val success: Boolean,
    val statusCode: Int? = null,
    val statusMessage: String = "",
    val resolvedIp: String? = null,
    val serverHeader: String? = null,
    val locationHeader: String? = null,
    val durationMs: Long? = null,
    val errorMessage: String? = null,
    val rawHeaders: String = "",
)

data class WebCheckResult(
    val url: String,
    val mode: WebCheckIpMode,
    val results: List<WebCheckFamilyResult>,
    val dnsSummary: String = "",
    val checkedAt: Long = System.currentTimeMillis(),
) {
    val overallSuccess: Boolean
        get() = results.isNotEmpty() && results.all { it.success }

    val partialSuccess: Boolean
        get() = results.any { it.success } && results.any { !it.success }
}


package com.example.core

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
    val colorTag: Int = 0,
    val isLastApplied: Boolean = false,
    val lastAppliedAt: Long? = null,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

enum class Ipv6AddressScope(val label: String) {
    GLOBAL("公网地址"),
    GLOBAL_TEMP("临时公网"),
    ULA("局域网 ULA"),
    LINK_LOCAL("链路本地"),
    LOOPBACK("回环"),
    OTHER("其他"),
}

data class Ipv6AddressInfo(
    val address: String,
    val prefixLength: Int = 64,
    val scope: Ipv6AddressScope = Ipv6AddressScope.OTHER,
    val isTemporary: Boolean = false,
    val isDeprecated: Boolean = false,
    val isTentative: Boolean = false,
)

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

enum class TracerouteIpMode(val label: String) {
    AUTO("自动"),
    IPV4("IPv4"),
    IPV6("IPv6"),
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


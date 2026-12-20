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
    val colorTag: Int = 0,
    val isLastApplied: Boolean = false,
    val lastAppliedAt: Long? = null,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

data class InterfaceSnapshot(
    val interfaceName: String,
    val netId: Int? = null,
    val isUp: Boolean = false,
    val isDefaultActive: Boolean = false,
    val ipv4Address: String = "",
    val ipv4Prefix: Int = 24,
    val ipv4Gateway: String = "",
    val ipv4DnsServers: List<String> = emptyList(),
    val ipv6Addresses: List<String> = emptyList(),
    val ipv6Gateway: String = "",
    val ipv6DnsServers: List<String> = emptyList(),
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

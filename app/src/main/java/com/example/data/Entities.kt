package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.core.GatewayProfile

@Entity(tableName = "gateway_profiles")
data class GatewayProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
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
) {
    fun toDomain(): GatewayProfile = GatewayProfile(
        id = id,
        name = name,
        description = description,
        interfaceName = interfaceName,
        keepCurrentIpv4 = true,
        ipv4Address = "",
        ipv4Prefix = 24,
        ipv4Gateway = ipv4Gateway,
        ipv4Dns = ipv4Dns,
        ipv6Enabled = ipv6Enabled,
        ipv6Gateway = ipv6Gateway,
        ipv6Dns = ipv6Dns,
        wifiSsidMatchEnabled = wifiSsidMatchEnabled,
        matchedWifiSsids = matchedWifiSsids,
        autoRestoreDhcpOnDisconnect = autoRestoreDhcpOnDisconnect,
        autoDisconnectVpn = autoDisconnectVpn,
        colorTag = colorTag,
        isLastApplied = isLastApplied,
        lastAppliedAt = lastAppliedAt,
        sortOrder = sortOrder,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun fromDomain(profile: GatewayProfile): GatewayProfileEntity = GatewayProfileEntity(
            id = profile.id,
            name = profile.name.trim(),
            description = profile.description.trim(),
            interfaceName = profile.interfaceName.trim(),
            keepCurrentIpv4 = true,
            ipv4Address = "",
            ipv4Prefix = 24,
            ipv4Gateway = profile.ipv4Gateway.trim(),
            ipv4Dns = profile.ipv4Dns.trim(),
            ipv6Enabled = profile.ipv6Enabled,
            ipv6Gateway = profile.ipv6Gateway.trim(),
            ipv6Dns = profile.ipv6Dns.trim(),
            wifiSsidMatchEnabled = profile.wifiSsidMatchEnabled,
            matchedWifiSsids = profile.matchedWifiSsids.trim(),
            autoRestoreDhcpOnDisconnect = profile.autoRestoreDhcpOnDisconnect,
            autoDisconnectVpn = profile.autoDisconnectVpn,
            colorTag = profile.colorTag,
            isLastApplied = profile.isLastApplied,
            lastAppliedAt = profile.lastAppliedAt,
            sortOrder = profile.sortOrder,
            createdAt = profile.createdAt,
            updatedAt = System.currentTimeMillis(),
        )
    }
}

@Entity(tableName = "execution_logs")
data class ExecutionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val profileName: String,
    val interfaceName: String,
    val commandScript: String,
    val output: String,
    val errorOutput: String,
    val exitCode: Int,
    val success: Boolean,
    val durationMs: Long,
    val executedAt: Long = System.currentTimeMillis(),
)

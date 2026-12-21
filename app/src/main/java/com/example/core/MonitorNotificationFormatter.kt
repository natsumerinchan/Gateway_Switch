package com.example.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NotificationDisplayConfig(
    val showWifiSsid: Boolean = true,
    val showInterfaceAndIp: Boolean = true,
    val showIpv4Gateway: Boolean = true,
    val showIpv4Dns: Boolean = true,
    val showIpv6Info: Boolean = false,
    val showAutoConfigAndProfile: Boolean = true,
    val showUpdatedTime: Boolean = false,
)

data class FormattedMonitorNotification(
    val summaryText: String,
    val expandedText: String,
)

/**
 * Pure formatter generating both collapsed single-line summary text and expanded
 * `BigTextStyle` multi-line body for the foreground monitor notification.
 */
object MonitorNotificationFormatter {

    fun format(
        config: NotificationDisplayConfig,
        hasRoot: Boolean,
        autoConfigEnabled: Boolean,
        currentWifiSsid: String?,
        snapshot: InterfaceSnapshot?,
        activeProfileName: String?,
        updatedAtMillis: Long?,
    ): FormattedMonitorNotification {
        val summaryParts = mutableListOf<String>()
        val lines = mutableListOf<String>()

        if (!hasRoot) {
            lines += "未获取 Root 权限，暂无法自动切换"
            summaryParts += "未获 Root"
        }

        if (config.showAutoConfigAndProfile) {
            when {
                !autoConfigEnabled -> {
                    lines += "自动配置：已暂停"
                    summaryParts += "自动配置已暂停"
                }
                !activeProfileName.isNullOrBlank() -> {
                    lines += "当前方案：$activeProfileName"
                    summaryParts += activeProfileName
                }
                else -> {
                    lines += "自动配置：已开启（等待匹配）"
                    summaryParts += "等待匹配"
                }
            }
        }

        if (config.showWifiSsid) {
            val ssidLabel = currentWifiSsid?.takeIf { it.isNotBlank() }
            if (ssidLabel != null) {
                lines += "Wi-Fi：$ssidLabel"
                summaryParts += ssidLabel
            } else {
                lines += "Wi-Fi：未连接"
                summaryParts += "未连接 Wi-Fi"
            }
        }

        if (config.showInterfaceAndIp && snapshot != null) {
            if (snapshot.ipv4Address.isNotBlank()) {
                val value = "${snapshot.interfaceName} · ${snapshot.ipv4Address}/${snapshot.ipv4Prefix}"
                lines += "网卡：$value"
                if (summaryParts.size < 3) summaryParts += snapshot.ipv4Address
            } else {
                lines += "网卡：${snapshot.interfaceName}（无 IPv4）"
            }
        }

        if (config.showIpv4Gateway && snapshot != null) {
            val gw = snapshot.ipv4Gateway.ifBlank { "无" }
            lines += "IPv4 网关：$gw"
            if (summaryParts.size < 3 && snapshot.ipv4Gateway.isNotBlank()) {
                summaryParts += "网关 $gw"
            }
        }

        if (config.showIpv4Dns && snapshot != null) {
            val dns = snapshot.ipv4DnsServers.joinToString(", ").ifBlank { "无" }
            lines += "IPv4 DNS：$dns"
        }

        if (config.showIpv6Info && snapshot != null) {
            val v6Gw = snapshot.ipv6Gateway.ifBlank { "无" }
            val v6Dns = snapshot.ipv6DnsServers.joinToString(", ").ifBlank { "无" }
            lines += "IPv6 网关：$v6Gw"
            lines += "IPv6 DNS：$v6Dns"
        }

        if (config.showUpdatedTime && updatedAtMillis != null) {
            val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(updatedAtMillis))
            lines += "更新于：$timeStr"
        }

        if (lines.isEmpty()) {
            val fallback = when {
                !hasRoot -> "未获取 Root 权限，暂无法自动切换"
                !autoConfigEnabled -> "自动配置已暂停"
                else -> "正在监听网络状态"
            }
            return FormattedMonitorNotification(
                summaryText = fallback,
                expandedText = fallback,
            )
        }

        val summary = summaryParts.joinToString(" · ").ifBlank { lines.first() }
        return FormattedMonitorNotification(
            summaryText = summary,
            expandedText = lines.joinToString("\n"),
        )
    }
}

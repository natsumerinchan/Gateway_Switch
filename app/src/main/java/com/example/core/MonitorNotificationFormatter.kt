package com.example.core

import android.content.Context
import com.example.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NotificationDisplayConfig(
    val showWifiSsid: Boolean = true,
    val showInterfaceName: Boolean = true,
    val showIpv4Address: Boolean = true,
    val showIpv4Gateway: Boolean = true,
    val showIpv4Dns: Boolean = true,
    val showIpv6Gateway: Boolean = false,
    val showIpv6Dns: Boolean = false,
    val showAutoConfigAndProfile: Boolean = true,
    val showUpdatedTime: Boolean = false,
)

data class FormattedMonitorNotification(
    val summaryText: String,
    val expandedText: String,
)

data class MonitorNotificationStrings(
    val noRootDetail: String,
    val noRootShort: String,
    val autoPausedDetail: String,
    val autoPausedShort: String,
    val activeProfile: (String) -> String,
    val autoWaitingDetail: String,
    val autoWaitingShort: String,
    val wifiConnected: (String) -> String,
    val wifiDisconnectedDetail: String,
    val wifiDisconnectedShort: String,
    val ifaceName: (String) -> String,
    val ipv4Addr: (String) -> String,
    val ipv4Gw: (String) -> String,
    val ipv4GwShort: (String) -> String,
    val ipv4Dns: (String) -> String,
    val ipv6Gw: (String) -> String,
    val ipv6Dns: (String) -> String,
    val updatedAt: (String) -> String,
    val valueNone: String,
    val monitoringNetwork: String,
) {
    companion object {
        fun fromContext(context: Context): MonitorNotificationStrings = MonitorNotificationStrings(
            noRootDetail = context.getString(R.string.notify_no_root_detail),
            noRootShort = context.getString(R.string.notify_no_root_short),
            autoPausedDetail = context.getString(R.string.notify_auto_paused_detail),
            autoPausedShort = context.getString(R.string.notify_auto_paused_short),
            activeProfile = { context.getString(R.string.notify_active_profile, it) },
            autoWaitingDetail = context.getString(R.string.notify_auto_waiting_detail),
            autoWaitingShort = context.getString(R.string.notify_auto_waiting_short),
            wifiConnected = { context.getString(R.string.notify_wifi_connected, it) },
            wifiDisconnectedDetail = context.getString(R.string.notify_wifi_disconnected_detail),
            wifiDisconnectedShort = context.getString(R.string.notify_wifi_disconnected_short),
            ifaceName = { context.getString(R.string.notify_iface_name, it) },
            ipv4Addr = { context.getString(R.string.notify_ipv4_addr, it) },
            ipv4Gw = { context.getString(R.string.notify_ipv4_gw, it) },
            ipv4GwShort = { context.getString(R.string.notify_ipv4_gw_short, it) },
            ipv4Dns = { context.getString(R.string.notify_ipv4_dns, it) },
            ipv6Gw = { context.getString(R.string.notify_ipv6_gw, it) },
            ipv6Dns = { context.getString(R.string.notify_ipv6_dns, it) },
            updatedAt = { context.getString(R.string.notify_updated_at, it) },
            valueNone = context.getString(R.string.value_none),
            monitoringNetwork = context.getString(R.string.notify_monitoring_network),
        )
    }
}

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
        strings: MonitorNotificationStrings,
    ): FormattedMonitorNotification {
        val summaryParts = mutableListOf<String>()
        val lines = mutableListOf<String>()

        if (!hasRoot) {
            lines += strings.noRootDetail
            summaryParts += strings.noRootShort
        }

        if (config.showAutoConfigAndProfile) {
            when {
                !autoConfigEnabled -> {
                    lines += strings.autoPausedDetail
                    summaryParts += strings.autoPausedShort
                }
                !activeProfileName.isNullOrBlank() -> {
                    lines += strings.activeProfile(activeProfileName)
                    summaryParts += activeProfileName
                }
                else -> {
                    lines += strings.autoWaitingDetail
                    summaryParts += strings.autoWaitingShort
                }
            }
        }

        val isEthernetConnected = snapshot != null &&
            NetworkInspector.isLikelyWiredInterface(snapshot.interfaceName) &&
            (snapshot.isDefaultActive || (
                snapshot.isUp && (
                    snapshot.ipv4Address.isNotBlank() ||
                        snapshot.ipv6Addresses.isNotEmpty() ||
                        snapshot.ipv4Gateway.isNotBlank() ||
                        snapshot.ipv6Gateway.isNotBlank()
                    )
                ))

        if (config.showWifiSsid) {
            val ssidLabel = currentWifiSsid?.takeIf { it.isNotBlank() }
            if (ssidLabel != null) {
                lines += strings.wifiConnected(ssidLabel)
                summaryParts += ssidLabel
            } else if (!isEthernetConnected) {
                lines += strings.wifiDisconnectedDetail
                summaryParts += strings.wifiDisconnectedShort
            }
        }

        if (config.showInterfaceName && snapshot != null) {
            lines += strings.ifaceName(snapshot.interfaceName)
        }

        if (config.showIpv4Address && snapshot != null) {
            if (snapshot.ipv4Address.isNotBlank()) {
                lines += strings.ipv4Addr("${snapshot.ipv4Address}/${snapshot.ipv4Prefix}")
                if (summaryParts.size < 3) summaryParts += snapshot.ipv4Address
            } else {
                lines += strings.ipv4Addr(strings.valueNone)
            }
        }

        if (config.showIpv4Gateway && snapshot != null) {
            val gw = snapshot.ipv4Gateway.ifBlank { strings.valueNone }
            lines += strings.ipv4Gw(gw)
            if (summaryParts.size < 3 && snapshot.ipv4Gateway.isNotBlank()) {
                summaryParts += strings.ipv4GwShort(gw)
            }
        }

        if (config.showIpv4Dns && snapshot != null) {
            val dns = snapshot.ipv4DnsServers.joinToString(", ").ifBlank { strings.valueNone }
            lines += strings.ipv4Dns(dns)
        }

        if (config.showIpv6Gateway && snapshot != null) {
            val v6Gw = snapshot.ipv6Gateway.ifBlank { strings.valueNone }
            lines += strings.ipv6Gw(v6Gw)
        }

        if (config.showIpv6Dns && snapshot != null) {
            val v6Dns = snapshot.ipv6DnsServers.joinToString(", ").ifBlank { strings.valueNone }
            lines += strings.ipv6Dns(v6Dns)
        }

        if (config.showUpdatedTime && updatedAtMillis != null) {
            val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(updatedAtMillis))
            lines += strings.updatedAt(timeStr)
        }

        if (lines.isEmpty()) {
            val fallback = when {
                !hasRoot -> strings.noRootDetail
                !autoConfigEnabled -> strings.autoPausedShort
                else -> strings.monitoringNetwork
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

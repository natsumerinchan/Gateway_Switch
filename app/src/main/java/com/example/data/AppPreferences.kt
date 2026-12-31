package com.example.data

import android.content.Context
import com.example.core.KernelCapabilities
import com.example.core.NotificationDisplayConfig
import com.example.core.SavedVpnState
import org.json.JSONObject

class AppPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var autoApplyOnBoot: Boolean
        get() = prefs.getBoolean(KEY_AUTO_APPLY_ON_BOOT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_APPLY_ON_BOOT, value).apply()
        }

    var bootDelaySeconds: Int
        get() = prefs.getInt(KEY_BOOT_DELAY_SECONDS, DEFAULT_DELAY_SECONDS)
            .coerceIn(MIN_DELAY_SECONDS, MAX_DELAY_SECONDS)
        set(value) {
            prefs.edit()
                .putInt(KEY_BOOT_DELAY_SECONDS, value.coerceIn(MIN_DELAY_SECONDS, MAX_DELAY_SECONDS))
                .apply()
        }

    var backgroundWifiMonitorEnabled: Boolean
        get() = prefs.getBoolean(KEY_BG_WIFI_MONITOR_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_BG_WIFI_MONITOR_ENABLED, value).apply()
        }

    var autoConfigEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CONFIG_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_CONFIG_ENABLED, value).apply()
        }

    var savedVpnState: SavedVpnState?
        get() {
            val raw = prefs.getString(KEY_SAVED_VPN_STATE_JSON, null).orEmpty()
            if (raw.isBlank()) return null
            return runCatching {
                val json = JSONObject(raw)
                SavedVpnState(
                    packageName = json.optString("pkg", ""),
                    serviceComponent = json.optString("comp", ""),
                    interfaceName = json.optString("iface", ""),
                    wasAlwaysOn = json.optBoolean("alwaysOn", false),
                    wasLockdown = json.optBoolean("lockdown", false),
                    isLegacy = json.optBoolean("legacy", false),
                    disconnectedOnSsid = json.optString("ssid", "").takeIf { it.isNotBlank() },
                    disconnectedAtMillis = json.optLong("ts", 0L),
                ).takeIf { it.hasTarget }
            }.getOrNull()
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null || !value.hasTarget) {
                editor.remove(KEY_SAVED_VPN_STATE_JSON)
            } else {
                val json = JSONObject()
                    .put("pkg", value.packageName)
                    .put("comp", value.serviceComponent)
                    .put("iface", value.interfaceName)
                    .put("alwaysOn", value.wasAlwaysOn)
                    .put("lockdown", value.wasLockdown)
                    .put("legacy", value.isLegacy)
                    .put("ssid", value.disconnectedOnSsid.orEmpty())
                    .put("ts", value.disconnectedAtMillis)
                editor.putString(KEY_SAVED_VPN_STATE_JSON, json.toString())
            }
            editor.apply()
        }

    var notificationDisplayConfig: NotificationDisplayConfig
        get() {
            val legacyIfaceIp = prefs.getBoolean(KEY_NOTIFY_SHOW_IFACE_IP, true)
            val legacyV6Info = prefs.getBoolean(KEY_NOTIFY_SHOW_V6_INFO, false)
            return NotificationDisplayConfig(
                showWifiSsid = prefs.getBoolean(KEY_NOTIFY_SHOW_SSID, true),
                showInterfaceName = prefs.getBoolean(KEY_NOTIFY_SHOW_IFACE_NAME, legacyIfaceIp),
                showIpv4Address = prefs.getBoolean(KEY_NOTIFY_SHOW_V4_ADDR, legacyIfaceIp),
                showIpv4Gateway = prefs.getBoolean(KEY_NOTIFY_SHOW_V4_GW, true),
                showIpv4Dns = prefs.getBoolean(KEY_NOTIFY_SHOW_V4_DNS, true),
                showIpv6Gateway = prefs.getBoolean(KEY_NOTIFY_SHOW_V6_GW, legacyV6Info),
                showIpv6Dns = prefs.getBoolean(KEY_NOTIFY_SHOW_V6_DNS, legacyV6Info),
                showAutoConfigAndProfile = prefs.getBoolean(KEY_NOTIFY_SHOW_AUTO_PROFILE, true),
                showUpdatedTime = prefs.getBoolean(KEY_NOTIFY_SHOW_UPDATED_TIME, false),
            )
        }
        set(value) {
            prefs.edit()
                .putBoolean(KEY_NOTIFY_SHOW_SSID, value.showWifiSsid)
                .putBoolean(KEY_NOTIFY_SHOW_IFACE_NAME, value.showInterfaceName)
                .putBoolean(KEY_NOTIFY_SHOW_V4_ADDR, value.showIpv4Address)
                .putBoolean(KEY_NOTIFY_SHOW_V4_GW, value.showIpv4Gateway)
                .putBoolean(KEY_NOTIFY_SHOW_V4_DNS, value.showIpv4Dns)
                .putBoolean(KEY_NOTIFY_SHOW_V6_GW, value.showIpv6Gateway)
                .putBoolean(KEY_NOTIFY_SHOW_V6_DNS, value.showIpv6Dns)
                .putBoolean(KEY_NOTIFY_SHOW_AUTO_PROFILE, value.showAutoConfigAndProfile)
                .putBoolean(KEY_NOTIFY_SHOW_UPDATED_TIME, value.showUpdatedTime)
                .apply()
        }

    var themeMode: ThemeMode
        get() = ThemeMode.fromStorage(prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.storageValue))
        set(value) {
            prefs.edit().putString(KEY_THEME_MODE, value.storageValue).apply()
        }

    var kernelCapabilities: KernelCapabilities?
        get() {
            val checkedAt = prefs.getLong(KEY_KERNEL_CHECKED_AT, -1L)
            if (checkedAt <= 0L) return null
            return KernelCapabilities(
                kernelVersion = prefs.getString(KEY_KERNEL_VERSION, "").orEmpty(),
                hasIpBinary = readTriState(KEY_KERNEL_HAS_IP),
                ipv4PolicyRouting = readTriState(KEY_KERNEL_IPV4_POLICY),
                ipv6Supported = readTriState(KEY_KERNEL_IPV6_STACK),
                ipv6PolicyRouting = readTriState(KEY_KERNEL_IPV6_POLICY),
                ipv4NatSupported = readTriState(KEY_KERNEL_IPV4_NAT),
                ipv6NatSupported = readTriState(KEY_KERNEL_IPV6_NAT),
                ndcSetNetDnsSupported = readTriState(KEY_KERNEL_NDC_SETNETDNS),
                checkedAtMillis = checkedAt,
                configSource = prefs.getString(KEY_KERNEL_CONFIG_SOURCE, "").orEmpty(),
                kernelConfigs = readStringMap(KEY_KERNEL_CONFIGS_JSON),
                probeDetails = readStringMap(KEY_KERNEL_PROBE_DETAILS_JSON),
            )
        }
        set(value) {
            val editor = prefs.edit()
            if (value == null) {
                editor.remove(KEY_KERNEL_CHECKED_AT)
                    .remove(KEY_KERNEL_VERSION)
                    .remove(KEY_KERNEL_HAS_IP)
                    .remove(KEY_KERNEL_IPV4_POLICY)
                    .remove(KEY_KERNEL_IPV6_STACK)
                    .remove(KEY_KERNEL_IPV6_POLICY)
                    .remove(KEY_KERNEL_IPV4_NAT)
                    .remove(KEY_KERNEL_IPV6_NAT)
                    .remove(KEY_KERNEL_NDC_SETNETDNS)
                    .remove(KEY_KERNEL_CONFIG_SOURCE)
                    .remove(KEY_KERNEL_CONFIGS_JSON)
                    .remove(KEY_KERNEL_PROBE_DETAILS_JSON)
            } else {
                editor.putLong(KEY_KERNEL_CHECKED_AT, value.checkedAtMillis ?: System.currentTimeMillis())
                    .putString(KEY_KERNEL_VERSION, value.kernelVersion)
                    .putInt(KEY_KERNEL_HAS_IP, toTriState(value.hasIpBinary))
                    .putInt(KEY_KERNEL_IPV4_POLICY, toTriState(value.ipv4PolicyRouting))
                    .putInt(KEY_KERNEL_IPV6_STACK, toTriState(value.ipv6Supported))
                    .putInt(KEY_KERNEL_IPV6_POLICY, toTriState(value.ipv6PolicyRouting))
                    .putInt(KEY_KERNEL_IPV4_NAT, toTriState(value.ipv4NatSupported))
                    .putInt(KEY_KERNEL_IPV6_NAT, toTriState(value.ipv6NatSupported))
                    .putInt(KEY_KERNEL_NDC_SETNETDNS, toTriState(value.ndcSetNetDnsSupported))
                    .putString(KEY_KERNEL_CONFIG_SOURCE, value.configSource)
                    .putString(KEY_KERNEL_CONFIGS_JSON, writeStringMap(value.kernelConfigs))
                    .putString(KEY_KERNEL_PROBE_DETAILS_JSON, writeStringMap(value.probeDetails))
            }
            editor.apply()
        }

    private fun readStringMap(key: String): Map<String, String> {
        val raw = prefs.getString(key, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            val result = linkedMapOf<String, String>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                result[k] = json.optString(k, "")
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun writeStringMap(map: Map<String, String>): String {
        if (map.isEmpty()) return ""
        val json = JSONObject()
        map.forEach { (k, v) -> json.put(k, v) }
        return json.toString()
    }

    private fun readTriState(key: String): Boolean? = when (prefs.getInt(key, TRI_UNKNOWN)) {
        TRI_TRUE -> true
        TRI_FALSE -> false
        else -> null
    }

    private fun toTriState(value: Boolean?): Int = when (value) {
        true -> TRI_TRUE
        false -> TRI_FALSE
        null -> TRI_UNKNOWN
    }

    companion object {
        private const val PREFS_NAME = "gateway_switch_prefs"
        private const val KEY_AUTO_APPLY_ON_BOOT = "auto_apply_on_boot"
        private const val KEY_BOOT_DELAY_SECONDS = "boot_delay_seconds"
        private const val KEY_BG_WIFI_MONITOR_ENABLED = "bg_wifi_monitor_enabled"
        private const val KEY_AUTO_CONFIG_ENABLED = "auto_config_enabled"
        private const val KEY_SAVED_VPN_STATE_JSON = "saved_vpn_state_json"
        private const val KEY_NOTIFY_SHOW_SSID = "notify_show_ssid"
        private const val KEY_NOTIFY_SHOW_IFACE_IP = "notify_show_iface_ip"
        private const val KEY_NOTIFY_SHOW_IFACE_NAME = "notify_show_iface_name"
        private const val KEY_NOTIFY_SHOW_V4_ADDR = "notify_show_v4_addr"
        private const val KEY_NOTIFY_SHOW_V4_GW = "notify_show_v4_gw"
        private const val KEY_NOTIFY_SHOW_V4_DNS = "notify_show_v4_dns"
        private const val KEY_NOTIFY_SHOW_V6_INFO = "notify_show_v6_info"
        private const val KEY_NOTIFY_SHOW_V6_GW = "notify_show_v6_gw"
        private const val KEY_NOTIFY_SHOW_V6_DNS = "notify_show_v6_dns"
        private const val KEY_NOTIFY_SHOW_AUTO_PROFILE = "notify_show_auto_profile"
        private const val KEY_NOTIFY_SHOW_UPDATED_TIME = "notify_show_updated_time"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_KERNEL_CHECKED_AT = "kernel_checked_at"
        private const val KEY_KERNEL_VERSION = "kernel_version"
        private const val KEY_KERNEL_HAS_IP = "kernel_has_ip"
        private const val KEY_KERNEL_IPV4_POLICY = "kernel_ipv4_policy"
        private const val KEY_KERNEL_IPV6_STACK = "kernel_ipv6_stack"
        private const val KEY_KERNEL_IPV6_POLICY = "kernel_ipv6_policy"
        private const val KEY_KERNEL_IPV4_NAT = "kernel_ipv4_nat"
        private const val KEY_KERNEL_IPV6_NAT = "kernel_ipv6_nat"
        private const val KEY_KERNEL_NDC_SETNETDNS = "kernel_ndc_setnetdns"
        private const val KEY_KERNEL_CONFIG_SOURCE = "kernel_config_source"
        private const val KEY_KERNEL_CONFIGS_JSON = "kernel_configs_json"
        private const val KEY_KERNEL_PROBE_DETAILS_JSON = "kernel_probe_details_json"
        private const val TRI_UNKNOWN = -1
        private const val TRI_FALSE = 0
        private const val TRI_TRUE = 1
        const val DEFAULT_DELAY_SECONDS = 15
        const val MIN_DELAY_SECONDS = 5
        const val MAX_DELAY_SECONDS = 120
        val DELAY_OPTIONS = listOf(5, 15, 30, 60)
    }
}

enum class ThemeMode(val storageValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromStorage(raw: String?): ThemeMode =
            entries.firstOrNull { it.storageValue == raw } ?: SYSTEM
    }
}

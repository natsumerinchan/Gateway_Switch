package com.example.data

import android.content.Context
import com.example.core.NotificationDisplayConfig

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

    companion object {
        private const val PREFS_NAME = "gateway_switch_prefs"
        private const val KEY_AUTO_APPLY_ON_BOOT = "auto_apply_on_boot"
        private const val KEY_BOOT_DELAY_SECONDS = "boot_delay_seconds"
        private const val KEY_BG_WIFI_MONITOR_ENABLED = "bg_wifi_monitor_enabled"
        private const val KEY_AUTO_CONFIG_ENABLED = "auto_config_enabled"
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

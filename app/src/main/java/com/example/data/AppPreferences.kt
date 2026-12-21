package com.example.data

import android.content.Context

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

    companion object {
        private const val PREFS_NAME = "gateway_switch_prefs"
        private const val KEY_AUTO_APPLY_ON_BOOT = "auto_apply_on_boot"
        private const val KEY_BOOT_DELAY_SECONDS = "boot_delay_seconds"
        private const val KEY_BG_WIFI_MONITOR_ENABLED = "bg_wifi_monitor_enabled"
        const val DEFAULT_DELAY_SECONDS = 15
        const val MIN_DELAY_SECONDS = 5
        const val MAX_DELAY_SECONDS = 120
        val DELAY_OPTIONS = listOf(5, 15, 30, 60)
    }
}


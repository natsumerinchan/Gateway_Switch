package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.AppPreferences

/**
 * Restarts the background Wi-Fi monitor service after reboot or app upgrade
 * when the user has explicitly enabled it.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val prefs = AppPreferences(context)
            if (prefs.backgroundWifiMonitorEnabled) {
                WifiMonitorService.start(context)
            }
        }
    }
}

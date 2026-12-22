package com.example.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R

/**
 * Helpers for checking background execution restrictions and jumping users directly
 * to battery optimization, notification, app details, and OEM auto-start settings.
 */
object BackgroundMonitorHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    fun isNotificationPermissionRequired(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun hasNotificationPermission(context: Context): Boolean {
        val granted = if (isNotificationPermissionRequired()) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun detectOemLabel(context: Context): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val brand = Build.BRAND.orEmpty().lowercase()
        val combined = "$manufacturer $brand"
        return when {
            combined.contains("oppo") || combined.contains("oneplus") || combined.contains("realme") ->
                context.getString(R.string.oem_coloros)
            combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("poco") ->
                "HyperOS / MIUI"
            combined.contains("huawei") || combined.contains("honor") ->
                "HarmonyOS / EMUI / MagicOS"
            combined.contains("vivo") || combined.contains("iqoo") ->
                "OriginOS / vivo"
            combined.contains("meizu") ->
                "Flyme"
            combined.contains("samsung") ->
                "One UI"
            else -> context.getString(R.string.oem_android_generic)
        }
    }

    @SuppressLint("BatteryLife")
    fun createBatteryOptimizationIntents(context: Context): List<Intent> {
        val pkgUri = Uri.parse("package:${context.packageName}")
        return listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            createAppDetailsIntent(context),
        )
    }

    fun createAppDetailsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        )

    fun createNotificationSettingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            createAppDetailsIntent(context)
        }

    fun createAutoStartIntents(context: Context): List<Intent> {
        val candidates = listOf(
            // ColorOS / OPPO / OnePlus / Realme
            componentIntent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            componentIntent("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            componentIntent("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            componentIntent("com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"),
            componentIntent("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            componentIntent("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
            // Xiaomi / HyperOS / MIUI
            componentIntent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            // Huawei / Honor
            componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            componentIntent("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            // vivo / iQOO
            componentIntent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            componentIntent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            // Meizu
            componentIntent("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
            // Samsung
            componentIntent("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
        )
        return candidates + createAppDetailsIntent(context)
    }

    private fun componentIntent(pkg: String, cls: String): Intent =
        Intent().apply { component = ComponentName(pkg, cls) }

    fun openFirstResolvableIntent(context: Context, intents: List<Intent>): Boolean {
        val pm = context.packageManager
        for (rawIntent in intents) {
            val intent = Intent(rawIntent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching { pm.resolveActivity(intent, 0) != null }.getOrDefault(false)
            if (resolved) {
                val started = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (started) return true
            }
        }
        return false
    }
}

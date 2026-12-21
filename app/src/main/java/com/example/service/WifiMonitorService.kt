package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.NetworkInspector
import com.example.core.RootShell
import com.example.core.WifiAutomationCoordinator
import com.example.core.WifiEvaluateOutcome
import com.example.data.AppDatabase
import com.example.data.AppPreferences
import com.example.data.GatewayRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Persistent foreground service keeping Wi-Fi SSID matching and disconnect auto-DHCP restore
 * active even when the app UI is closed or backgrounded.
 */
class WifiMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var rootShell: RootShell
    private lateinit var inspector: NetworkInspector
    private lateinit var repository: GatewayRepository
    private lateinit var preferences: AppPreferences

    private var defaultCallback: ConnectivityManager.NetworkCallback? = null
    private var lanCallback: ConnectivityManager.NetworkCallback? = null
    private var debounceJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        rootShell = RootShell()
        inspector = NetworkInspector(applicationContext, rootShell)
        preferences = AppPreferences(applicationContext)
        val db = AppDatabase.getInstance(applicationContext)
        repository = GatewayRepository(db.gatewayProfileDao(), db.executionLogDao())

        ensureNotificationChannel()
        startForegroundCompat(buildNotification(getString(R.string.service_notification_starting)))
        registerCallbacks()
        _isRunning.value = true
        scheduleEvaluate(initialDelayMs = 300L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            preferences.backgroundWifiMonitorEnabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_START && !preferences.backgroundWifiMonitorEnabled) {
            preferences.backgroundWifiMonitorEnabled = true
        }
        startForegroundCompat(buildNotification(getString(R.string.service_notification_running)))
        scheduleEvaluate(initialDelayMs = 300L)
        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        debounceJob?.cancel()
        defaultCallback?.let { cb ->
            runCatching { connectivityManager.unregisterNetworkCallback(cb) }
        }
        lanCallback?.let { cb ->
            runCatching { connectivityManager.unregisterNetworkCallback(cb) }
        }
        defaultCallback = null
        lanCallback = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun registerCallbacks() {
        val defaultCb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleEvaluate()
            override fun onLost(network: Network) = scheduleEvaluate()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                scheduleEvaluate()
        }
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(defaultCb)
            defaultCallback = defaultCb
        }

        val lanCb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleEvaluate()
            override fun onLost(network: Network) = scheduleEvaluate()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                scheduleEvaluate()
        }
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            req.addTransportType(NetworkCapabilities.TRANSPORT_USB)
        }
        runCatching {
            connectivityManager.registerNetworkCallback(req.build(), lanCb)
            lanCallback = lanCb
        }
    }

    private fun scheduleEvaluate(initialDelayMs: Long = 700L) {
        debounceJob?.cancel()
        debounceJob = serviceScope.launch {
            delay(initialDelayMs)
            var rootRetries = 0
            var networkRetries = 0
            var failRetries = 0
            while (true) {
                val hasRoot = rootShell.checkRootAccess()
                if (!hasRoot) {
                    updateNotification(getString(R.string.service_notification_no_root))
                    if (rootRetries < MAX_ROOT_RETRIES) {
                        rootRetries++
                        delay(4_000L)
                        continue
                    }
                    return@launch
                }
                val list = inspector.inspectAllInterfaces(useRootEnrichment = true)
                val wifiIface = list.firstOrNull { NetworkInspector.isLikelyWifiInterface(it.interfaceName) }?.interfaceName
                val ssid = inspector.detectCurrentWifiSsid(useRoot = true, wifiInterfaceName = wifiIface)
                val profiles = repository.profiles.first()
                val statusText = if (ssid != null) {
                    getString(R.string.service_notification_wifi_connected, ssid)
                } else {
                    getString(R.string.service_notification_wifi_disconnected)
                }
                updateNotification(statusText)
                val outcome = WifiAutomationCoordinator.evaluate(
                    currentSsid = ssid,
                    interfaces = list,
                    preferredInterfaceName = list.firstOrNull { it.isDefaultActive }?.interfaceName
                        ?: wifiIface
                        ?: "wlan0",
                    profiles = profiles,
                    rootShell = rootShell,
                    repository = repository,
                    preferences = preferences,
                )
                when (outcome) {
                    WifiEvaluateOutcome.PENDING_NETWORK -> {
                        if (networkRetries < MAX_NETWORK_RETRIES) {
                            networkRetries++
                            delay(3_000L)
                            continue
                        }
                    }
                    WifiEvaluateOutcome.FAILED -> {
                        if (failRetries < MAX_APPLY_RETRIES) {
                            failRetries++
                            delay(6_000L)
                            continue
                        }
                    }
                    WifiEvaluateOutcome.SKIPPED_COOLDOWN -> {
                        if (networkRetries < 2) {
                            networkRetries++
                            delay(3_000L)
                            continue
                        }
                    }
                    else -> Unit
                }
                return@launch
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.service_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(contentText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WifiMonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_gateway_notify)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(contentText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.service_action_stop), stopIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.example.action.START_WIFI_MONITOR"
        const val ACTION_STOP = "com.example.action.STOP_WIFI_MONITOR"
        private const val CHANNEL_ID = "wifi_monitor_channel"
        private const val NOTIFICATION_ID = 2001
        private const val MAX_ROOT_RETRIES = 6
        private const val MAX_NETWORK_RETRIES = 8
        private const val MAX_APPLY_RETRIES = 2

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context): Boolean = runCatching {
            val intent = Intent(context, WifiMonitorService::class.java).apply { action = ACTION_START }
            ContextCompat.startForegroundService(context, intent)
            true
        }.getOrDefault(false)

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, WifiMonitorService::class.java))
            }
        }
    }
}

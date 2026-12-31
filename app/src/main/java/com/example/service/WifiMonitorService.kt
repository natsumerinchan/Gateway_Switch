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
import com.example.core.FormattedMonitorNotification
import com.example.core.InterfaceSnapshot
import com.example.core.IpValidator
import com.example.core.MonitorNotificationFormatter
import com.example.core.MonitorNotificationStrings
import com.example.core.NetworkInspector
import com.example.core.RootShell
import com.example.core.ShellMessages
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
    private val evalTrigger = Channel<Unit>(Channel.CONFLATED)
    private var evalLoopJob: Job? = null

    @Volatile private var hasCachedState: Boolean = false
    @Volatile private var lastHasRoot: Boolean = true
    @Volatile private var lastSsid: String? = null
    @Volatile private var lastSnapshot: InterfaceSnapshot? = null
    @Volatile private var lastActiveProfileName: String? = null
    @Volatile private var lastUpdatedAtMs: Long? = null

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        rootShell = RootShell(ShellMessages.fromContext(applicationContext))
        inspector = NetworkInspector(applicationContext, rootShell)
        preferences = AppPreferences(applicationContext)
        val db = AppDatabase.getInstance(applicationContext)
        repository = GatewayRepository(db.gatewayProfileDao(), db.executionLogDao())

        ensureNotificationChannel()
        startForegroundCompat(buildNotification(getString(R.string.service_notification_starting)))
        registerCallbacks()
        observeAutomationEvents()
        startEvalLoop()
        _isRunning.value = true
        scheduleEvaluate()
    }

    private fun observeAutomationEvents() {
        serviceScope.launch {
            WifiAutomationCoordinator.events.collect { event ->
                when (event) {
                    is com.example.core.WifiAutomationEvent.Applied -> {
                        val profiles = repository.profiles.first()
                        val matchedName = profiles.firstOrNull { it.id == event.profileId }?.name
                        if (event.ssid != null) lastSsid = event.ssid
                        if (matchedName != null) lastActiveProfileName = matchedName
                        lastHasRoot = true
                        lastUpdatedAtMs = System.currentTimeMillis()
                        hasCachedState = true
                        updateNotificationFromCache()
                    }
                    is com.example.core.WifiAutomationEvent.AutoRestoredDhcp -> {
                        lastActiveProfileName = null
                        lastUpdatedAtMs = System.currentTimeMillis()
                        if (hasCachedState) {
                            updateNotificationFromCache()
                        }
                    }
                    is com.example.core.WifiAutomationEvent.Toast,
                    is com.example.core.WifiAutomationEvent.VpnStateChanged -> Unit
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                preferences.backgroundWifiMonitorEnabled = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> {
                if (hasCachedState) {
                    updateNotificationFromCache()
                }
                return START_STICKY
            }
            ACTION_REEVALUATE -> {
                if (hasCachedState) {
                    updateNotificationFromCache()
                }
                scheduleEvaluate()
                return START_STICKY
            }
            ACTION_START -> {
                if (!preferences.backgroundWifiMonitorEnabled) {
                    preferences.backgroundWifiMonitorEnabled = true
                }
            }
        }
        val initial = if (hasCachedState) {
            formatFromCache()
        } else {
            val text = getString(R.string.service_notification_running)
            FormattedMonitorNotification(text, text)
        }
        startForegroundCompat(buildNotification(initial))
        scheduleEvaluate()
        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        evalLoopJob?.cancel()
        evalTrigger.close()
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

    private fun scheduleEvaluate() {
        evalTrigger.trySend(Unit)
    }

    private fun drainPendingTriggers() {
        while (evalTrigger.tryReceive().isSuccess) {
            // Drain coalesced events emitted while an evaluation/apply was already running.
        }
    }

    private suspend fun waitForRetryOrTrigger(delayMs: Long) {
        withTimeoutOrNull(delayMs) {
            evalTrigger.receive()
        }
        drainPendingTriggers()
    }

    private fun startEvalLoop() {
        evalLoopJob?.cancel()
        evalLoopJob = serviceScope.launch {
            while (true) {
                evalTrigger.receive()
                delay(250L)
                drainPendingTriggers()
                runEvaluateWithRetries()
            }
        }
    }

    private suspend fun runEvaluateWithRetries() {
        var rootRetries = 0
        var networkRetries = 0
        var failRetries = 0
        while (true) {
            val hasRoot = rootShell.checkRootAccess()
            if (!hasRoot) {
                lastHasRoot = false
                lastUpdatedAtMs = System.currentTimeMillis()
                hasCachedState = true
                updateNotificationFromCache()
                if (rootRetries < MAX_ROOT_RETRIES) {
                    rootRetries++
                    waitForRetryOrTrigger(4_000L)
                    continue
                }
                return
            }
            val list = inspector.inspectAllInterfaces(useRootEnrichment = true)
            val wifiIface = list.firstOrNull { NetworkInspector.isLikelyWifiInterface(it.interfaceName) }?.interfaceName
            val ssid = inspector.detectCurrentWifiSsid(useRoot = true, wifiInterfaceName = wifiIface)
            val profiles = repository.profiles.first()
            val activeSnap = selectPrimarySnapshot(list, wifiIface)
            val appliedProfileName = profiles.firstOrNull { it.isLastApplied }?.name

            lastHasRoot = true
            lastSsid = ssid
            lastSnapshot = activeSnap
            lastActiveProfileName = appliedProfileName
            lastUpdatedAtMs = System.currentTimeMillis()
            hasCachedState = true
            updateNotificationFromCache()

            val preferredIface = list.firstOrNull { it.isDefaultActive }?.interfaceName
                ?: wifiIface
                ?: "wlan0"
            val outcome = WifiAutomationCoordinator.evaluate(
                context = applicationContext,
                currentSsid = ssid,
                interfaces = list,
                preferredInterfaceName = preferredIface,
                profiles = profiles,
                rootShell = rootShell,
                repository = repository,
                preferences = preferences,
            )
            when (outcome) {
                WifiEvaluateOutcome.APPLIED -> {
                    val matchedName = ssid?.let { current ->
                        WifiAutomationCoordinator.selectBestMatchedProfile(
                            profiles = profiles,
                            currentSsid = current,
                            interfaces = list,
                            preferredInterfaceName = preferredIface,
                        )?.name
                    }
                    delay(400L)
                    val refreshed = inspector.inspectAllInterfaces(useRootEnrichment = true)
                    val refreshedWifi = refreshed.firstOrNull {
                        NetworkInspector.isLikelyWifiInterface(it.interfaceName)
                    }?.interfaceName
                    lastSnapshot = selectPrimarySnapshot(refreshed, refreshedWifi)
                    lastActiveProfileName = matchedName ?: lastActiveProfileName
                    lastUpdatedAtMs = System.currentTimeMillis()
                    updateNotificationFromCache()
                    drainPendingTriggers()
                }
                WifiEvaluateOutcome.ALREADY_ACTIVE -> {
                    val matchedName = ssid?.let { current ->
                        WifiAutomationCoordinator.selectBestMatchedProfile(
                            profiles = profiles,
                            currentSsid = current,
                            interfaces = list,
                            preferredInterfaceName = preferredIface,
                        )?.name
                    }
                    lastActiveProfileName = matchedName ?: lastActiveProfileName
                    lastUpdatedAtMs = System.currentTimeMillis()
                    updateNotificationFromCache()
                }
                WifiEvaluateOutcome.RESTORED_DHCP -> {
                    delay(600L)
                    val refreshed = inspector.inspectAllInterfaces(useRootEnrichment = true)
                    val refreshedWifi = refreshed.firstOrNull {
                        NetworkInspector.isLikelyWifiInterface(it.interfaceName)
                    }?.interfaceName
                    lastSnapshot = selectPrimarySnapshot(refreshed, refreshedWifi)
                    lastActiveProfileName = null
                    lastUpdatedAtMs = System.currentTimeMillis()
                    updateNotificationFromCache()
                    drainPendingTriggers()
                }
                WifiEvaluateOutcome.PENDING_NETWORK -> {
                    if (networkRetries < MAX_NETWORK_RETRIES) {
                        networkRetries++
                        waitForRetryOrTrigger(1_500L)
                        continue
                    }
                }
                WifiEvaluateOutcome.FAILED -> {
                    if (failRetries < MAX_APPLY_RETRIES) {
                        failRetries++
                        waitForRetryOrTrigger(4_000L)
                        continue
                    }
                }
                WifiEvaluateOutcome.SKIPPED_COOLDOWN -> {
                    if (networkRetries < MAX_COOLDOWN_RETRIES) {
                        networkRetries++
                        waitForRetryOrTrigger(1_200L)
                        continue
                    }
                }
                WifiEvaluateOutcome.PAUSED_RANDOM_MAC -> Unit
                WifiEvaluateOutcome.IDLE -> {
                    // Right after reconnecting Wi-Fi, the interface can already have an IPv4 address
                    // before `cmd wifi status` finishes exposing the new SSID. Retry quickly.
                    val wifiUpWithIp = wifiIface != null && list.any {
                        it.interfaceName == wifiIface && it.isUp && it.ipv4Address.isNotBlank()
                    }
                    if (ssid == null && wifiUpWithIp && networkRetries < MAX_NETWORK_RETRIES) {
                        networkRetries++
                        waitForRetryOrTrigger(1_500L)
                        continue
                    }
                }
            }
            return
        }
    }

    private fun selectPrimarySnapshot(
        list: List<InterfaceSnapshot>,
        wifiIface: String?,
    ): InterfaceSnapshot? =
        list.firstOrNull { it.isDefaultActive }
            ?: wifiIface?.let { name -> list.firstOrNull { it.interfaceName == name } }
            ?: list.firstOrNull()

    private fun formatFromCache(): FormattedMonitorNotification =
        MonitorNotificationFormatter.format(
            config = preferences.notificationDisplayConfig,
            hasRoot = lastHasRoot,
            autoConfigEnabled = preferences.autoConfigEnabled,
            currentWifiSsid = lastSsid,
            snapshot = lastSnapshot,
            activeProfileName = lastActiveProfileName,
            updatedAtMillis = lastUpdatedAtMs,
            strings = MonitorNotificationStrings.fromContext(applicationContext),
        )

    private fun updateNotificationFromCache() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(formatFromCache()))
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

    private fun buildNotification(contentText: String): Notification =
        buildNotification(FormattedMonitorNotification(contentText, contentText))

    private fun buildNotification(formatted: FormattedMonitorNotification): Notification {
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
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_gateway_notify)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText(formatted.summaryText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.service_action_stop), stopIntent)

        if (formatted.expandedText.contains('\n') || formatted.expandedText != formatted.summaryText) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(formatted.expandedText))
        }
        return builder.build()
    }

    companion object {
        const val ACTION_START = "com.example.action.START_WIFI_MONITOR"
        const val ACTION_STOP = "com.example.action.STOP_WIFI_MONITOR"
        const val ACTION_REFRESH = "com.example.action.REFRESH_WIFI_MONITOR_NOTIFICATION"
        const val ACTION_REEVALUATE = "com.example.action.REEVALUATE_WIFI_MONITOR"
        private const val CHANNEL_ID = "wifi_monitor_channel"
        private const val NOTIFICATION_ID = 2001
        private const val MAX_ROOT_RETRIES = 6
        private const val MAX_NETWORK_RETRIES = 8
        private const val MAX_COOLDOWN_RETRIES = 6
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

        fun refreshNotification(context: Context) {
            if (!isRunning.value) return
            runCatching {
                val intent = Intent(context, WifiMonitorService::class.java).apply { action = ACTION_REFRESH }
                context.startService(intent)
            }
        }

        fun requestReevaluate(context: Context) {
            if (!isRunning.value) return
            runCatching {
                val intent = Intent(context, WifiMonitorService::class.java).apply { action = ACTION_REEVALUATE }
                context.startService(intent)
            }
        }
    }
}

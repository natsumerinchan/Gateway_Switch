package com.example.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.BackgroundMonitorHelper
import com.example.core.DiagnosticResult
import com.example.core.GatewayCommandBuilder
import com.example.core.GatewayProfile
import com.example.core.InterfaceSnapshot
import com.example.core.IpValidator
import com.example.core.NetworkInspector
import com.example.core.NotificationDisplayConfig
import com.example.core.PingResult
import com.example.core.PublicIpState
import com.example.core.RootShell
import com.example.core.RootStatus
import com.example.core.TracerouteIpMode
import com.example.core.WifiAutomationCoordinator
import com.example.core.WifiAutomationEvent
import com.example.data.AppDatabase
import com.example.data.AppPreferences
import com.example.data.ExecutionLogEntity
import com.example.data.GatewayRepository
import com.example.data.ThemeMode
import com.example.service.WifiMonitorService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab {
    SWITCHBOARD,
    LOGS,
    TOOLS,
    SETTINGS,
    ABOUT,
}

data class ScriptPreviewState(
    val title: String,
    val script: String,
)

data class MainUiState(
    val currentTab: AppTab = AppTab.SWITCHBOARD,
    val rootStatus: RootStatus = RootStatus.CHECKING,
    val isRefreshingNetwork: Boolean = false,
    val applyingProfileId: Long? = null,
    val isRestoringDhcp: Boolean = false,
    val interfaces: List<InterfaceSnapshot> = emptyList(),
    val selectedInterfaceName: String = "wlan0",
    val profiles: List<GatewayProfile> = emptyList(),
    val logs: List<ExecutionLogEntity> = emptyList(),
    val editingProfile: GatewayProfile? = null,
    val scriptPreview: ScriptPreviewState? = null,
    val showNoRootDialog: Boolean = false,
    val pendingDeleteProfile: GatewayProfile? = null,
    val showDhcpConfirmDialog: Boolean = false,
    val isPinging: Boolean = false,
    val pingResult: PingResult? = null,
    val isRunningNslookup: Boolean = false,
    val nslookupResult: DiagnosticResult? = null,
    val isRunningTraceroute: Boolean = false,
    val tracerouteResult: DiagnosticResult? = null,
    val isDumpingRoutes: Boolean = false,
    val routeDumpText: String = "",
    val autoApplyOnBoot: Boolean = false,
    val bootDelaySeconds: Int = AppPreferences.DEFAULT_DELAY_SECONDS,
    val isBootScriptInstalled: Boolean = false,
    val isUpdatingBootScript: Boolean = false,
    val publicIp: PublicIpState = PublicIpState(),
    val lastNetworkUpdatedAt: Long? = null,
    val isRealtimeMonitoring: Boolean = false,
    val currentWifiSsid: String? = null,
    val backgroundWifiMonitorEnabled: Boolean = false,
    val isBackgroundMonitorRunning: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val oemLabel: String = "",
    val autoConfigEnabled: Boolean = true,
    val notificationDisplayConfig: NotificationDisplayConfig = NotificationDisplayConfig(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
) {
    val activeSnapshot: InterfaceSnapshot
        get() = interfaces.firstOrNull { it.interfaceName == selectedInterfaceName }
            ?: interfaces.firstOrNull()
            ?: InterfaceSnapshot(interfaceName = selectedInterfaceName)

    val lastAppliedProfile: GatewayProfile?
        get() = profiles.firstOrNull { it.isLastApplied }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val connectivityManager =
        application.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val rootShell = RootShell()
    private val inspector = NetworkInspector(application, rootShell)
    private val preferences = AppPreferences(application)
    private val db = AppDatabase.getInstance(application)
    private val repository = GatewayRepository(db.gatewayProfileDao(), db.executionLogDao())

    private var defaultNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var lanNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var realtimeDebounceJob: Job? = null
    private var networkRefreshJob: Job? = null
    private var publicIpJob: Job? = null
    private var hasHandledInitialResume: Boolean = false
    private val latestProfiles = MutableStateFlow<List<GatewayProfile>>(emptyList())

    private data class EphemeralState(
        val currentTab: AppTab = AppTab.SWITCHBOARD,
        val rootStatus: RootStatus = RootStatus.CHECKING,
        val isRefreshingNetwork: Boolean = false,
        val applyingProfileId: Long? = null,
        val isRestoringDhcp: Boolean = false,
        val interfaces: List<InterfaceSnapshot> = emptyList(),
        val selectedInterfaceName: String = "wlan0",
        val editingProfile: GatewayProfile? = null,
        val scriptPreview: ScriptPreviewState? = null,
        val showNoRootDialog: Boolean = false,
        val pendingDeleteProfile: GatewayProfile? = null,
        val showDhcpConfirmDialog: Boolean = false,
        val isPinging: Boolean = false,
        val pingResult: PingResult? = null,
        val isRunningNslookup: Boolean = false,
        val nslookupResult: DiagnosticResult? = null,
        val isRunningTraceroute: Boolean = false,
        val tracerouteResult: DiagnosticResult? = null,
        val isDumpingRoutes: Boolean = false,
        val routeDumpText: String = "",
        val autoApplyOnBoot: Boolean = false,
        val bootDelaySeconds: Int = AppPreferences.DEFAULT_DELAY_SECONDS,
        val isBootScriptInstalled: Boolean = false,
        val isUpdatingBootScript: Boolean = false,
        val publicIp: PublicIpState = PublicIpState(),
        val lastNetworkUpdatedAt: Long? = null,
        val isRealtimeMonitoring: Boolean = false,
        val currentWifiSsid: String? = null,
        val backgroundWifiMonitorEnabled: Boolean = false,
        val isBackgroundMonitorRunning: Boolean = false,
        val isIgnoringBatteryOptimizations: Boolean = false,
        val hasNotificationPermission: Boolean = true,
        val oemLabel: String = BackgroundMonitorHelper.detectOemLabel(),
        val autoConfigEnabled: Boolean = true,
        val notificationDisplayConfig: NotificationDisplayConfig = NotificationDisplayConfig(),
        val themeMode: ThemeMode = ThemeMode.SYSTEM,
    )

    private val ephemeral = MutableStateFlow(
        EphemeralState(
            isRefreshingNetwork = true,
            autoApplyOnBoot = preferences.autoApplyOnBoot,
            bootDelaySeconds = preferences.bootDelaySeconds,
            backgroundWifiMonitorEnabled = preferences.backgroundWifiMonitorEnabled,
            isBackgroundMonitorRunning = WifiMonitorService.isRunning.value,
            isIgnoringBatteryOptimizations = BackgroundMonitorHelper.isIgnoringBatteryOptimizations(application),
            hasNotificationPermission = BackgroundMonitorHelper.hasNotificationPermission(application),
            oemLabel = BackgroundMonitorHelper.detectOemLabel(),
            autoConfigEnabled = preferences.autoConfigEnabled,
            notificationDisplayConfig = preferences.notificationDisplayConfig,
            themeMode = preferences.themeMode,
        ),
    )
    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessage = _toastMessage.asSharedFlow()

    val uiState: StateFlow<MainUiState> = combine(
        ephemeral,
        repository.profiles,
        repository.logs,
    ) { e, profiles, logs ->
        MainUiState(
            currentTab = e.currentTab,
            rootStatus = e.rootStatus,
            isRefreshingNetwork = e.isRefreshingNetwork,
            applyingProfileId = e.applyingProfileId,
            isRestoringDhcp = e.isRestoringDhcp,
            interfaces = e.interfaces,
            selectedInterfaceName = e.selectedInterfaceName,
            profiles = profiles,
            logs = logs,
            editingProfile = e.editingProfile,
            scriptPreview = e.scriptPreview,
            showNoRootDialog = e.showNoRootDialog,
            pendingDeleteProfile = e.pendingDeleteProfile,
            showDhcpConfirmDialog = e.showDhcpConfirmDialog,
            isPinging = e.isPinging,
            pingResult = e.pingResult,
            isRunningNslookup = e.isRunningNslookup,
            nslookupResult = e.nslookupResult,
            isRunningTraceroute = e.isRunningTraceroute,
            tracerouteResult = e.tracerouteResult,
            isDumpingRoutes = e.isDumpingRoutes,
            routeDumpText = e.routeDumpText,
            autoApplyOnBoot = e.autoApplyOnBoot,
            bootDelaySeconds = e.bootDelaySeconds,
            isBootScriptInstalled = e.isBootScriptInstalled,
            isUpdatingBootScript = e.isUpdatingBootScript,
            publicIp = e.publicIp,
            lastNetworkUpdatedAt = e.lastNetworkUpdatedAt,
            isRealtimeMonitoring = e.isRealtimeMonitoring,
            currentWifiSsid = e.currentWifiSsid,
            backgroundWifiMonitorEnabled = e.backgroundWifiMonitorEnabled,
            isBackgroundMonitorRunning = e.isBackgroundMonitorRunning,
            isIgnoringBatteryOptimizations = e.isIgnoringBatteryOptimizations,
            hasNotificationPermission = e.hasNotificationPermission,
            oemLabel = e.oemLabel,
            autoConfigEnabled = e.autoConfigEnabled,
            notificationDisplayConfig = e.notificationDisplayConfig,
            themeMode = e.themeMode,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainUiState(themeMode = preferences.themeMode),
    )

    init {
        viewModelScope.launch {
            WifiMonitorService.isRunning.collect { running ->
                ephemeral.update { it.copy(isBackgroundMonitorRunning = running) }
            }
        }
        viewModelScope.launch {
            WifiAutomationCoordinator.events.collect { event ->
                when (event) {
                    is WifiAutomationEvent.Toast -> _toastMessage.tryEmit(event.message)
                    is WifiAutomationEvent.Applied -> {
                        ephemeral.update { it.copy(selectedInterfaceName = event.targetInterface) }
                        delay(400)
                        refreshNetwork(useRoot = true, fetchPublicIp = true, allowWifiAutomation = false)
                    }
                    is WifiAutomationEvent.AutoRestoredDhcp -> {
                        delay(800)
                        refreshNetwork(useRoot = true, fetchPublicIp = true, allowWifiAutomation = false)
                    }
                }
            }
        }
        viewModelScope.launch {
            var isFirstLoad = true
            repository.profiles.collect { list ->
                latestProfiles.value = list
                if (isFirstLoad && list.isNotEmpty()) {
                    isFirstLoad = false
                    if (ephemeral.value.rootStatus == RootStatus.GRANTED &&
                        ephemeral.value.lastNetworkUpdatedAt != null
                    ) {
                        evaluateWifiMatchAutomation(
                            ephemeral.value.currentWifiSsid,
                            ephemeral.value.interfaces,
                        )
                    }
                }
            }
        }
        if (preferences.backgroundWifiMonitorEnabled && !WifiMonitorService.isRunning.value) {
            WifiMonitorService.start(application)
        }
        registerNetworkCallbacks()
        checkRootAndRefresh()
    }

    override fun onCleared() {
        realtimeDebounceJob?.cancel()
        networkRefreshJob?.cancel()
        publicIpJob?.cancel()
        defaultNetworkCallback?.let { cb ->
            runCatching { connectivityManager.unregisterNetworkCallback(cb) }
        }
        lanNetworkCallback?.let { cb ->
            runCatching { connectivityManager.unregisterNetworkCallback(cb) }
        }
        defaultNetworkCallback = null
        lanNetworkCallback = null
        super.onCleared()
    }

    private fun registerNetworkCallbacks() {
        val defaultCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scheduleRealtimeRefresh(forcePublicIp = true)
            }

            override fun onLost(network: Network) {
                scheduleRealtimeRefresh(forcePublicIp = true)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                scheduleRealtimeRefresh(forcePublicIp = false)
            }
        }
        val defaultRegistered = runCatching {
            connectivityManager.registerDefaultNetworkCallback(defaultCallback)
            defaultNetworkCallback = defaultCallback
        }.isSuccess

        val lanCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scheduleRealtimeRefresh(forcePublicIp = false)
            }

            override fun onLost(network: Network) {
                scheduleRealtimeRefresh(forcePublicIp = false)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                scheduleRealtimeRefresh(forcePublicIp = false)
            }
        }
        val lanRequestBuilder = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lanRequestBuilder.addTransportType(NetworkCapabilities.TRANSPORT_USB)
        }
        val lanRegistered = runCatching {
            connectivityManager.registerNetworkCallback(lanRequestBuilder.build(), lanCallback)
            lanNetworkCallback = lanCallback
        }.isSuccess

        ephemeral.update { it.copy(isRealtimeMonitoring = defaultRegistered || lanRegistered) }
    }

    private var pendingForcePublicIp = false

    private fun scheduleRealtimeRefresh(forcePublicIp: Boolean) {
        if (forcePublicIp) pendingForcePublicIp = true
        realtimeDebounceJob?.cancel()
        realtimeDebounceJob = viewModelScope.launch {
            delay(700L)
            if (ephemeral.value.rootStatus == RootStatus.CHECKING) return@launch
            val shouldFetchPublicIp = pendingForcePublicIp
            pendingForcePublicIp = false
            refreshNetwork(fetchPublicIp = shouldFetchPublicIp)
        }
    }

    fun onAppResumed() {
        refreshBackgroundStatus()
        if (!hasHandledInitialResume) {
            hasHandledInitialResume = true
            return
        }
        if (ephemeral.value.rootStatus == RootStatus.CHECKING) return
        refreshNetwork(fetchPublicIp = true)
    }

    fun refreshBackgroundStatus() {
        val app = getApplication<Application>()
        ephemeral.update {
            it.copy(
                backgroundWifiMonitorEnabled = preferences.backgroundWifiMonitorEnabled,
                isBackgroundMonitorRunning = WifiMonitorService.isRunning.value,
                isIgnoringBatteryOptimizations = BackgroundMonitorHelper.isIgnoringBatteryOptimizations(app),
                hasNotificationPermission = BackgroundMonitorHelper.hasNotificationPermission(app),
                oemLabel = BackgroundMonitorHelper.detectOemLabel(),
                autoConfigEnabled = preferences.autoConfigEnabled,
                notificationDisplayConfig = preferences.notificationDisplayConfig,
                themeMode = preferences.themeMode,
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        preferences.themeMode = mode
        ephemeral.update { it.copy(themeMode = mode) }
    }

    fun setAutoConfigEnabled(enabled: Boolean) {
        val app = getApplication<Application>()
        preferences.autoConfigEnabled = enabled
        ephemeral.update { it.copy(autoConfigEnabled = enabled) }
        if (enabled) {
            WifiMonitorService.requestReevaluate(app)
            if (ephemeral.value.rootStatus == RootStatus.GRANTED) {
                refreshNetwork(useRoot = true, fetchPublicIp = false, allowWifiAutomation = true)
            }
            _toastMessage.tryEmit("已开启自动配置")
        } else {
            WifiMonitorService.refreshNotification(app)
            _toastMessage.tryEmit("已暂停自动配置（仅保留监测与手动切换）")
        }
    }

    fun updateNotificationDisplayConfig(config: NotificationDisplayConfig) {
        val app = getApplication<Application>()
        preferences.notificationDisplayConfig = config
        ephemeral.update { it.copy(notificationDisplayConfig = config) }
        WifiMonitorService.refreshNotification(app)
    }

    fun setBackgroundWifiMonitorEnabled(enabled: Boolean) {
        val app = getApplication<Application>()
        preferences.backgroundWifiMonitorEnabled = enabled
        ephemeral.update { it.copy(backgroundWifiMonitorEnabled = enabled) }
        if (enabled) {
            val started = WifiMonitorService.start(app)
            if (started) {
                _toastMessage.tryEmit("已开启后台 Wi-Fi 监测服务")
            } else {
                preferences.backgroundWifiMonitorEnabled = false
                ephemeral.update { it.copy(backgroundWifiMonitorEnabled = false) }
                _toastMessage.tryEmit("后台监测服务启动失败，请检查系统通知与后台运行权限")
            }
            refreshBackgroundStatus()
        } else {
            WifiMonitorService.stop(app)
            ephemeral.update { it.copy(isBackgroundMonitorRunning = false) }
            _toastMessage.tryEmit("已关闭后台 Wi-Fi 监测服务")
        }
    }

    fun selectTab(tab: AppTab) {
        ephemeral.update { it.copy(currentTab = tab) }
    }

    fun setAutoApplyOnBoot(enabled: Boolean) {
        if (enabled) {
            if (ephemeral.value.rootStatus != RootStatus.GRANTED) {
                ephemeral.update { it.copy(showNoRootDialog = true) }
                return
            }
            preferences.autoApplyOnBoot = true
            ephemeral.update { it.copy(autoApplyOnBoot = true) }
            viewModelScope.launch {
                val ok = installOrUpdateBootScript(emitToast = true)
                if (!ok) {
                    preferences.autoApplyOnBoot = false
                    ephemeral.update { it.copy(autoApplyOnBoot = false) }
                }
            }
        } else {
            preferences.autoApplyOnBoot = false
            ephemeral.update { it.copy(autoApplyOnBoot = false) }
            if (ephemeral.value.rootStatus == RootStatus.GRANTED) {
                viewModelScope.launch {
                    removeBootScript(emitToast = true)
                }
            } else {
                ephemeral.update { it.copy(isBootScriptInstalled = false) }
                _toastMessage.tryEmit("已关闭 service.d 开机拉起后台")
            }
        }
    }

    fun setBootDelaySeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            AppPreferences.MIN_DELAY_SECONDS,
            AppPreferences.MAX_DELAY_SECONDS,
        )
        preferences.bootDelaySeconds = clamped
        ephemeral.update { it.copy(bootDelaySeconds = clamped) }
        if (ephemeral.value.autoApplyOnBoot &&
            ephemeral.value.rootStatus == RootStatus.GRANTED
        ) {
            viewModelScope.launch {
                installOrUpdateBootScript(emitToast = true)
            }
        }
    }

    fun previewBootScript() {
        val app = getApplication<Application>()
        val result = GatewayCommandBuilder.buildServiceDBootScript(
            packageName = app.packageName,
            serviceClassName = WifiMonitorService::class.java.name,
            startAction = WifiMonitorService.ACTION_START,
            delaySeconds = ephemeral.value.bootDelaySeconds,
        )
        if (result.isSuccess) {
            ephemeral.update {
                it.copy(
                    scriptPreview = ScriptPreviewState(
                        title = "开机拉起脚本 · ${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}",
                        script = result.getOrThrow(),
                    ),
                )
            }
        } else {
            _toastMessage.tryEmit(result.exceptionOrNull()?.message ?: "开机脚本生成失败")
        }
    }

    fun viewBootLog() {
        if (ephemeral.value.rootStatus != RootStatus.GRANTED) {
            ephemeral.update { it.copy(showNoRootDialog = true) }
            return
        }
        viewModelScope.launch {
            val result = rootShell.execute(
                GatewayCommandBuilder.buildReadServiceDLogScript(),
                timeoutSeconds = 10,
            )
            val content = buildString {
                if (result.stdout.isNotBlank()) append(result.stdout)
                if (result.stderr.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append("[STDERR]\n").append(result.stderr)
                }
                if (isBlank()) append("暂无输出（退出码 ${result.exitCode}）")
            }
            ephemeral.update {
                it.copy(
                    scriptPreview = ScriptPreviewState(
                        title = "开机执行日志 · ${GatewayCommandBuilder.SERVICE_D_LOG_PATH}",
                        script = content,
                    ),
                )
            }
        }
    }

    private suspend fun checkBootScriptStatus() {
        val result = rootShell.execute(
            GatewayCommandBuilder.buildCheckServiceDScript(),
            timeoutSeconds = 8,
        )
        val installed = result.isSuccess && result.stdout.lineSequence().any { it.trim() == "INSTALLED" }
        ephemeral.update { it.copy(isBootScriptInstalled = installed) }
    }

    private fun resolveTargetInterface(profile: GatewayProfile): String {
        if (GatewayCommandBuilder.isAutoInterface(profile.interfaceName)) {
            return uiState.value.activeSnapshot.interfaceName
        }
        val selected = IpValidator.parseInterfaceList(profile.interfaceName)
        if (selected.isEmpty()) return uiState.value.activeSnapshot.interfaceName
        val currentActive = uiState.value.activeSnapshot.interfaceName
        return if (selected.contains(currentActive)) {
            currentActive
        } else {
            selected.firstOrNull { name ->
                uiState.value.interfaces.any { it.interfaceName == name && it.isUp }
            } ?: selected.first()
        }
    }

    private suspend fun installOrUpdateBootScript(emitToast: Boolean): Boolean {
        val app = getApplication<Application>()
        val bootScriptResult = GatewayCommandBuilder.buildServiceDBootScript(
            packageName = app.packageName,
            serviceClassName = WifiMonitorService::class.java.name,
            startAction = WifiMonitorService.ACTION_START,
            delaySeconds = ephemeral.value.bootDelaySeconds,
        )
        if (bootScriptResult.isFailure) {
            if (emitToast) {
                _toastMessage.tryEmit(bootScriptResult.exceptionOrNull()?.message ?: "开机脚本生成失败")
            }
            return false
        }
        val installResult = GatewayCommandBuilder.buildInstallServiceDScript(bootScriptResult.getOrThrow())
        if (installResult.isFailure) {
            if (emitToast) {
                _toastMessage.tryEmit(installResult.exceptionOrNull()?.message ?: "安装脚本生成失败")
            }
            return false
        }
        ephemeral.update { it.copy(isUpdatingBootScript = true) }
        val shellResult = rootShell.execute(installResult.getOrThrow(), timeoutSeconds = 12)
        repository.recordExecutionLog(
            profileName = "写入开机拉起后台脚本",
            interfaceName = "service.d",
            result = shellResult,
        )
        val ok = shellResult.isSuccess
        ephemeral.update {
            it.copy(
                isUpdatingBootScript = false,
                isBootScriptInstalled = if (ok) true else it.isBootScriptInstalled,
            )
        }
        if (emitToast) {
            _toastMessage.tryEmit(
                if (ok) "已写入 ${GatewayCommandBuilder.SERVICE_D_SCRIPT_PATH}"
                else "写入开机脚本失败（退出码 ${shellResult.exitCode}），请在日志查看",
            )
        }
        return ok
    }

    private suspend fun removeBootScript(emitToast: Boolean) {
        ephemeral.update { it.copy(isUpdatingBootScript = true) }
        val shellResult = rootShell.execute(
            GatewayCommandBuilder.buildRemoveServiceDScript(),
            timeoutSeconds = 10,
        )
        repository.recordExecutionLog(
            profileName = "移除开机脚本",
            interfaceName = uiState.value.selectedInterfaceName,
            result = shellResult,
        )
        ephemeral.update {
            it.copy(
                isUpdatingBootScript = false,
                isBootScriptInstalled = if (shellResult.isSuccess) false else it.isBootScriptInstalled,
            )
        }
        if (emitToast) {
            _toastMessage.tryEmit(
                if (shellResult.isSuccess) "已移除 /data/adb/service.d/ 开机脚本"
                else "移除开机脚本失败（退出码 ${shellResult.exitCode}）",
            )
        }
    }

    fun selectInterface(name: String) {
        ephemeral.update { it.copy(selectedInterfaceName = name) }
    }

    fun checkRootAndRefresh() {
        viewModelScope.launch {
            ephemeral.update {
                it.copy(
                    rootStatus = RootStatus.CHECKING,
                    isRefreshingNetwork = true,
                )
            }
            val granted = rootShell.checkRootAccess()
            ephemeral.update {
                it.copy(rootStatus = if (granted) RootStatus.GRANTED else RootStatus.DENIED_OR_MISSING)
            }
            if (granted) {
                launch { checkBootScriptStatus() }
            } else {
                ephemeral.update { it.copy(isBootScriptInstalled = false) }
            }
            refreshNetwork(useRoot = granted, fetchPublicIp = true)
        }
    }

    private fun networkSignature(list: List<InterfaceSnapshot>): String =
        list.joinToString("|") { snap ->
            listOf(
                snap.interfaceName,
                snap.isUp.toString(),
                snap.ipv4Address,
                snap.ipv4Prefix.toString(),
                snap.ipv4Gateway,
                snap.ipv4DnsServers.joinToString(","),
                snap.ipv6Addresses.joinToString(","),
                snap.ipv6Gateway,
                snap.ipv6DnsServers.joinToString(","),
            ).joinToString(";")
        }

    fun refreshNetwork(
        useRoot: Boolean = ephemeral.value.rootStatus == RootStatus.GRANTED,
        fetchPublicIp: Boolean = true,
        allowWifiAutomation: Boolean = true,
    ) {
        networkRefreshJob?.cancel()
        networkRefreshJob = viewModelScope.launch {
            val previousSignature = networkSignature(ephemeral.value.interfaces)
            ephemeral.update { it.copy(isRefreshingNetwork = true) }
            val list = inspector.inspectAllInterfaces(useRootEnrichment = useRoot)
            val wifiIface = list.firstOrNull { NetworkInspector.isLikelyWifiInterface(it.interfaceName) }?.interfaceName
            val detectedSsid = inspector.detectCurrentWifiSsid(
                useRoot = useRoot,
                wifiInterfaceName = wifiIface,
            )
            val previousSsid = ephemeral.value.currentWifiSsid
            val newSignature = networkSignature(list)
            val now = System.currentTimeMillis()
            ephemeral.update { state ->
                val chosen = if (list.any { it.interfaceName == state.selectedInterfaceName }) {
                    state.selectedInterfaceName
                } else {
                    list.firstOrNull()?.interfaceName ?: "wlan0"
                }
                state.copy(
                    interfaces = list,
                    selectedInterfaceName = chosen,
                    isRefreshingNetwork = false,
                    lastNetworkUpdatedAt = now,
                    currentWifiSsid = detectedSsid,
                )
            }
            val changed = previousSignature.isNotEmpty() &&
                (previousSignature != newSignature || previousSsid != detectedSsid)
            if (fetchPublicIp || changed) {
                refreshPublicIps()
            }
            if (allowWifiAutomation && useRoot) {
                evaluateWifiMatchAutomation(detectedSsid, list)
            } else {
                WifiAutomationCoordinator.syncObservedSsid(detectedSsid)
            }
        }
    }

    private suspend fun evaluateWifiMatchAutomation(
        currentSsid: String?,
        interfaces: List<InterfaceSnapshot>,
    ) {
        if (ephemeral.value.rootStatus != RootStatus.GRANTED) return
        if (ephemeral.value.applyingProfileId != null || ephemeral.value.isRestoringDhcp) {
            return
        }
        WifiAutomationCoordinator.evaluate(
            currentSsid = currentSsid,
            interfaces = interfaces,
            preferredInterfaceName = ephemeral.value.selectedInterfaceName,
            profiles = latestProfiles.value,
            rootShell = rootShell,
            repository = repository,
            preferences = preferences,
        )
    }

    private fun resolveTargetInterface(
        profile: GatewayProfile,
        interfaces: List<InterfaceSnapshot>,
    ): String = WifiAutomationCoordinator.resolveTargetInterface(
        profile = profile,
        interfaces = interfaces,
        preferredInterfaceName = ephemeral.value.selectedInterfaceName,
    )

    fun refreshPublicIps() {
        publicIpJob?.cancel()
        publicIpJob = viewModelScope.launch {
            ephemeral.update { it.copy(publicIp = it.publicIp.copy(isFetching = true)) }
            val result = inspector.fetchPublicIps()
            ephemeral.update { it.copy(publicIp = result) }
        }
    }

    fun openNewProfileEditor(fromCurrentNetwork: Boolean = false) {
        val snap = uiState.value.activeSnapshot
        val draft = if (fromCurrentNetwork) {
            GatewayProfile(
                name = "",
                description = "导入自 ${snap.interfaceName}",
                interfaceName = GatewayCommandBuilder.AUTO_INTERFACE,
                keepCurrentIpv4 = snap.ipv4Address.isBlank(),
                ipv4Address = snap.ipv4Address,
                ipv4Prefix = snap.ipv4Prefix,
                ipv4Gateway = snap.ipv4Gateway,
                ipv4Dns = snap.ipv4DnsServers.joinToString(", "),
                ipv6Enabled = snap.ipv6Gateway.isNotBlank() || snap.ipv6DnsServers.isNotEmpty(),
                ipv6Gateway = snap.ipv6Gateway,
                ipv6Dns = snap.ipv6DnsServers.joinToString(", "),
                colorTag = 0,
            )
        } else {
            GatewayProfile(
                name = "",
                interfaceName = GatewayCommandBuilder.AUTO_INTERFACE,
                keepCurrentIpv4 = true,
                ipv4Prefix = 24,
                ipv6Enabled = false,
                colorTag = 0,
            )
        }
        ephemeral.update { it.copy(editingProfile = draft) }
    }

    fun openEditProfileEditor(profile: GatewayProfile) {
        ephemeral.update { it.copy(editingProfile = profile) }
    }

    fun closeEditor() {
        ephemeral.update { it.copy(editingProfile = null) }
    }

    fun saveProfile(profile: GatewayProfile) {
        viewModelScope.launch {
            repository.saveProfile(profile)
            ephemeral.update { it.copy(editingProfile = null) }
            _toastMessage.tryEmit("配置方案已保存")
            if (profile.wifiSsidMatchEnabled && ephemeral.value.rootStatus == RootStatus.GRANTED) {
                delay(150)
                refreshNetwork(useRoot = true, fetchPublicIp = false, allowWifiAutomation = true)
            }
        }
    }

    fun duplicateProfile(profile: GatewayProfile) {
        viewModelScope.launch {
            repository.duplicateProfile(profile)
            _toastMessage.tryEmit("已复制配置方案")
        }
    }

    fun requestDeleteProfile(profile: GatewayProfile) {
        ephemeral.update { it.copy(pendingDeleteProfile = profile) }
    }

    fun dismissDeleteDialog() {
        ephemeral.update { it.copy(pendingDeleteProfile = null) }
    }

    fun confirmDeleteProfile() {
        val target = ephemeral.value.pendingDeleteProfile ?: return
        ephemeral.update { it.copy(pendingDeleteProfile = null) }
        viewModelScope.launch {
            repository.deleteProfile(target.id)
            _toastMessage.tryEmit("已删除配置方案")
        }
    }

    fun previewProfileScript(profile: GatewayProfile) {
        val selectedIfaces = IpValidator.parseInterfaceList(profile.interfaceName)
        val isAuto = GatewayCommandBuilder.isAutoInterface(profile.interfaceName)
        val isMulti = !isAuto && selectedIfaces.size > 1
        val targetIface = resolveTargetInterface(profile)
        val snap = uiState.value.interfaces.firstOrNull { it.interfaceName == targetIface }
        val result = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = if (isMulti) null else snap?.netId,
            existingIpv4Dns = snap?.ipv4DnsServers.orEmpty(),
            existingIpv6Dns = snap?.ipv6DnsServers.orEmpty(),
            overrideInterfaceName = null,
        )
        if (result.isSuccess) {
            val suffix = when {
                isAuto -> "（自动网卡）"
                isMulti -> "（多网卡 ${selectedIfaces.size}）"
                else -> ""
            }
            ephemeral.update {
                it.copy(
                    scriptPreview = ScriptPreviewState(
                        title = "脚本预览 · ${profile.name.ifBlank { "未命名方案" }}$suffix",
                        script = result.getOrThrow(),
                    ),
                )
            }
        } else {
            _toastMessage.tryEmit(result.exceptionOrNull()?.message ?: "脚本生成失败")
        }
    }

    fun previewDhcpScript() {
        val iface = uiState.value.selectedInterfaceName
        val result = GatewayCommandBuilder.buildRestoreDhcpScript(iface)
        if (result.isSuccess) {
            ephemeral.update {
                it.copy(
                    scriptPreview = ScriptPreviewState(
                        title = "恢复 DHCP 脚本 · $iface",
                        script = result.getOrThrow(),
                    ),
                )
            }
        } else {
            _toastMessage.tryEmit(result.exceptionOrNull()?.message ?: "脚本生成失败")
        }
    }

    fun dismissScriptPreview() {
        ephemeral.update { it.copy(scriptPreview = null) }
    }

    fun dismissNoRootDialog() {
        ephemeral.update { it.copy(showNoRootDialog = false) }
    }

    fun requestRestoreDhcp() {
        ephemeral.update { it.copy(showDhcpConfirmDialog = true) }
    }

    fun dismissDhcpDialog() {
        ephemeral.update { it.copy(showDhcpConfirmDialog = false) }
    }

    fun applyProfile(profile: GatewayProfile) {
        val selectedIfaces = IpValidator.parseInterfaceList(profile.interfaceName)
        val isAuto = GatewayCommandBuilder.isAutoInterface(profile.interfaceName)
        val isMulti = !isAuto && selectedIfaces.size > 1
        val targetIface = resolveTargetInterface(profile)
        val snap = uiState.value.interfaces.firstOrNull { it.interfaceName == targetIface }
        val scriptCheck = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = if (isMulti) null else snap?.netId,
            existingIpv4Dns = snap?.ipv4DnsServers.orEmpty(),
            existingIpv6Dns = snap?.ipv6DnsServers.orEmpty(),
            overrideInterfaceName = if (isAuto) targetIface else null,
        )
        if (scriptCheck.isFailure) {
            _toastMessage.tryEmit(scriptCheck.exceptionOrNull()?.message ?: "配置校验未通过")
            return
        }

        if (ephemeral.value.rootStatus != RootStatus.GRANTED) {
            ephemeral.update { it.copy(showNoRootDialog = true) }
            return
        }

        viewModelScope.launch {
            val wifiIface = ephemeral.value.interfaces
                .firstOrNull { NetworkInspector.isLikelyWifiInterface(it.interfaceName) }?.interfaceName
            val liveSsid = if (profile.wifiSsidMatchEnabled) {
                val ssid = inspector.detectCurrentWifiSsid(
                    useRoot = true,
                    wifiInterfaceName = wifiIface,
                )
                ephemeral.update { it.copy(currentWifiSsid = ssid) }
                if (!IpValidator.matchesWifiSsid(profile, ssid)) {
                    _toastMessage.tryEmit(
                        "当前 Wi-Fi（${ssid ?: "未连接"}）未匹配方案限定名称（${profile.matchedWifiSsids}），已跳过应用",
                    )
                    return@launch
                }
                ssid
            } else {
                ephemeral.value.currentWifiSsid
            }
            executeApplyProfile(
                profile = profile,
                interfacesOverride = ephemeral.value.interfaces,
                matchedSsid = liveSsid,
            )
        }
    }

    private suspend fun executeApplyProfile(
        profile: GatewayProfile,
        interfacesOverride: List<InterfaceSnapshot>,
        matchedSsid: String?,
    ) {
        val selectedIfaces = IpValidator.parseInterfaceList(profile.interfaceName)
        val isAuto = GatewayCommandBuilder.isAutoInterface(profile.interfaceName)
        val isMulti = !isAuto && selectedIfaces.size > 1
        val targetIface = resolveTargetInterface(profile, interfacesOverride)
        val snap = interfacesOverride.firstOrNull { it.interfaceName == targetIface }
        val scriptResult = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = if (isMulti) null else snap?.netId,
            existingIpv4Dns = snap?.ipv4DnsServers.orEmpty(),
            existingIpv6Dns = snap?.ipv6DnsServers.orEmpty(),
            overrideInterfaceName = if (isAuto) targetIface else null,
        )
        if (scriptResult.isFailure) {
            _toastMessage.tryEmit(scriptResult.exceptionOrNull()?.message ?: "配置校验未通过")
            return
        }
        val script = scriptResult.getOrThrow()

        ephemeral.update { it.copy(applyingProfileId = profile.id) }
        try {
            val result = rootShell.execute(script, timeoutSeconds = 25)
            repository.recordExecutionLog(
                profileName = profile.name,
                interfaceName = if (isMulti) selectedIfaces.joinToString(", ") else targetIface,
                result = result,
            )
            if (result.isSuccess) {
                repository.markApplied(profile.id)
                WifiAutomationCoordinator.markAppliedManually(matchedSsid)
                ephemeral.update { it.copy(selectedInterfaceName = targetIface) }
                _toastMessage.tryEmit("已切换至：${profile.name}（${result.durationMs} ms）")
                delay(400)
                refreshNetwork(useRoot = true, fetchPublicIp = true, allowWifiAutomation = false)
            } else {
                _toastMessage.tryEmit("切换失败（退出码 ${result.exitCode}），请在日志中查看详情")
            }
        } finally {
            ephemeral.update { it.copy(applyingProfileId = null) }
        }
    }

    fun confirmRestoreDhcp() {
        val iface = uiState.value.selectedInterfaceName
        ephemeral.update { it.copy(showDhcpConfirmDialog = false) }

        val scriptResult = GatewayCommandBuilder.buildRestoreDhcpScript(iface)
        if (scriptResult.isFailure) {
            _toastMessage.tryEmit(scriptResult.exceptionOrNull()?.message ?: "接口名称无效")
            return
        }
        val script = scriptResult.getOrThrow()

        if (ephemeral.value.rootStatus != RootStatus.GRANTED) {
            ephemeral.update { it.copy(showNoRootDialog = true) }
            return
        }

        viewModelScope.launch {
            ephemeral.update { it.copy(isRestoringDhcp = true) }
            val result = rootShell.execute(script, timeoutSeconds = 20)
            repository.recordExecutionLog(
                profileName = "恢复 DHCP 自动获取",
                interfaceName = iface,
                result = result,
            )
            if (result.isSuccess) {
                WifiAutomationCoordinator.markManualDhcpRestored(ephemeral.value.currentWifiSsid)
                repository.clearAppliedFlags()
                _toastMessage.tryEmit("已触发 $iface 恢复 DHCP")
                delay(1500)
                refreshNetwork(useRoot = true, fetchPublicIp = true, allowWifiAutomation = false)
            } else {
                _toastMessage.tryEmit("恢复 DHCP 失败（退出码 ${result.exitCode}）")
            }
            ephemeral.update { it.copy(isRestoringDhcp = false) }
        }
    }

    fun testGatewayConnectivity(target: String) {
        viewModelScope.launch {
            ephemeral.update { it.copy(isPinging = true, pingResult = null) }
            val hasRoot = ephemeral.value.rootStatus == RootStatus.GRANTED
            val res = inspector.testConnectivity(
                target = target,
                hasRoot = hasRoot,
                interfaceName = uiState.value.activeSnapshot.interfaceName,
            )
            ephemeral.update { it.copy(isPinging = false, pingResult = res) }
        }
    }

    fun runNslookup(domain: String, dnsServer: String) {
        viewModelScope.launch {
            ephemeral.update { it.copy(isRunningNslookup = true, nslookupResult = null) }
            val hasRoot = ephemeral.value.rootStatus == RootStatus.GRANTED
            val res = inspector.runNslookup(domain, dnsServer, hasRoot)
            ephemeral.update { it.copy(isRunningNslookup = false, nslookupResult = res) }
        }
    }

    fun runTraceroute(
        target: String,
        maxHops: Int = 15,
        ipMode: TracerouteIpMode = TracerouteIpMode.AUTO,
    ) {
        viewModelScope.launch {
            ephemeral.update { it.copy(isRunningTraceroute = true, tracerouteResult = null) }
            val hasRoot = ephemeral.value.rootStatus == RootStatus.GRANTED
            val res = inspector.runTraceroute(
                target = target,
                maxHops = maxHops,
                ipMode = ipMode,
                hasRoot = hasRoot,
                interfaceName = uiState.value.activeSnapshot.interfaceName,
            )
            ephemeral.update { it.copy(isRunningTraceroute = false, tracerouteResult = res) }
        }
    }

    fun dumpSystemRoutes() {
        val iface = uiState.value.selectedInterfaceName
        val script = GatewayCommandBuilder.buildRouteDumpScript(iface)
        viewModelScope.launch {
            ephemeral.update { it.copy(isDumpingRoutes = true) }
            val result = if (ephemeral.value.rootStatus == RootStatus.GRANTED) {
                rootShell.execute(script, timeoutSeconds = 10)
            } else {
                rootShell.executeUnprivileged(listOf("sh", "-c", script), timeoutSeconds = 8)
            }
            val combined = buildString {
                if (result.stdout.isNotBlank()) append(result.stdout)
                if (result.stderr.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append("[STDERR]\n").append(result.stderr)
                }
                if (isBlank()) append("（无输出，退出码 ${result.exitCode}）")
            }
            ephemeral.update { it.copy(isDumpingRoutes = false, routeDumpText = combined) }
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            repository.clearLogs()
            _toastMessage.tryEmit("日志已清空")
        }
    }
}

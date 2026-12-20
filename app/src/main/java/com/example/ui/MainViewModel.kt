package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.GatewayCommandBuilder
import com.example.core.GatewayProfile
import com.example.core.InterfaceSnapshot
import com.example.core.NetworkInspector
import com.example.core.PingResult
import com.example.core.RootShell
import com.example.core.RootStatus
import com.example.data.AppDatabase
import com.example.data.AppPreferences
import com.example.data.ExecutionLogEntity
import com.example.data.GatewayRepository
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
    val isDumpingRoutes: Boolean = false,
    val routeDumpText: String = "",
    val autoApplyOnBoot: Boolean = false,
    val bootDelaySeconds: Int = AppPreferences.DEFAULT_DELAY_SECONDS,
) {
    val activeSnapshot: InterfaceSnapshot
        get() = interfaces.firstOrNull { it.interfaceName == selectedInterfaceName }
            ?: interfaces.firstOrNull()
            ?: InterfaceSnapshot(interfaceName = selectedInterfaceName)

    val lastAppliedProfile: GatewayProfile?
        get() = profiles.firstOrNull { it.isLastApplied }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val rootShell = RootShell()
    private val inspector = NetworkInspector(application, rootShell)
    private val preferences = AppPreferences(application)
    private val db = AppDatabase.getInstance(application)
    private val repository = GatewayRepository(db.gatewayProfileDao(), db.executionLogDao())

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
        val isDumpingRoutes: Boolean = false,
        val routeDumpText: String = "",
        val autoApplyOnBoot: Boolean = false,
        val bootDelaySeconds: Int = AppPreferences.DEFAULT_DELAY_SECONDS,
    )

    private val ephemeral = MutableStateFlow(
        EphemeralState(
            autoApplyOnBoot = preferences.autoApplyOnBoot,
            bootDelaySeconds = preferences.bootDelaySeconds,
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
            isDumpingRoutes = e.isDumpingRoutes,
            routeDumpText = e.routeDumpText,
            autoApplyOnBoot = e.autoApplyOnBoot,
            bootDelaySeconds = e.bootDelaySeconds,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = MainUiState(),
    )

    init {
        viewModelScope.launch {
            refreshNetwork(useRoot = false)
            checkRootAndRefresh()
        }
    }

    fun selectTab(tab: AppTab) {
        ephemeral.update { it.copy(currentTab = tab) }
    }

    fun setAutoApplyOnBoot(enabled: Boolean) {
        preferences.autoApplyOnBoot = enabled
        ephemeral.update { it.copy(autoApplyOnBoot = enabled) }
        _toastMessage.tryEmit(
            if (enabled) "已开启开机自动应用上次方案" else "已关闭开机自动应用",
        )
    }

    fun setBootDelaySeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            AppPreferences.MIN_DELAY_SECONDS,
            AppPreferences.MAX_DELAY_SECONDS,
        )
        preferences.bootDelaySeconds = clamped
        ephemeral.update { it.copy(bootDelaySeconds = clamped) }
    }

    fun selectInterface(name: String) {
        ephemeral.update { it.copy(selectedInterfaceName = name) }
    }

    fun checkRootAndRefresh() {
        viewModelScope.launch {
            ephemeral.update { it.copy(rootStatus = RootStatus.CHECKING) }
            val granted = rootShell.checkRootAccess()
            ephemeral.update {
                it.copy(rootStatus = if (granted) RootStatus.GRANTED else RootStatus.DENIED_OR_MISSING)
            }
            refreshNetwork(useRoot = granted)
        }
    }

    fun refreshNetwork(useRoot: Boolean = ephemeral.value.rootStatus == RootStatus.GRANTED) {
        viewModelScope.launch {
            ephemeral.update { it.copy(isRefreshingNetwork = true) }
            val list = inspector.inspectAllInterfaces(useRootEnrichment = useRoot)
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
                )
            }
        }
    }

    fun openNewProfileEditor(fromCurrentNetwork: Boolean = false) {
        val snap = uiState.value.activeSnapshot
        val draft = if (fromCurrentNetwork) {
            GatewayProfile(
                name = "",
                description = "导入自 ${snap.interfaceName}",
                interfaceName = snap.interfaceName,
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
                interfaceName = snap.interfaceName,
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
        val snap = uiState.value.interfaces.firstOrNull { it.interfaceName == profile.interfaceName }
        val result = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = snap?.netId,
            existingIpv4Dns = snap?.ipv4DnsServers.orEmpty(),
            existingIpv6Dns = snap?.ipv6DnsServers.orEmpty(),
        )
        if (result.isSuccess) {
            ephemeral.update {
                it.copy(
                    scriptPreview = ScriptPreviewState(
                        title = "脚本预览 · ${profile.name.ifBlank { "未命名方案" }}",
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
        val snap = uiState.value.interfaces.firstOrNull { it.interfaceName == profile.interfaceName }
        val scriptResult = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = snap?.netId,
            existingIpv4Dns = snap?.ipv4DnsServers.orEmpty(),
            existingIpv6Dns = snap?.ipv6DnsServers.orEmpty(),
        )
        if (scriptResult.isFailure) {
            _toastMessage.tryEmit(scriptResult.exceptionOrNull()?.message ?: "配置校验未通过")
            return
        }
        val script = scriptResult.getOrThrow()

        if (ephemeral.value.rootStatus != RootStatus.GRANTED) {
            ephemeral.update { it.copy(showNoRootDialog = true) }
            return
        }

        viewModelScope.launch {
            ephemeral.update { it.copy(applyingProfileId = profile.id) }
            val result = rootShell.execute(script, timeoutSeconds = 20)
            repository.recordExecutionLog(
                profileName = profile.name,
                interfaceName = profile.interfaceName,
                result = result,
            )
            if (result.isSuccess) {
                repository.markApplied(profile.id)
                ephemeral.update { it.copy(selectedInterfaceName = profile.interfaceName) }
                _toastMessage.tryEmit("已切换至：${profile.name}（${result.durationMs} ms）")
                delay(400)
                refreshNetwork(useRoot = true)
            } else {
                _toastMessage.tryEmit("切换失败（退出码 ${result.exitCode}），请在日志中查看详情")
            }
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
                repository.clearAppliedFlags()
                _toastMessage.tryEmit("已触发 $iface 恢复 DHCP")
                delay(1500)
                refreshNetwork(useRoot = true)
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
            val res = inspector.testConnectivity(target, hasRoot)
            ephemeral.update { it.copy(isPinging = false, pingResult = res) }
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

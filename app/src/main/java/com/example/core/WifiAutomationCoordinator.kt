package com.example.core

import com.example.data.AppPreferences
import com.example.data.GatewayRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface WifiAutomationEvent {
    data class Toast(val message: String) : WifiAutomationEvent
    data class Applied(val profileId: Long, val targetInterface: String, val ssid: String?) : WifiAutomationEvent
    data class AutoRestoredDhcp(val interfaceName: String) : WifiAutomationEvent
}

/**
 * Shared, mutex-guarded state machine for Wi-Fi SSID matching and disconnect auto-DHCP restore.
 * Shared between `MainViewModel` and `WifiMonitorService` so foreground UI and background service
 * never execute duplicate or racing Root shell actions.
 */
object WifiAutomationCoordinator {

    private const val SWITCH_COOLDOWN_MS = 20_000L
    private const val DISCONNECT_COOLDOWN_MS = 10_000L

    private val mutex = Mutex()
    private var previousWifiSsid: String? = null
    private var lastAutoAppliedSsid: String? = null
    private var suppressedAutoApplySsid: String? = null
    private var lastAutoRestoredAtMs: Long = 0L

    private val _events = MutableSharedFlow<WifiAutomationEvent>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    fun syncObservedSsid(ssid: String?) {
        previousWifiSsid = ssid
    }

    fun markAppliedManually(ssid: String?) {
        suppressedAutoApplySsid = null
        if (ssid != null) {
            lastAutoAppliedSsid = ssid
        }
    }

    fun markManualDhcpRestored(currentSsid: String?) {
        suppressedAutoApplySsid = currentSsid
        lastAutoAppliedSsid = null
    }

    fun resolveTargetInterface(
        profile: GatewayProfile,
        interfaces: List<InterfaceSnapshot>,
        preferredInterfaceName: String,
    ): String {
        val fallback = interfaces.firstOrNull { it.interfaceName == preferredInterfaceName }?.interfaceName
            ?: interfaces.firstOrNull()?.interfaceName
            ?: preferredInterfaceName
        if (GatewayCommandBuilder.isAutoInterface(profile.interfaceName)) {
            return fallback
        }
        val selected = IpValidator.parseInterfaceList(profile.interfaceName)
        if (selected.isEmpty()) return fallback
        return if (selected.contains(fallback)) {
            fallback
        } else {
            selected.firstOrNull { name -> interfaces.any { it.interfaceName == name && it.isUp } }
                ?: selected.first()
        }
    }

    suspend fun evaluate(
        currentSsid: String?,
        interfaces: List<InterfaceSnapshot>,
        preferredInterfaceName: String,
        profiles: List<GatewayProfile>,
        rootShell: RootShell,
        repository: GatewayRepository,
        preferences: AppPreferences,
    ) {
        if (!mutex.tryLock()) return
        try {
            val prevSsid = previousWifiSsid
            previousWifiSsid = currentSsid

            if (currentSsid != suppressedAutoApplySsid) {
                suppressedAutoApplySsid = null
            }
            if (currentSsid != lastAutoAppliedSsid) {
                lastAutoAppliedSsid = null
            }

            val lastApplied = profiles.firstOrNull { it.isLastApplied }

            if (currentSsid != null) {
                val matchedProfile = profiles.firstOrNull {
                    it.wifiSsidMatchEnabled && IpValidator.matchesWifiSsid(it, currentSsid)
                }
                if (matchedProfile != null) {
                    if (suppressedAutoApplySsid == currentSsid) return
                    if (lastApplied?.id == matchedProfile.id) {
                        lastAutoAppliedSsid = currentSsid
                        return
                    }
                    applyMatchedProfile(
                        profile = matchedProfile,
                        matchedSsid = currentSsid,
                        interfaces = interfaces,
                        preferredInterfaceName = preferredInterfaceName,
                        rootShell = rootShell,
                        repository = repository,
                        preferences = preferences,
                    )
                    return
                }

                // Switched to an unmatched Wi-Fi: renew DHCP if previously applied profile requests it
                if (lastApplied != null &&
                    lastApplied.wifiSsidMatchEnabled &&
                    lastApplied.autoRestoreDhcpOnDisconnect &&
                    System.currentTimeMillis() - lastAutoRestoredAtMs >= SWITCH_COOLDOWN_MS
                ) {
                    val targetIface = resolveTargetInterface(lastApplied, interfaces, preferredInterfaceName)
                    restoreDhcpAuto(
                        profile = lastApplied,
                        interfaceName = targetIface,
                        reconnectWifi = true,
                        reasonLabel = "切换 Wi-Fi 自动恢复 DHCP（${prevSsid ?: "原 Wi-Fi"} → $currentSsid）",
                        rootShell = rootShell,
                        repository = repository,
                    )
                }
            } else {
                // Disconnected from Wi-Fi: clean NAT/override rules without forcibly re-enabling Wi-Fi
                if (lastApplied != null &&
                    lastApplied.wifiSsidMatchEnabled &&
                    lastApplied.autoRestoreDhcpOnDisconnect &&
                    System.currentTimeMillis() - lastAutoRestoredAtMs >= DISCONNECT_COOLDOWN_MS
                ) {
                    val targetIface = resolveTargetInterface(lastApplied, interfaces, preferredInterfaceName)
                    restoreDhcpAuto(
                        profile = lastApplied,
                        interfaceName = targetIface,
                        reconnectWifi = false,
                        reasonLabel = "Wi-Fi 断连自动恢复 DHCP（${prevSsid ?: "已断开"}）",
                        rootShell = rootShell,
                        repository = repository,
                    )
                }
            }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun applyMatchedProfile(
        profile: GatewayProfile,
        matchedSsid: String,
        interfaces: List<InterfaceSnapshot>,
        preferredInterfaceName: String,
        rootShell: RootShell,
        repository: GatewayRepository,
        preferences: AppPreferences,
    ) {
        val selectedIfaces = IpValidator.parseInterfaceList(profile.interfaceName)
        val isAuto = GatewayCommandBuilder.isAutoInterface(profile.interfaceName)
        val isMulti = !isAuto && selectedIfaces.size > 1
        val targetIface = resolveTargetInterface(profile, interfaces, preferredInterfaceName)
        val snap = interfaces.firstOrNull { it.interfaceName == targetIface }
        val scriptResult = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = if (isMulti) null else snap?.netId,
            existingIpv4Dns = snap?.ipv4DnsServers.orEmpty(),
            existingIpv6Dns = snap?.ipv6DnsServers.orEmpty(),
            overrideInterfaceName = if (isAuto) targetIface else null,
        )
        if (scriptResult.isFailure) return

        val result = rootShell.execute(scriptResult.getOrThrow(), timeoutSeconds = 25)
        repository.recordExecutionLog(
            profileName = "Wi-Fi 匹配自动应用 · ${profile.name} ($matchedSsid)",
            interfaceName = if (isMulti) selectedIfaces.joinToString(", ") else targetIface,
            result = result,
        )
        if (result.isSuccess) {
            repository.markApplied(profile.id)
            lastAutoAppliedSsid = matchedSsid
            if (preferences.autoApplyOnBoot) {
                GatewayCommandBuilder.buildServiceDBootScript(
                    profile = profile,
                    delaySeconds = preferences.bootDelaySeconds,
                    existingIpv4Dns = snap?.ipv4DnsServers.orEmpty(),
                    existingIpv6Dns = snap?.ipv6DnsServers.orEmpty(),
                ).getOrNull()?.let { bootScript ->
                    GatewayCommandBuilder.buildInstallServiceDScript(bootScript).getOrNull()?.let { install ->
                        rootShell.execute(install, timeoutSeconds = 12)
                    }
                }
            }
            _events.tryEmit(WifiAutomationEvent.Applied(profile.id, targetIface, matchedSsid))
            _events.tryEmit(WifiAutomationEvent.Toast("匹配 Wi-Fi「$matchedSsid」已自动切换至：${profile.name}"))
        } else {
            _events.tryEmit(WifiAutomationEvent.Toast("自动切换失败（退出码 ${result.exitCode}），请在日志中查看详情"))
        }
    }

    private suspend fun restoreDhcpAuto(
        profile: GatewayProfile,
        interfaceName: String,
        reconnectWifi: Boolean,
        reasonLabel: String,
        rootShell: RootShell,
        repository: GatewayRepository,
    ) {
        val scriptResult = GatewayCommandBuilder.buildAutoRestoreDhcpScript(
            interfaceName = interfaceName,
            reconnectWifi = reconnectWifi,
        )
        if (scriptResult.isFailure) return

        lastAutoRestoredAtMs = System.currentTimeMillis()
        lastAutoAppliedSsid = null
        val result = rootShell.execute(scriptResult.getOrThrow(), timeoutSeconds = 20)
        repository.recordExecutionLog(
            profileName = reasonLabel,
            interfaceName = interfaceName,
            result = result,
        )
        if (result.isSuccess) {
            repository.clearAppliedFlags()
            _events.tryEmit(WifiAutomationEvent.AutoRestoredDhcp(interfaceName))
            _events.tryEmit(WifiAutomationEvent.Toast("$reasonLabel（${profile.name}）"))
        } else {
            _events.tryEmit(WifiAutomationEvent.Toast("自动恢复 DHCP 失败（退出码 ${result.exitCode}），请查看日志"))
        }
    }
}

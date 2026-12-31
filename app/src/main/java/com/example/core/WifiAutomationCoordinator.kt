package com.example.core

import android.content.Context
import com.example.R
import com.example.data.AppPreferences
import com.example.data.GatewayRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex

sealed interface WifiAutomationEvent {
    data class Toast(val message: String) : WifiAutomationEvent
    data class Applied(val profileId: Long, val targetInterface: String, val ssid: String?) : WifiAutomationEvent
    data class AutoRestoredDhcp(val interfaceName: String) : WifiAutomationEvent
    data class VpnStateChanged(val savedVpn: SavedVpnState?) : WifiAutomationEvent
}

enum class WifiEvaluateOutcome {
    IDLE,
    APPLIED,
    ALREADY_ACTIVE,
    RESTORED_DHCP,
    PENDING_NETWORK,
    SKIPPED_COOLDOWN,
    PAUSED_RANDOM_MAC,
    FAILED,
}

/**
 * Shared, mutex-guarded state machine for Wi-Fi SSID matching and disconnect auto-DHCP restore.
 * Shared between `MainViewModel` and `WifiMonitorService` so foreground UI and background service
 * never execute duplicate or racing Root shell actions.
 *
 * Importantly, auto-apply decisions verify **live kernel/network state** via [isProfileActiveOnSnapshot]
 * rather than trusting Room's persisted `isLastApplied` flag alone — because Android resets runtime
 * routes and `iptables GWSW_DNS` rules on every reboot while `isLastApplied` remains `true` in DB.
 */
object WifiAutomationCoordinator {

    private const val SWITCH_COOLDOWN_MS = 20_000L
    private const val DISCONNECT_COOLDOWN_MS = 10_000L
    private const val APPLY_RETRY_COOLDOWN_MS = 15_000L
    private const val VPN_RESTORE_COOLDOWN_MS = 10_000L

    private val mutex = Mutex()
    private var previousWifiSsid: String? = null
    private var lastAutoAppliedSsid: String? = null
    private var suppressedAutoApplySsid: String? = null
    private var lastAutoRestoredAtMs: Long = 0L
    private var lastVpnRestoredAtMs: Long = 0L
    private var lastAutoApplyAttemptSsid: String? = null
    private var lastAutoApplyAttemptProfileId: Long? = null
    private var lastAutoApplyAttemptAtMs: Long = 0L
    private var lastRandomMacWarnedSsid: String? = null

    private val _events = MutableSharedFlow<WifiAutomationEvent>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    fun syncObservedSsid(ssid: String?) {
        previousWifiSsid = ssid
    }

    fun markAppliedManually(ssid: String?) {
        suppressedAutoApplySsid = null
        lastAutoApplyAttemptSsid = null
        lastAutoApplyAttemptProfileId = null
        lastAutoApplyAttemptAtMs = 0L
        if (ssid != null) {
            lastAutoAppliedSsid = ssid
        }
    }

    fun markManualDhcpRestored(currentSsid: String?) {
        suppressedAutoApplySsid = currentSsid
        lastAutoAppliedSsid = null
        lastAutoApplyAttemptSsid = null
        lastAutoApplyAttemptProfileId = null
        lastAutoApplyAttemptAtMs = 0L
    }

    /**
     * Checks whether [profile]'s gateway, address (if static), and DNS rules appear to be
     * actively enforced on [snapshot] based on root-enriched kernel/network inspection.
     */
    fun isProfileActiveOnSnapshot(
        profile: GatewayProfile,
        snapshot: InterfaceSnapshot,
        kernelCapabilities: KernelCapabilities? = null,
    ): Boolean {
        if (!snapshot.isUp) return false
        var checkedAny = false

        val expectedV4Gw = profile.ipv4Gateway.trim()
        if (expectedV4Gw.isNotEmpty()) {
            checkedAny = true
            if (snapshot.ipv4Gateway != expectedV4Gw) return false
        }

        val skipV4Dns = kernelCapabilities != null &&
            kernelCapabilities.shouldSkipNdcSetNetDns &&
            kernelCapabilities.shouldSkipIpv4Nat
        val expectedV4Dns = IpValidator.parseDnsList(profile.ipv4Dns)
        if (expectedV4Dns.isNotEmpty() && !skipV4Dns) {
            checkedAny = true
            val actualV4Dns = snapshot.ipv4DnsServers
            val matches = if (snapshot.activeDnsOverrideNote.contains("IPv4 DNS NAT")) {
                actualV4Dns.any { it == expectedV4Dns.first() }
            } else {
                expectedV4Dns.all { exp -> actualV4Dns.any { it == exp } }
            }
            if (!matches) return false
        }

        if (profile.ipv6Enabled && kernelCapabilities?.shouldSkipIpv6 != true) {
            val expectedV6Gw = IpValidator.stripZoneId(profile.ipv6Gateway.trim())
            if (expectedV6Gw.isNotEmpty()) {
                checkedAny = true
                val actualV6Gw = IpValidator.stripZoneId(snapshot.ipv6Gateway.trim())
                if (!actualV6Gw.equals(expectedV6Gw, ignoreCase = true)) return false
            }

            val skipV6Dns = kernelCapabilities != null &&
                kernelCapabilities.shouldSkipNdcSetNetDns &&
                kernelCapabilities.shouldSkipIpv6Nat
            val expectedV6Dns = IpValidator.parseDnsList(profile.ipv6Dns)
                .map { IpValidator.stripZoneId(it).lowercase() }
            if (expectedV6Dns.isNotEmpty() && !skipV6Dns) {
                checkedAny = true
                val actualV6Dns = snapshot.ipv6DnsServers
                    .map { IpValidator.stripZoneId(it).lowercase() }
                val matches = if (snapshot.activeDnsOverrideNote.contains("IPv6 DNS NAT")) {
                    actualV6Dns.any { it == expectedV6Dns.first() }
                } else {
                    expectedV6Dns.all { exp -> actualV6Dns.any { it == exp } }
                }
                if (!matches) return false
            }
        }

        return checkedAny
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

    fun matchesInterface(profile: GatewayProfile, targetInterfaceName: String): Boolean {
        if (GatewayCommandBuilder.isAutoInterface(profile.interfaceName)) return true
        return IpValidator.parseInterfaceList(profile.interfaceName).contains(targetInterfaceName)
    }

    /**
     * Picks the best auto-apply candidate for [currentSsid]:
     * 1. Filters to profiles matching [currentSsid].
     * 2. Prefers profiles whose interface binding covers the active interface (explicit or `auto`).
     * 3. Orders by `lastAppliedAt DESC` (preserved across DHCP restores and switching other Wi-Fi),
     *    then `isLastApplied DESC`, `sortOrder ASC`, and `updatedAt DESC`.
     */
    fun selectBestMatchedProfile(
        profiles: List<GatewayProfile>,
        currentSsid: String,
        interfaces: List<InterfaceSnapshot>,
        preferredInterfaceName: String,
    ): GatewayProfile? {
        val ssidMatches = profiles.filter {
            it.wifiSsidMatchEnabled && IpValidator.matchesWifiSsid(it, currentSsid)
        }
        if (ssidMatches.isEmpty()) return null

        val activeIface = interfaces.firstOrNull { it.isDefaultActive }?.interfaceName
            ?: interfaces.firstOrNull { it.interfaceName == preferredInterfaceName }?.interfaceName
            ?: preferredInterfaceName

        val ifaceMatches = if (activeIface.isNotBlank()) {
            ssidMatches.filter { matchesInterface(it, activeIface) }
        } else {
            emptyList()
        }
        val candidates = ifaceMatches.ifEmpty { ssidMatches }

        return candidates.sortedWith(
            compareByDescending<GatewayProfile> { it.lastAppliedAt ?: Long.MIN_VALUE }
                .thenByDescending { it.isLastApplied }
                .thenBy { it.sortOrder }
                .thenByDescending { it.updatedAt },
        ).firstOrNull()
    }

    suspend fun evaluate(
        context: Context,
        currentSsid: String?,
        interfaces: List<InterfaceSnapshot>,
        preferredInterfaceName: String,
        profiles: List<GatewayProfile>,
        rootShell: RootShell,
        repository: GatewayRepository,
        preferences: AppPreferences,
    ): WifiEvaluateOutcome {
        if (!mutex.tryLock()) return WifiEvaluateOutcome.SKIPPED_COOLDOWN
        try {
            val prevSsid = previousWifiSsid
            previousWifiSsid = currentSsid

            if (currentSsid != suppressedAutoApplySsid) {
                suppressedAutoApplySsid = null
            }
            if (currentSsid != lastAutoAppliedSsid) {
                lastAutoAppliedSsid = null
            }
            if (currentSsid != lastAutoApplyAttemptSsid) {
                lastAutoApplyAttemptSsid = null
                lastAutoApplyAttemptProfileId = null
                lastAutoApplyAttemptAtMs = 0L
            }
            if (currentSsid != lastRandomMacWarnedSsid) {
                lastRandomMacWarnedSsid = null
            }

            if (!preferences.autoConfigEnabled) {
                // Even if Wi-Fi auto-config is paused, still honor VPN auto-restore when disconnecting Wi-Fi.
                if (currentSsid == null &&
                    shouldRestoreVpnOnWifiDisconnect(prevSsid, currentSsid, preferences)
                ) {
                    restoreVpnIfSaved(
                        context = context,
                        reasonLabel = context.getString(
                            R.string.vpn_restore_disconnect_reason,
                            prevSsid ?: preferences.savedVpnState?.disconnectedOnSsid
                                ?: context.getString(R.string.auto_restore_disconnected_fallback),
                        ),
                        rootShell = rootShell,
                        repository = repository,
                        preferences = preferences,
                    )
                }
                return WifiEvaluateOutcome.IDLE
            }

            val lastApplied = profiles.firstOrNull { it.isLastApplied }

            if (currentSsid != null) {
                val matchedProfile = selectBestMatchedProfile(
                    profiles = profiles,
                    currentSsid = currentSsid,
                    interfaces = interfaces,
                    preferredInterfaceName = preferredInterfaceName,
                )
                if (matchedProfile != null) {
                    if (suppressedAutoApplySsid == currentSsid) {
                        return WifiEvaluateOutcome.IDLE
                    }

                    val targetIface = resolveTargetInterface(matchedProfile, interfaces, preferredInterfaceName)
                    val targetSnap = interfaces.firstOrNull { it.interfaceName == targetIface }

                    // Right after boot or Wi-Fi association, interface may not have IPv4/netd table yet.
                    if (targetSnap == null || !targetSnap.isUp || targetSnap.ipv4Address.isBlank()) {
                        return WifiEvaluateOutcome.PENDING_NETWORK
                    }

                    // Pause auto-applying on randomized Wi-Fi MAC to avoid disconnect/reconnect loops.
                    if (NetworkInspector.isLikelyWifiInterface(targetIface) &&
                        targetSnap.macAddressMode == MacAddressMode.RANDOMIZED
                    ) {
                        if (lastRandomMacWarnedSsid != currentSsid) {
                            lastRandomMacWarnedSsid = currentSsid
                            val macSuffix = targetSnap.macAddress.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
                            _events.tryEmit(
                                WifiAutomationEvent.Toast(
                                    context.getString(R.string.msg_random_mac_auto_paused, currentSsid, macSuffix),
                                ),
                            )
                        }
                        return WifiEvaluateOutcome.PAUSED_RANDOM_MAC
                    } else if (lastRandomMacWarnedSsid == currentSsid) {
                        lastRandomMacWarnedSsid = null
                    }

                    val kernelCaps = preferences.kernelCapabilities
                    // Verify actual live kernel state instead of trusting stale DB `isLastApplied` across reboots.
                    if (isProfileActiveOnSnapshot(matchedProfile, targetSnap, kernelCaps)) {
                        if (!matchedProfile.isLastApplied) {
                            repository.markApplied(matchedProfile.id)
                            _events.tryEmit(WifiAutomationEvent.Applied(matchedProfile.id, targetIface, currentSsid))
                        }
                        lastAutoAppliedSsid = currentSsid
                        lastAutoApplyAttemptSsid = null
                        lastAutoApplyAttemptProfileId = null
                        lastAutoApplyAttemptAtMs = 0L
                        return WifiEvaluateOutcome.ALREADY_ACTIVE
                    }

                    val now = System.currentTimeMillis()
                    if (lastAutoApplyAttemptSsid == currentSsid &&
                        lastAutoApplyAttemptProfileId == matchedProfile.id &&
                        now - lastAutoApplyAttemptAtMs < APPLY_RETRY_COOLDOWN_MS
                    ) {
                        return WifiEvaluateOutcome.SKIPPED_COOLDOWN
                    }

                    return applyMatchedProfile(
                        context = context,
                        profile = matchedProfile,
                        matchedSsid = currentSsid,
                        targetIface = targetIface,
                        snap = targetSnap,
                        kernelCapabilities = kernelCaps,
                        rootShell = rootShell,
                        repository = repository,
                        preferences = preferences,
                    )
                }

                // Switched to an unmatched Wi-Fi: renew DHCP if previously applied profile requests it
                var outcome = WifiEvaluateOutcome.IDLE
                if (lastApplied != null &&
                    lastApplied.wifiSsidMatchEnabled &&
                    lastApplied.autoRestoreDhcpOnDisconnect &&
                    System.currentTimeMillis() - lastAutoRestoredAtMs >= SWITCH_COOLDOWN_MS
                ) {
                    val targetIface = resolveTargetInterface(lastApplied, interfaces, preferredInterfaceName)
                    val targetSnap = interfaces.firstOrNull { it.interfaceName == targetIface }
                    val needsRestore = prevSsid != null ||
                        targetSnap?.activeDnsOverrideNote?.isNotBlank() == true
                    if (needsRestore) {
                        outcome = restoreDhcpAuto(
                            context = context,
                            profile = lastApplied,
                            interfaceName = targetIface,
                            reconnectWifi = true,
                            reasonLabel = context.getString(
                                R.string.auto_restore_switch_wifi_reason,
                                prevSsid ?: context.getString(R.string.auto_restore_prev_wifi_fallback),
                                currentSsid,
                            ),
                            rootShell = rootShell,
                            repository = repository,
                        )
                    }
                }
                if (shouldRestoreVpnOnWifiDisconnect(prevSsid, currentSsid, preferences)) {
                    restoreVpnIfSaved(
                        context = context,
                        reasonLabel = context.getString(
                            R.string.vpn_restore_switch_reason,
                            prevSsid ?: preferences.savedVpnState?.disconnectedOnSsid
                                ?: context.getString(R.string.auto_restore_prev_wifi_fallback),
                            currentSsid,
                        ),
                        rootShell = rootShell,
                        repository = repository,
                        preferences = preferences,
                    )
                }
                return outcome
            } else {
                // Disconnected from Wi-Fi: clean NAT/override rules only if we actually were connected
                // or a live DNS NAT override rule is present (prevents spurious log noise right after reboot).
                var outcome = WifiEvaluateOutcome.IDLE
                if (lastApplied != null &&
                    lastApplied.wifiSsidMatchEnabled &&
                    lastApplied.autoRestoreDhcpOnDisconnect &&
                    System.currentTimeMillis() - lastAutoRestoredAtMs >= DISCONNECT_COOLDOWN_MS
                ) {
                    val targetIface = resolveTargetInterface(lastApplied, interfaces, preferredInterfaceName)
                    val targetSnap = interfaces.firstOrNull { it.interfaceName == targetIface }
                    val needsCleanup = prevSsid != null ||
                        targetSnap?.activeDnsOverrideNote?.isNotBlank() == true
                    if (needsCleanup) {
                        outcome = restoreDhcpAuto(
                            context = context,
                            profile = lastApplied,
                            interfaceName = targetIface,
                            reconnectWifi = false,
                            reasonLabel = context.getString(
                                R.string.auto_restore_disconnect_reason,
                                prevSsid ?: context.getString(R.string.auto_restore_disconnected_fallback),
                            ),
                            rootShell = rootShell,
                            repository = repository,
                        )
                    }
                }
                if (shouldRestoreVpnOnWifiDisconnect(prevSsid, currentSsid, preferences)) {
                    restoreVpnIfSaved(
                        context = context,
                        reasonLabel = context.getString(
                            R.string.vpn_restore_disconnect_reason,
                            prevSsid ?: preferences.savedVpnState?.disconnectedOnSsid
                                ?: context.getString(R.string.auto_restore_disconnected_fallback),
                        ),
                        rootShell = rootShell,
                        repository = repository,
                        preferences = preferences,
                    )
                }
                return outcome
            }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun applyMatchedProfile(
        context: Context,
        profile: GatewayProfile,
        matchedSsid: String,
        targetIface: String,
        snap: InterfaceSnapshot,
        kernelCapabilities: KernelCapabilities?,
        rootShell: RootShell,
        repository: GatewayRepository,
        preferences: AppPreferences,
    ): WifiEvaluateOutcome {
        val selectedIfaces = IpValidator.parseInterfaceList(profile.interfaceName)
        val isAuto = GatewayCommandBuilder.isAutoInterface(profile.interfaceName)
        val isMulti = !isAuto && selectedIfaces.size > 1
        val scriptResult = GatewayCommandBuilder.buildApplyScript(
            profile = profile,
            knownNetId = if (isMulti) null else snap.netId,
            existingIpv4Dns = snap.ipv4DnsServers,
            existingIpv6Dns = snap.ipv6DnsServers,
            overrideInterfaceName = if (isAuto) targetIface else null,
            kernelCapabilities = kernelCapabilities,
        )
        if (scriptResult.isFailure) return WifiEvaluateOutcome.FAILED

        lastAutoApplyAttemptSsid = matchedSsid
        lastAutoApplyAttemptProfileId = profile.id
        lastAutoApplyAttemptAtMs = System.currentTimeMillis()

        disconnectVpnIfNeeded(
            context = context,
            profile = profile,
            currentSsid = matchedSsid,
            rootShell = rootShell,
            repository = repository,
            preferences = preferences,
        )

        val result = rootShell.execute(scriptResult.getOrThrow(), timeoutSeconds = 25)
        repository.recordExecutionLog(
            profileName = context.getString(R.string.auto_apply_log_name, profile.name, matchedSsid),
            interfaceName = if (isMulti) selectedIfaces.joinToString(", ") else targetIface,
            result = result,
        )
        return if (result.isSuccess) {
            repository.markApplied(profile.id)
            lastAutoAppliedSsid = matchedSsid
            lastAutoApplyAttemptSsid = null
            lastAutoApplyAttemptProfileId = null
            lastAutoApplyAttemptAtMs = 0L
            lastAutoRestoredAtMs = 0L
            _events.tryEmit(WifiAutomationEvent.Applied(profile.id, targetIface, matchedSsid))
            _events.tryEmit(
                WifiAutomationEvent.Toast(
                    context.getString(R.string.auto_apply_toast_success, matchedSsid, profile.name),
                ),
            )
            WifiEvaluateOutcome.APPLIED
        } else {
            lastAutoAppliedSsid = null
            _events.tryEmit(
                WifiAutomationEvent.Toast(
                    context.getString(R.string.auto_apply_toast_failed, result.exitCode),
                ),
            )
            WifiEvaluateOutcome.FAILED
        }
    }

    private suspend fun restoreDhcpAuto(
        context: Context,
        profile: GatewayProfile,
        interfaceName: String,
        reconnectWifi: Boolean,
        reasonLabel: String,
        rootShell: RootShell,
        repository: GatewayRepository,
    ): WifiEvaluateOutcome {
        val scriptResult = GatewayCommandBuilder.buildAutoRestoreDhcpScript(
            interfaceName = interfaceName,
            reconnectWifi = reconnectWifi,
        )
        if (scriptResult.isFailure) return WifiEvaluateOutcome.FAILED

        lastAutoRestoredAtMs = System.currentTimeMillis()
        lastAutoAppliedSsid = null
        lastAutoApplyAttemptSsid = null
        lastAutoApplyAttemptProfileId = null
        lastAutoApplyAttemptAtMs = 0L

        val result = rootShell.execute(scriptResult.getOrThrow(), timeoutSeconds = 20)
        repository.recordExecutionLog(
            profileName = reasonLabel,
            interfaceName = interfaceName,
            result = result,
        )
        return if (result.isSuccess) {
            repository.clearAppliedFlags()
            _events.tryEmit(WifiAutomationEvent.AutoRestoredDhcp(interfaceName))
            _events.tryEmit(
                WifiAutomationEvent.Toast(
                    context.getString(R.string.auto_restore_toast_success, reasonLabel, profile.name),
                ),
            )
            WifiEvaluateOutcome.RESTORED_DHCP
        } else {
            _events.tryEmit(
                WifiAutomationEvent.Toast(
                    context.getString(R.string.auto_restore_toast_failed, result.exitCode),
                ),
            )
            WifiEvaluateOutcome.FAILED
        }
    }

    /**
     * Pure decision helper for whether a saved VPN should be restored upon the observed Wi-Fi transition.
     */
    fun shouldRestoreVpnOnTransition(
        savedVpn: SavedVpnState?,
        prevSsid: String?,
        currentSsid: String?,
        nowMs: Long,
        lastRestoredAtMs: Long,
    ): Boolean {
        if (savedVpn == null || !savedVpn.hasTarget) return false
        if (nowMs - lastRestoredAtMs < VPN_RESTORE_COOLDOWN_MS) return false
        val savedSsid = savedVpn.disconnectedOnSsid
        if (currentSsid == null) {
            return prevSsid != null || savedSsid != null
        }
        // Left the Wi-Fi where the VPN was paused and joined a different unmatched Wi-Fi.
        return savedSsid != null && prevSsid == savedSsid && currentSsid != savedSsid
    }

    private fun shouldRestoreVpnOnWifiDisconnect(
        prevSsid: String?,
        currentSsid: String?,
        preferences: AppPreferences,
    ): Boolean = shouldRestoreVpnOnTransition(
        savedVpn = preferences.savedVpnState,
        prevSsid = prevSsid,
        currentSsid = currentSsid,
        nowMs = System.currentTimeMillis(),
        lastRestoredAtMs = lastVpnRestoredAtMs,
    )

    suspend fun disconnectVpnIfNeeded(
        context: Context,
        profile: GatewayProfile,
        currentSsid: String?,
        rootShell: RootShell,
        repository: GatewayRepository,
        preferences: AppPreferences,
    ) {
        if (!profile.autoDisconnectVpn) return
        val active = VpnController.inspectActiveVpn(context, rootShell)
        if (!active.isActive) return

        val saved = SavedVpnState.fromActive(active, currentSsid)
        val scriptResult = VpnController.buildDisconnectScript(active, selfPackageName = context.packageName)
        if (scriptResult.isFailure) {
            _events.tryEmit(
                WifiAutomationEvent.Toast(
                    context.getString(R.string.vpn_disconnect_toast_failed),
                ),
            )
            return
        }

        val result = rootShell.execute(scriptResult.getOrThrow(), timeoutSeconds = 12)
        repository.recordExecutionLog(
            profileName = context.getString(R.string.vpn_disconnect_log_name, saved.displayLabel),
            interfaceName = active.interfaceName.ifBlank { "vpn" },
            result = result,
        )
        if (result.isSuccess && saved.hasTarget) {
            preferences.savedVpnState = saved
            lastVpnRestoredAtMs = 0L
            _events.tryEmit(WifiAutomationEvent.VpnStateChanged(saved))
            _events.tryEmit(
                WifiAutomationEvent.Toast(
                    context.getString(R.string.vpn_disconnect_toast_success, saved.displayLabel),
                ),
            )
        }
    }

    suspend fun restoreVpnIfSaved(
        context: Context,
        reasonLabel: String,
        rootShell: RootShell,
        repository: GatewayRepository,
        preferences: AppPreferences,
    ): Boolean {
        val saved = preferences.savedVpnState ?: return false
        val scriptResult = VpnController.buildRestoreScript(saved, selfPackageName = context.packageName)
        if (scriptResult.isFailure) {
            preferences.savedVpnState = null
            _events.tryEmit(WifiAutomationEvent.VpnStateChanged(null))
            return false
        }

        lastVpnRestoredAtMs = System.currentTimeMillis()
        val result = rootShell.execute(scriptResult.getOrThrow(), timeoutSeconds = 15)
        repository.recordExecutionLog(
            profileName = reasonLabel,
            interfaceName = saved.interfaceName.ifBlank { "vpn" },
            result = result,
        )
        preferences.savedVpnState = null
        _events.tryEmit(WifiAutomationEvent.VpnStateChanged(null))
        _events.tryEmit(
            WifiAutomationEvent.Toast(
                if (result.isSuccess) {
                    context.getString(R.string.vpn_restore_toast_success, saved.displayLabel)
                } else {
                    context.getString(R.string.vpn_restore_toast_failed, result.exitCode)
                },
            ),
        )
        return result.isSuccess
    }
}

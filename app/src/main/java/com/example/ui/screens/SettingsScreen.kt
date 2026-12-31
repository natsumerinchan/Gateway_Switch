package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.os.Build
import com.example.BuildConfig
import com.example.R
import com.example.core.KernelCapabilities
import com.example.core.KernelCapabilityChecker
import com.example.core.KernelCapabilityDisplayState
import com.example.core.KernelCapabilityKey
import com.example.core.KernelConfigEntry
import com.example.core.KernelConfigValueState
import com.example.core.MonitorNotificationFormatter
import com.example.core.MonitorNotificationStrings
import com.example.core.NotificationDisplayConfig
import com.example.core.RootStatus
import com.example.data.AppPreferences
import com.example.data.ThemeMode
import com.example.ui.MainUiState
import com.example.ui.components.NativeScrollContainer
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    state: MainUiState,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleAutoConfig: (Boolean) -> Unit,
    onRestoreSavedVpn: () -> Unit,
    onClearSavedVpn: () -> Unit,
    onUpdateNotificationDisplayConfig: (NotificationDisplayConfig) -> Unit,
    onToggleBackgroundMonitor: (Boolean) -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onToggleAutoApplyOnBoot: (Boolean) -> Unit,
    onSelectBootDelay: (Int) -> Unit,
    onPreviewBootScript: () -> Unit,
    onViewBootLog: () -> Unit,
    onCheckKernelCapabilities: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val notifyConfig = state.notificationDisplayConfig
    val previewSnapshot = remember(state.interfaces, state.selectedInterfaceName) {
        state.activeSnapshot.takeIf { state.interfaces.isNotEmpty() }
    }
    val context = LocalContext.current
    val notifyStrings = remember(context) { MonitorNotificationStrings.fromContext(context) }
    val notificationPreview = remember(
        notifyConfig,
        state.rootStatus,
        state.autoConfigEnabled,
        state.currentWifiSsid,
        previewSnapshot,
        state.lastAppliedProfile,
        state.lastNetworkUpdatedAt,
        notifyStrings,
    ) {
        MonitorNotificationFormatter.format(
            config = notifyConfig,
            hasRoot = state.rootStatus != RootStatus.DENIED_OR_MISSING,
            autoConfigEnabled = state.autoConfigEnabled,
            currentWifiSsid = state.currentWifiSsid,
            snapshot = previewSnapshot,
            activeProfileName = state.lastAppliedProfile?.name,
            updatedAtMillis = state.lastNetworkUpdatedAt,
            strings = notifyStrings,
        )
    }

    NativeScrollContainer(
        modifier = modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )

            // Appearance & theme mode card
            val themeOptions = listOf(
                Triple(ThemeMode.SYSTEM, R.string.settings_theme_system, Icons.Filled.BrightnessAuto),
                Triple(ThemeMode.LIGHT, R.string.settings_theme_light, Icons.Filled.LightMode),
                Triple(ThemeMode.DARK, R.string.settings_theme_dark, Icons.Filled.DarkMode),
            )
            SettingsCard(
                icon = Icons.Filled.Palette,
                title = stringResource(R.string.settings_theme_card_title),
            ) {
                Text(
                    text = stringResource(R.string.settings_theme_card_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    themeOptions.forEachIndexed { index, (mode, labelRes, icon) ->
                        val label = stringResource(labelRes)
                        val selected = state.themeMode == mode
                        SegmentedButton(
                            selected = selected,
                            onClick = { onSelectThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = themeOptions.size,
                            ),
                            icon = {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = label,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("settings_theme_${mode.storageValue}"),
                        )
                    }
                }
            }

            // Global auto-config master toggle
            SettingsCard(
                icon = Icons.Filled.AutoAwesome,
                title = stringResource(R.string.settings_auto_config_card_title),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_auto_config_switch_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            StatusPill(
                                label = stringResource(
                                    if (state.autoConfigEnabled) R.string.settings_auto_config_on
                                    else R.string.settings_auto_config_off,
                                ),
                                isActive = state.autoConfigEnabled,
                            )
                        }
                        Text(
                            text = stringResource(R.string.settings_auto_config_switch_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.autoConfigEnabled,
                        onCheckedChange = onToggleAutoConfig,
                        modifier = Modifier.testTag("settings_auto_config_switch"),
                    )
                }
            }

            // Show pending VPN recovery card only when a profile has paused a VPN awaiting restore
            state.savedVpnState?.let { savedVpn ->
                SettingsCard(
                    icon = Icons.Filled.VpnLock,
                    title = stringResource(R.string.settings_vpn_card_title),
                ) {
                    Text(
                        text = stringResource(
                            R.string.settings_vpn_pending_title,
                            savedVpn.displayLabel,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (savedVpn.disconnectedOnSsid != null) {
                        Text(
                            text = stringResource(
                                R.string.settings_vpn_pending_ssid,
                                savedVpn.disconnectedOnSsid,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilledTonalButton(
                            onClick = onRestoreSavedVpn,
                            enabled = !state.isRestoringVpn,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("settings_vpn_restore_now_button"),
                        ) {
                            if (state.isRestoringVpn) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(stringResource(R.string.settings_vpn_restore_now_btn))
                        }
                        OutlinedButton(
                            onClick = onClearSavedVpn,
                            enabled = !state.isRestoringVpn,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("settings_vpn_clear_pending_button"),
                        ) {
                            Text(stringResource(R.string.settings_vpn_clear_btn))
                        }
                    }
                }
            }

            // Customizable notification content card with live preview
            SettingsCard(
                icon = Icons.Filled.Notifications,
                title = stringResource(R.string.settings_notify_card_title),
            ) {
                Text(
                    text = stringResource(R.string.settings_notify_card_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = stringResource(R.string.settings_notify_preview_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            text = stringResource(R.string.service_notification_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = notificationPreview.summaryText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("settings_notify_preview_summary"),
                        )
                        if (notificationPreview.expandedText.contains('\n')) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            )
                            SelectionContainer {
                                Text(
                                    text = notificationPreview.expandedText,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("settings_notify_preview_expanded"),
                                )
                            }
                        }
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_auto_profile_title),
                        description = stringResource(R.string.settings_notify_show_auto_profile_desc),
                        checked = notifyConfig.showAutoConfigAndProfile,
                        testTag = "settings_notify_toggle_auto_profile",
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showAutoConfigAndProfile = it))
                        },
                    )
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_ssid_title),
                        description = stringResource(R.string.settings_notify_show_ssid_desc),
                        checked = notifyConfig.showWifiSsid,
                        testTag = "settings_notify_toggle_ssid",
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showWifiSsid = it))
                        },
                    )
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_iface_name_title),
                        description = stringResource(R.string.settings_notify_show_iface_name_desc),
                        checked = notifyConfig.showInterfaceName,
                        testTag = "settings_notify_toggle_iface_name",
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showInterfaceName = it))
                        },
                    )
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_v4_addr_title),
                        description = stringResource(R.string.settings_notify_show_v4_addr_desc),
                        checked = notifyConfig.showIpv4Address,
                        testTag = "settings_notify_toggle_v4_addr",
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showIpv4Address = it))
                        },
                    )
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_v4_gw_title),
                        description = stringResource(R.string.settings_notify_show_v4_gw_desc),
                        checked = notifyConfig.showIpv4Gateway,
                        testTag = "settings_notify_toggle_v4_gw",
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showIpv4Gateway = it))
                        },
                    )
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_v4_dns_title),
                        description = stringResource(R.string.settings_notify_show_v4_dns_desc),
                        checked = notifyConfig.showIpv4Dns,
                        testTag = "settings_notify_toggle_v4_dns",
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showIpv4Dns = it))
                        },
                    )
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_v6_gw_title),
                        description = stringResource(R.string.settings_notify_show_v6_gw_desc),
                        checked = notifyConfig.showIpv6Gateway,
                        testTag = "settings_notify_toggle_v6_gw",
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showIpv6Gateway = it))
                        },
                    )
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_v6_dns_title),
                        description = stringResource(R.string.settings_notify_show_v6_dns_desc),
                        checked = notifyConfig.showIpv6Dns,
                        testTag = "settings_notify_toggle_v6_dns",
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showIpv6Dns = it))
                        },
                    )
                    NotificationToggleRow(
                        title = stringResource(R.string.settings_notify_show_updated_time_title),
                        description = stringResource(R.string.settings_notify_show_updated_time_desc),
                        checked = notifyConfig.showUpdatedTime,
                        testTag = "settings_notify_toggle_updated_time",
                        showDivider = false,
                        onCheckedChange = {
                            onUpdateNotificationDisplayConfig(notifyConfig.copy(showUpdatedTime = it))
                        },
                    )
                }
            }

            // Background keep-alive & auto-start guidance card
            SettingsCard(
                icon = Icons.Filled.Security,
                title = stringResource(R.string.tools_bg_card_title),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.tools_bg_monitor_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            StatusPill(
                                label = stringResource(
                                    if (state.isBackgroundMonitorRunning) R.string.tools_bg_status_running
                                    else R.string.tools_bg_status_stopped,
                                ),
                                isActive = state.isBackgroundMonitorRunning,
                            )
                        }
                        Text(
                            text = stringResource(R.string.tools_bg_monitor_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.backgroundWifiMonitorEnabled,
                        onCheckedChange = onToggleBackgroundMonitor,
                        modifier = Modifier.testTag("settings_bg_monitor_switch"),
                    )
                }

                // Battery optimization row
                KeepAliveSettingRow(
                    icon = Icons.Filled.BatteryChargingFull,
                    title = stringResource(R.string.tools_bg_battery_title),
                    description = stringResource(R.string.tools_bg_battery_desc),
                    statusText = stringResource(
                        if (state.isIgnoringBatteryOptimizations) R.string.tools_bg_battery_on
                        else R.string.tools_bg_battery_off,
                    ),
                    isOk = state.isIgnoringBatteryOptimizations,
                    actionLabel = stringResource(R.string.tools_bg_battery_btn),
                    actionTag = "settings_battery_opt_button",
                    onAction = onRequestBatteryOptimization,
                )

                // Notification permission row
                KeepAliveSettingRow(
                    icon = Icons.Filled.NotificationsActive,
                    title = stringResource(R.string.tools_bg_notify_title),
                    description = stringResource(R.string.tools_bg_notify_desc),
                    statusText = stringResource(
                        if (state.hasNotificationPermission) R.string.tools_bg_notify_on
                        else R.string.tools_bg_notify_off,
                    ),
                    isOk = state.hasNotificationPermission,
                    actionLabel = stringResource(
                        if (state.hasNotificationPermission) R.string.tools_bg_notify_manage_btn
                        else R.string.tools_bg_notify_btn,
                    ),
                    actionTag = "settings_notification_perm_button",
                    onAction = onRequestNotificationPermission,
                )

                // OEM auto-start & app details section
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.tools_bg_autostart_title, state.oemLabel),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.tools_bg_autostart_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledTonalButton(
                                onClick = onOpenAutoStartSettings,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_autostart_button"),
                            ) {
                                Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.tools_bg_autostart_btn))
                            }
                            OutlinedButton(
                                onClick = onOpenAppDetails,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_app_details_button"),
                            ) {
                                Text(stringResource(R.string.tools_bg_app_details_btn))
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.tools_bg_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Boot fallback launcher card (service.d)
            SettingsCard(
                icon = Icons.Filled.RestartAlt,
                title = stringResource(R.string.tools_boot_card_title),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.tools_boot_switch_title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.tools_boot_switch_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.autoApplyOnBoot,
                        enabled = !state.isUpdatingBootScript,
                        onCheckedChange = onToggleAutoApplyOnBoot,
                        modifier = Modifier.testTag("settings_boot_fallback_switch"),
                    )
                }

                val statusText = when {
                    state.isUpdatingBootScript -> stringResource(R.string.settings_boot_updating)
                    state.isBootScriptInstalled -> stringResource(R.string.tools_boot_status_installed)
                    else -> stringResource(R.string.tools_boot_status_missing)
                }
                val statusColor = if (state.isBootScriptInstalled) {
                    StatusSuccess
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    color = statusColor.copy(alpha = 0.1f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.isUpdatingBootScript) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        }
                        SelectionContainer {
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = statusColor,
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = state.autoApplyOnBoot) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.tools_boot_delay_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AppPreferences.DELAY_OPTIONS.forEach { seconds ->
                                FilterChip(
                                    selected = state.bootDelaySeconds == seconds,
                                    enabled = !state.isUpdatingBootScript,
                                    onClick = { onSelectBootDelay(seconds) },
                                    label = { Text(stringResource(R.string.settings_boot_delay_seconds, seconds)) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                                    ),
                                    modifier = Modifier.testTag("settings_boot_delay_${seconds}"),
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onPreviewBootScript,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_boot_preview_button"),
                    ) {
                        Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.tools_boot_preview_btn))
                    }
                    FilledTonalButton(
                        onClick = onViewBootLog,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_boot_log_button"),
                    ) {
                        Icon(Icons.Filled.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.tools_boot_log_btn))
                    }
                }

                Text(
                    text = stringResource(R.string.tools_boot_sync_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Kernel capability check card
            KernelCapabilitiesCard(
                capabilities = state.kernelCapabilities,
                isChecking = state.isCheckingKernel,
                onCheck = onCheckKernelCapabilities,
            )

            // About subpage entry card
            val versionLabel = if (BuildConfig.VERSION_NAME.startsWith("v", ignoreCase = true)) {
                BuildConfig.VERSION_NAME
            } else {
                "v${BuildConfig.VERSION_NAME}"
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_open_about"),
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                onClick = onOpenAbout,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_about_entry_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(
                                R.string.settings_about_entry_desc,
                                stringResource(R.string.app_name),
                                versionLabel,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    icon: ImageVector,
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            content()
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    isActive: Boolean,
) {
    val color = if (isActive) StatusSuccess else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun NotificationToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    testTag: String,
    showDivider: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(testTag),
            )
        }
        if (showDivider) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
        }
    }
}

@Composable
private fun KeepAliveSettingRow(
    icon: ImageVector,
    title: String,
    description: String,
    statusText: String,
    isOk: Boolean,
    actionLabel: String,
    actionTag: String,
    onAction: () -> Unit,
) {
    val tint = if (isOk) StatusSuccess else MaterialTheme.colorScheme.tertiary
    Surface(
        color = tint.copy(alpha = 0.08f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    StatusPill(label = statusText, isActive = isOk)
                }
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isOk) {
                OutlinedButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.testTag(actionTag),
                ) {
                    Text(actionLabel)
                }
            } else {
                FilledTonalButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.testTag(actionTag),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun KernelCapabilitiesCard(
    capabilities: KernelCapabilities?,
    isChecking: Boolean,
    onCheck: () -> Unit,
) {
    val timeFormatter = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }
    val checkedAtText = remember(capabilities?.checkedAtMillis) {
        capabilities?.checkedAtMillis?.let { timeFormatter.format(Date(it)) }
    }
    var expandedKeys by remember { mutableStateOf<Set<KernelCapabilityKey>>(emptySet()) }
    val configSourceLabel = remember(capabilities?.configSource) {
        val raw = capabilities?.configSource.orEmpty()
        raw.takeIf { it.isNotBlank() && it != KernelCapabilityChecker.CONFIG_SOURCE_UNAVAILABLE }
    }

    val items = listOf(
        Triple(
            KernelCapabilityKey.HAS_IP,
            R.string.settings_kernel_item_ip_title,
            R.string.settings_kernel_item_ip_desc,
        ),
        Triple(
            KernelCapabilityKey.IPV4_POLICY,
            R.string.settings_kernel_item_v4_policy_title,
            R.string.settings_kernel_item_v4_policy_desc,
        ),
        Triple(
            KernelCapabilityKey.IPV6_STACK,
            R.string.settings_kernel_item_v6_stack_title,
            R.string.settings_kernel_item_v6_stack_desc,
        ),
        Triple(
            KernelCapabilityKey.IPV6_POLICY,
            R.string.settings_kernel_item_v6_policy_title,
            R.string.settings_kernel_item_v6_policy_desc,
        ),
        Triple(
            KernelCapabilityKey.IPV4_NAT,
            R.string.settings_kernel_item_v4_nat_title,
            R.string.settings_kernel_item_v4_nat_desc,
        ),
        Triple(
            KernelCapabilityKey.IPV6_NAT,
            R.string.settings_kernel_item_v6_nat_title,
            R.string.settings_kernel_item_v6_nat_desc,
        ),
        Triple(
            KernelCapabilityKey.NDC_SETNETDNS,
            R.string.settings_kernel_item_ndc_title,
            R.string.settings_kernel_item_ndc_desc,
        ),
    )

    SettingsCard(
        icon = Icons.Filled.Memory,
        title = stringResource(R.string.settings_kernel_card_title),
    ) {
        Text(
            text = stringResource(R.string.settings_kernel_card_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (capabilities != null && capabilities.hasAnyChecked) {
                    SelectionContainer {
                        Text(
                            text = stringResource(
                                R.string.settings_kernel_version_label,
                                capabilities.kernelVersion.ifBlank {
                                    stringResource(R.string.settings_kernel_version_unknown)
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    val unsupportedCount = capabilities.unsupportedCount(Build.VERSION.SDK_INT)
                    val deprecatedCount = capabilities.deprecatedCount(Build.VERSION.SDK_INT)
                    Text(
                        text = when {
                            deprecatedCount > 0 && unsupportedCount > 0 -> stringResource(
                                R.string.settings_kernel_summary_counts_with_deprecated,
                                capabilities.supportedCount,
                                unsupportedCount,
                                deprecatedCount,
                            )
                            deprecatedCount > 0 -> stringResource(
                                R.string.settings_kernel_summary_counts_deprecated_only,
                                capabilities.supportedCount,
                                deprecatedCount,
                            )
                            else -> stringResource(
                                R.string.settings_kernel_summary_counts,
                                capabilities.supportedCount,
                                unsupportedCount,
                            )
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (unsupportedCount > 0) StatusWarning else StatusSuccess,
                    )
                    Text(
                        text = if (configSourceLabel != null) {
                            stringResource(R.string.settings_kernel_config_source_label, configSourceLabel)
                        } else {
                            stringResource(R.string.settings_kernel_config_source_unavailable)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (checkedAtText != null) {
                        Text(
                            text = stringResource(R.string.settings_kernel_last_checked, checkedAtText),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.settings_kernel_never_checked),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        FilledTonalButton(
            onClick = onCheck,
            enabled = !isChecking,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("settings_kernel_check_button"),
        ) {
            if (isChecking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_kernel_checking))
            } else {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(
                        if (capabilities?.hasAnyChecked == true) R.string.settings_kernel_recheck_btn
                        else R.string.settings_kernel_check_btn,
                    ),
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, (key, titleRes, descRes) ->
                val isExpanded = key in expandedKeys
                KernelCapabilityRow(
                    key = key,
                    title = stringResource(titleRes),
                    description = stringResource(descRes),
                    displayState = capabilities?.displayStateFor(key, Build.VERSION.SDK_INT)
                        ?: KernelCapabilityDisplayState.UNKNOWN,
                    hasChecked = capabilities?.hasAnyChecked == true,
                    configEntries = capabilities?.configEntriesFor(key)
                        ?: key.configKeys.map { KernelConfigEntry(name = it, rawValue = null) },
                    hasKernelConfigData = capabilities?.hasKernelConfigData == true,
                    probeDetail = capabilities?.probeDetailFor(key).orEmpty(),
                    expanded = isExpanded,
                    showDivider = index < items.lastIndex,
                    onToggleExpand = {
                        expandedKeys = if (isExpanded) expandedKeys - key else expandedKeys + key
                    },
                )
            }
        }

        Text(
            text = stringResource(R.string.settings_kernel_auto_skip_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun KernelCapabilityRow(
    key: KernelCapabilityKey,
    title: String,
    description: String,
    displayState: KernelCapabilityDisplayState,
    hasChecked: Boolean,
    configEntries: List<KernelConfigEntry>,
    hasKernelConfigData: Boolean,
    probeDetail: String,
    expanded: Boolean,
    showDivider: Boolean = true,
    onToggleExpand: () -> Unit,
) {
    val pillColor = when (displayState) {
        KernelCapabilityDisplayState.SUPPORTED -> StatusSuccess
        KernelCapabilityDisplayState.UNSUPPORTED -> StatusWarning
        KernelCapabilityDisplayState.DEPRECATED -> MaterialTheme.colorScheme.onSurfaceVariant
        KernelCapabilityDisplayState.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val pillText = when (displayState) {
        KernelCapabilityDisplayState.SUPPORTED -> stringResource(R.string.settings_kernel_status_supported)
        KernelCapabilityDisplayState.UNSUPPORTED -> stringResource(R.string.settings_kernel_status_unsupported)
        KernelCapabilityDisplayState.DEPRECATED -> stringResource(R.string.settings_kernel_status_deprecated)
        KernelCapabilityDisplayState.UNKNOWN -> stringResource(R.string.settings_kernel_status_unknown)
    }
    val titleColor = if (displayState == KernelCapabilityDisplayState.DEPRECATED) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(
                        if (expanded) R.string.settings_kernel_collapse_desc
                        else R.string.settings_kernel_expand_desc,
                        title,
                    ),
                    onClick = onToggleExpand,
                )
                .heightIn(min = 48.dp)
                .padding(vertical = 8.dp, horizontal = 2.dp)
                .testTag("settings_kernel_item_${key.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = titleColor,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                color = pillColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, pillColor.copy(alpha = 0.35f)),
            ) {
                Text(
                    text = pillText,
                    style = MaterialTheme.typography.labelSmall,
                    color = pillColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = stringResource(
                    if (expanded) R.string.settings_kernel_collapse_desc
                    else R.string.settings_kernel_expand_desc,
                    title,
                ),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .testTag("settings_kernel_detail_${key.id}"),
            ) {
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (configEntries.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.settings_kernel_detail_configs_title),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (hasChecked && !hasKernelConfigData) {
                                Text(
                                    text = stringResource(R.string.settings_kernel_detail_config_missing),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                configEntries.forEach { entry ->
                                    val valueColor = when (entry.state) {
                                        KernelConfigValueState.BUILT_IN -> StatusSuccess
                                        KernelConfigValueState.MODULE -> MaterialTheme.colorScheme.secondary
                                        KernelConfigValueState.NOT_SET -> StatusWarning
                                        KernelConfigValueState.OTHER -> MaterialTheme.colorScheme.onSurface
                                        KernelConfigValueState.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Text(
                                        text = entry.formatDisplayLine(),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                        ),
                                        color = valueColor,
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = stringResource(
                                    if (displayState == KernelCapabilityDisplayState.DEPRECATED) {
                                        R.string.settings_kernel_detail_ndc_deprecated_note
                                    } else {
                                        R.string.settings_kernel_detail_userspace_note
                                    },
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        )

                        Text(
                            text = stringResource(R.string.settings_kernel_detail_probe_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = when {
                                !hasChecked -> stringResource(R.string.settings_kernel_detail_not_checked)
                                probeDetail.isNotBlank() -> probeDetail
                                else -> stringResource(R.string.settings_kernel_detail_probe_empty)
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = if (hasChecked && probeDetail.isNotBlank()) {
                                    FontFamily.Monospace
                                } else {
                                    FontFamily.Default
                                },
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (showDivider) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
        }
    }
}

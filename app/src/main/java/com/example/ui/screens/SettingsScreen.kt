package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppPreferences
import com.example.ui.MainUiState
import com.example.ui.theme.StatusSuccess

@Composable
fun SettingsScreen(
    state: MainUiState,
    onToggleBackgroundMonitor: (Boolean) -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onToggleAutoApplyOnBoot: (Boolean) -> Unit,
    onSelectBootDelay: (Int) -> Unit,
    onPreviewBootScript: () -> Unit,
    onViewBootLog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        // Background keep-alive & auto-start guidance card
        item {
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
        }

        // Boot fallback launcher card (service.d)
        item {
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
                    state.isUpdatingBootScript -> "正在更新 /data/adb/service.d/ 脚本…"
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
                                    label = { Text("$seconds 秒") },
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

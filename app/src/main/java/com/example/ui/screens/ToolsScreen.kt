package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.GatewayCommandBuilder
import com.example.core.IpValidator
import com.example.core.RootStatus
import com.example.core.TracerouteIpMode
import com.example.data.AppPreferences
import com.example.ui.MainUiState
import com.example.ui.components.RootStatusBadge
import com.example.ui.theme.ConsoleBackground
import com.example.ui.theme.ConsoleText
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.MonoValueStyle
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess

@Composable
fun ToolsScreen(
    state: MainUiState,
    onCheckRoot: () -> Unit,
    onToggleAutoApplyOnBoot: (Boolean) -> Unit,
    onSelectBootDelay: (Int) -> Unit,
    onPreviewBootScript: () -> Unit,
    onViewBootLog: () -> Unit,
    onToggleBackgroundMonitor: (Boolean) -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAutoStartSettings: () -> Unit,
    onOpenAppDetails: () -> Unit,
    onRestoreDhcp: () -> Unit,
    onPreviewDhcpScript: () -> Unit,
    onPingTest: (String) -> Unit,
    onRunNslookup: (String, String) -> Unit,
    onRunTraceroute: (String, Int, TracerouteIpMode) -> Unit,
    onDumpRoutes: () -> Unit,
    onCopyText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = state.activeSnapshot
    var pingTarget by remember { mutableStateOf("") }
    var nsDomain by remember { mutableStateOf("www.baidu.com") }
    var nsServer by remember { mutableStateOf("") }
    var traceTarget by remember { mutableStateOf("223.5.5.5") }
    var traceMaxHops by remember { mutableStateOf(15) }
    var traceIpMode by remember { mutableStateOf(TracerouteIpMode.AUTO) }
    var cidrPrefix by remember { mutableStateOf("24") }
    var subnetMask by remember { mutableStateOf("255.255.255.0") }

    LaunchedEffect(active.ipv4Gateway, active.ipv6Gateway) {
        if (pingTarget.isBlank()) {
            pingTarget = active.ipv4Gateway.ifBlank { active.ipv6Gateway }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.tools_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        // Root status card
        item {
            ToolCard(
                icon = Icons.Filled.AdminPanelSettings,
                title = stringResource(R.string.tools_root_card_title),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    RootStatusBadge(status = state.rootStatus, onClick = onCheckRoot)
                    FilledTonalButton(
                        onClick = onCheckRoot,
                        modifier = Modifier.testTag("tools_recheck_root_button"),
                    ) {
                        Text(stringResource(R.string.tools_check_root_btn))
                    }
                }
                val hint = when (state.rootStatus) {
                    RootStatus.CHECKING -> "正在调用 su 检测管理员权限…"
                    RootStatus.GRANTED -> "已成功获取 uid=0 权限，可直接切换 iproute2 策略路由表与 ndc DNS。"
                    RootStatus.DENIED_OR_MISSING -> "当前未检测到 Root 权限（常见于未解锁/未授权环境）。你仍可预览并复制生成的 Shell 脚本。"
                }
                SelectionContainer {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Boot auto-apply card
        item {
            ToolCard(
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
                        modifier = Modifier.testTag("tools_boot_auto_apply_switch"),
                    )
                }

                val targetProfile = state.lastAppliedProfile
                val targetIfaceLabel = targetProfile?.let { p ->
                    val list = IpValidator.parseInterfaceList(p.interfaceName)
                    when {
                        GatewayCommandBuilder.isAutoInterface(p.interfaceName) -> "自动检测活跃网卡"
                        list.size > 1 -> list.joinToString(" / ")
                        else -> list.firstOrNull() ?: p.interfaceName
                    }
                }.orEmpty()
                val statusText = when {
                    state.isUpdatingBootScript -> "正在更新 /data/adb/service.d/ 脚本…"
                    state.isBootScriptInstalled && targetProfile != null ->
                        stringResource(R.string.tools_boot_status_installed) + "\n" +
                            stringResource(R.string.tools_boot_target, targetProfile.name, targetIfaceLabel)
                    state.isBootScriptInstalled -> stringResource(R.string.tools_boot_status_installed)
                    targetProfile != null ->
                        stringResource(R.string.tools_boot_status_missing) + "\n" +
                            stringResource(R.string.tools_boot_target, targetProfile.name, targetIfaceLabel)
                    else -> stringResource(R.string.tools_boot_no_target)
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
                                    modifier = Modifier.testTag("tools_boot_delay_${seconds}"),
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
                        enabled = targetProfile != null,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_boot_preview_button"),
                    ) {
                        Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.tools_boot_preview_btn))
                    }
                    FilledTonalButton(
                        onClick = onViewBootLog,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_boot_log_button"),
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

        // Background keep-alive & auto-start guidance card
        item {
            ToolCard(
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
                        modifier = Modifier.testTag("tools_bg_monitor_switch"),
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
                    actionTag = "tools_battery_opt_button",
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
                    actionTag = "tools_notification_perm_button",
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
                                    .testTag("tools_autostart_button"),
                            ) {
                                Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.tools_bg_autostart_btn))
                            }
                            OutlinedButton(
                                onClick = onOpenAppDetails,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("tools_app_details_button"),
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

        // DHCP recovery card
        item {
            ToolCard(
                icon = Icons.Filled.Restore,
                title = stringResource(R.string.tools_dhcp_card_title),
            ) {
                Text(
                    text = stringResource(R.string.tools_dhcp_card_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onPreviewDhcpScript,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_preview_script))
                    }
                    Button(
                        onClick = onRestoreDhcp,
                        enabled = !state.isRestoringDhcp,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (state.isRestoringDhcp) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("重置 ${state.selectedInterfaceName}")
                    }
                }
            }
        }

        // Gateway Connectivity test
        item {
            ToolCard(
                icon = Icons.Filled.NetworkCheck,
                title = stringResource(R.string.tools_ping_card_title),
            ) {
                OutlinedTextField(
                    value = pingTarget,
                    onValueChange = { pingTarget = it },
                    label = { Text(stringResource(R.string.tools_ping_host_label)) },
                    placeholder = { Text("192.168.1.1 或 fe80::1") },
                    textStyle = MonoValueStyle,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tools_ping_input"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (active.ipv4Gateway.isNotBlank()) {
                        AssistChip(
                            onClick = { pingTarget = active.ipv4Gateway },
                            label = { Text("当前 v4 网关") },
                        )
                    }
                    if (active.ipv6Gateway.isNotBlank()) {
                        AssistChip(
                            onClick = { pingTarget = active.ipv6Gateway },
                            label = { Text("当前 v6 网关") },
                        )
                    }
                    AssistChip(
                        onClick = { pingTarget = "223.5.5.5" },
                        label = { Text("223.5.5.5") },
                    )
                    AssistChip(
                        onClick = { pingTarget = "1.1.1.1" },
                        label = { Text("1.1.1.1") },
                    )
                }
                Button(
                    onClick = { onPingTest(pingTarget) },
                    enabled = !state.isPinging && pingTarget.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tools_ping_button"),
                ) {
                    if (state.isPinging) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.tools_ping_testing))
                    } else {
                        Text(stringResource(R.string.tools_ping_btn))
                    }
                }
                AnimatedVisibility(visible = state.pingResult != null) {
                    state.pingResult?.let { res ->
                        val color = if (res.success) StatusSuccess else StatusError
                        Surface(
                            color = color.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            SelectionContainer {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = "${res.target} · ${if (res.success) "可达" else "不可达"}" +
                                            (res.latencyMs?.let { " ($it ms)" } ?: ""),
                                        style = MonoValueStyle,
                                        color = color,
                                    )
                                    Text(
                                        text = res.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // nslookup card
        item {
            ToolCard(
                icon = Icons.Filled.Dns,
                title = stringResource(R.string.tools_nslookup_title),
            ) {
                OutlinedTextField(
                    value = nsDomain,
                    onValueChange = { nsDomain = it },
                    label = { Text(stringResource(R.string.tools_nslookup_domain_label)) },
                    placeholder = { Text("www.baidu.com") },
                    textStyle = MonoValueStyle,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tools_nslookup_domain_input"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("www.baidu.com", "www.qq.com", "www.google.com").forEach { d ->
                        AssistChip(
                            onClick = { nsDomain = d },
                            label = { Text(d) },
                        )
                    }
                }
                OutlinedTextField(
                    value = nsServer,
                    onValueChange = { nsServer = it },
                    label = { Text(stringResource(R.string.tools_nslookup_server_label)) },
                    placeholder = { Text("留空则使用系统默认 DNS") },
                    textStyle = MonoValueStyle,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tools_nslookup_server_input"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val addedServers = mutableSetOf<String>()
                    AssistChip(
                        onClick = { nsServer = "" },
                        label = { Text("系统默认") },
                    )
                    active.ipv4DnsServers.distinct().forEach { dns ->
                        if (addedServers.add(dns)) {
                            AssistChip(
                                onClick = { nsServer = dns },
                                label = { Text("当前 v4 $dns") },
                            )
                        }
                    }
                    active.ipv6DnsServers.distinct().forEach { dns ->
                        if (addedServers.add(dns)) {
                            AssistChip(
                                onClick = { nsServer = dns },
                                label = { Text("当前 v6 $dns") },
                            )
                        }
                    }
                    if (active.ipv4Gateway.isNotBlank() && addedServers.add(active.ipv4Gateway)) {
                        AssistChip(
                            onClick = { nsServer = active.ipv4Gateway },
                            label = { Text("v4 网关 ${active.ipv4Gateway}") },
                        )
                    }
                    if (active.ipv6Gateway.isNotBlank() && addedServers.add(active.ipv6Gateway)) {
                        AssistChip(
                            onClick = { nsServer = active.ipv6Gateway },
                            label = { Text("v6 网关 ${active.ipv6Gateway}") },
                        )
                    }
                    listOf("223.5.5.5", "1.1.1.1", "2400:3200::1").forEach { pub ->
                        if (addedServers.add(pub)) {
                            AssistChip(
                                onClick = { nsServer = pub },
                                label = { Text(pub) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onRunNslookup(nsDomain, nsServer) },
                        enabled = !state.isRunningNslookup && nsDomain.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_nslookup_button"),
                    ) {
                        if (state.isRunningNslookup) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.tools_nslookup_running))
                        } else {
                            Text(stringResource(R.string.tools_nslookup_btn))
                        }
                    }
                    state.nslookupResult?.let { res ->
                        IconButton(onClick = { onCopyText(res.output) }) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy),
                            )
                        }
                    }
                }
                AnimatedVisibility(visible = state.nslookupResult != null) {
                    state.nslookupResult?.let { res ->
                        val badgeColor = if (res.success) StatusSuccess else StatusError
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "${res.methodLabel}" + (res.durationMs?.let { " · $it ms" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor,
                                )
                                Surface(
                                    color = ConsoleBackground,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 80.dp, max = 260.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .verticalScroll(rememberScrollState())
                                            .horizontalScroll(rememberScrollState())
                                            .padding(12.dp),
                                    ) {
                                        Text(
                                            text = res.output,
                                            style = MonoCodeStyle,
                                            color = ConsoleText,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // traceroute card
        item {
            ToolCard(
                icon = Icons.Filled.Timeline,
                title = stringResource(R.string.tools_traceroute_title),
            ) {
                OutlinedTextField(
                    value = traceTarget,
                    onValueChange = { traceTarget = it },
                    label = { Text(stringResource(R.string.tools_traceroute_target_label)) },
                    placeholder = { Text("223.5.5.5 或 www.baidu.com") },
                    textStyle = MonoValueStyle,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tools_traceroute_target_input"),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("223.5.5.5", "1.1.1.1", "2400:3200::1", "www.baidu.com").forEach { t ->
                        AssistChip(
                            onClick = { traceTarget = t },
                            label = { Text(t) },
                        )
                    }
                    if (active.ipv4Gateway.isNotBlank()) {
                        AssistChip(
                            onClick = { traceTarget = active.ipv4Gateway },
                            label = { Text("当前 v4 网关") },
                        )
                    }
                    if (active.ipv6Gateway.isNotBlank()) {
                        AssistChip(
                            onClick = { traceTarget = active.ipv6Gateway },
                            label = { Text("当前 v6 网关") },
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "协议模式",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TracerouteIpMode.entries.forEach { mode ->
                        FilterChip(
                            selected = traceIpMode == mode,
                            enabled = !state.isRunningTraceroute,
                            onClick = { traceIpMode = mode },
                            label = { Text(mode.label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("tools_traceroute_mode_${mode.name.lowercase()}"),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.tools_traceroute_hops_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    listOf(8, 15, 25).forEach { h ->
                        FilterChip(
                            selected = traceMaxHops == h,
                            enabled = !state.isRunningTraceroute,
                            onClick = { traceMaxHops = h },
                            label = { Text("$h 跳") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("tools_traceroute_hops_$h"),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onRunTraceroute(traceTarget, traceMaxHops, traceIpMode) },
                        enabled = !state.isRunningTraceroute && traceTarget.isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tools_traceroute_button"),
                    ) {
                        if (state.isRunningTraceroute) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.tools_traceroute_running))
                        } else {
                            Text(stringResource(R.string.tools_traceroute_btn))
                        }
                    }
                    state.tracerouteResult?.let { res ->
                        IconButton(onClick = { onCopyText(res.output) }) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy),
                            )
                        }
                    }
                }
                AnimatedVisibility(visible = state.tracerouteResult != null) {
                    state.tracerouteResult?.let { res ->
                        val badgeColor = if (res.success) StatusSuccess else StatusError
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "${res.methodLabel}" + (res.durationMs?.let { " · $it ms" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor,
                                )
                                Surface(
                                    color = ConsoleBackground,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 100.dp, max = 300.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .verticalScroll(rememberScrollState())
                                            .horizontalScroll(rememberScrollState())
                                            .padding(12.dp),
                                    ) {
                                        Text(
                                            text = res.output,
                                            style = MonoCodeStyle,
                                            color = ConsoleText,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                SelectionContainer {
                    Text(
                        text = stringResource(R.string.tools_traceroute_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // CIDR <-> Subnet mask converter
        item {
            ToolCard(
                icon = Icons.Filled.Tune,
                title = stringResource(R.string.tools_cidr_card_title),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = cidrPrefix,
                        onValueChange = { input ->
                            val digits = input.filter { it.isDigit() }.take(2)
                            cidrPrefix = digits
                            val num = digits.toIntOrNull()
                            if (num != null && num in 1..32) {
                                subnetMask = IpValidator.prefixToSubnetMask(num)
                            }
                        },
                        label = { Text(stringResource(R.string.tools_cidr_prefix_label)) },
                        prefix = { Text("/") },
                        textStyle = MonoValueStyle,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.85f),
                    )
                    OutlinedTextField(
                        value = subnetMask,
                        onValueChange = { input ->
                            subnetMask = input
                            IpValidator.subnetMaskToPrefix(input)?.let { p ->
                                cidrPrefix = p.toString()
                            }
                        },
                        label = { Text(stringResource(R.string.tools_cidr_mask_label)) },
                        textStyle = MonoValueStyle,
                        singleLine = true,
                        modifier = Modifier.weight(1.4f),
                    )
                }
            }
        }

        // Read-only route table dump
        item {
            ToolCard(
                icon = Icons.Filled.Route,
                title = stringResource(R.string.tools_route_dump_title),
            ) {
                Text(
                    text = stringResource(R.string.tools_route_dump_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onDumpRoutes,
                        enabled = !state.isDumpingRoutes,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dump_routes_button"),
                    ) {
                        if (state.isDumpingRoutes) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("${stringResource(R.string.tools_route_dump_btn)} (${state.selectedInterfaceName})")
                    }
                    if (state.routeDumpText.isNotBlank()) {
                        IconButton(onClick = { onCopyText(state.routeDumpText) }) {
                            Icon(
                                imageVector = Icons.Filled.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy),
                            )
                        }
                    }
                }
                AnimatedVisibility(visible = state.routeDumpText.isNotBlank()) {
                    Surface(
                        color = ConsoleBackground,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 100.dp, max = 300.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState())
                                .padding(12.dp),
                        ) {
                            SelectionContainer {
                                Text(
                                    text = state.routeDumpText,
                                    style = MonoCodeStyle,
                                    color = ConsoleText,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Usage notes
        item {
            ToolCard(
                icon = Icons.Filled.Info,
                title = stringResource(R.string.tools_note_title),
            ) {
                SelectionContainer {
                    Text(
                        text = stringResource(R.string.tools_note_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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
    icon: androidx.compose.ui.graphics.vector.ImageVector,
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


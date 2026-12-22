package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.example.core.IpValidator
import com.example.core.RootStatus
import com.example.core.TracerouteIpMode
import com.example.core.WebAccessChecker
import com.example.core.WebCheckFamilyResult
import com.example.core.WebCheckIpMode
import com.example.core.WebCheckResult
import com.example.ui.MainUiState
import com.example.ui.components.NativeScrollContainer
import com.example.ui.components.RootStatusBadge
import com.example.ui.theme.ConsoleBackground
import com.example.ui.theme.ConsoleText
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.MonoValueStyle
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun ToolsScreen(
    state: MainUiState,
    onCheckRoot: () -> Unit,
    onRestoreDhcp: () -> Unit,
    onPreviewDhcpScript: () -> Unit,
    onPingTest: (String) -> Unit,
    onRunWebAccessCheck: (String, WebCheckIpMode) -> Unit,
    onRunNslookup: (String, String) -> Unit,
    onRunTraceroute: (String, Int, TracerouteIpMode) -> Unit,
    onDumpRoutes: () -> Unit,
    onCopyText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = state.activeSnapshot
    var pingTarget by remember { mutableStateOf("") }
    var webCheckUrl by remember { mutableStateOf(WebAccessChecker.DEFAULT_TEST_URL) }
    var webCheckMode by remember { mutableStateOf(WebCheckIpMode.BOTH) }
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
                text = stringResource(R.string.tools_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )

            // Root status card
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
                    RootStatus.CHECKING -> stringResource(R.string.tools_root_hint_checking)
                    RootStatus.GRANTED -> stringResource(R.string.tools_root_hint_granted)
                    RootStatus.DENIED_OR_MISSING -> stringResource(R.string.tools_root_hint_denied)
                }
                SelectionContainer {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // DHCP recovery card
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
                        Text(stringResource(R.string.tools_reset_iface_btn, state.selectedInterfaceName))
                    }
                }
            }

            // Gateway Connectivity test
            ToolCard(
                icon = Icons.Filled.NetworkCheck,
                title = stringResource(R.string.tools_ping_card_title),
            ) {
                OutlinedTextField(
                    value = pingTarget,
                    onValueChange = { pingTarget = it },
                    label = { Text(stringResource(R.string.tools_ping_host_label)) },
                    placeholder = { Text(stringResource(R.string.tools_ping_host_hint)) },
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
                            label = { Text(stringResource(R.string.tools_ping_chip_cur_v4)) },
                        )
                    }
                    if (active.ipv6Gateway.isNotBlank()) {
                        AssistChip(
                            onClick = { pingTarget = active.ipv6Gateway },
                            label = { Text(stringResource(R.string.tools_ping_chip_cur_v6)) },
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
                                    val statusLabel = stringResource(
                                        if (res.success) R.string.tools_ping_status_reachable else R.string.tools_ping_status_unreachable,
                                    )
                                    Text(
                                        text = "${res.target} · $statusLabel" +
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

            // Web access check card (pure Socket/TLS HTTP HEAD, no curl/wget required)
            WebAccessCheckToolCard(
                url = webCheckUrl,
                onUrlChange = { webCheckUrl = it },
                mode = webCheckMode,
                onModeChange = { webCheckMode = it },
                isRunning = state.isCheckingWebAccess,
                result = state.webCheckResult,
                onRun = { onRunWebAccessCheck(webCheckUrl, webCheckMode) },
                onCopyText = onCopyText,
            )

            // nslookup card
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
                    placeholder = { Text(stringResource(R.string.tools_nslookup_server_hint)) },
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
                        label = { Text(stringResource(R.string.tools_nslookup_chip_system_default)) },
                    )
                    active.ipv4DnsServers.distinct().forEach { dns ->
                        if (addedServers.add(dns)) {
                            AssistChip(
                                onClick = { nsServer = dns },
                                label = { Text(stringResource(R.string.tools_nslookup_chip_cur_v4, dns)) },
                            )
                        }
                    }
                    active.ipv6DnsServers.distinct().forEach { dns ->
                        if (addedServers.add(dns)) {
                            AssistChip(
                                onClick = { nsServer = dns },
                                label = { Text(stringResource(R.string.tools_nslookup_chip_cur_v6, dns)) },
                            )
                        }
                    }
                    if (active.ipv4Gateway.isNotBlank() && addedServers.add(active.ipv4Gateway)) {
                        AssistChip(
                            onClick = { nsServer = active.ipv4Gateway },
                            label = { Text(stringResource(R.string.tools_nslookup_chip_gw_v4, active.ipv4Gateway)) },
                        )
                    }
                    if (active.ipv6Gateway.isNotBlank() && addedServers.add(active.ipv6Gateway)) {
                        AssistChip(
                            onClick = { nsServer = active.ipv6Gateway },
                            label = { Text(stringResource(R.string.tools_nslookup_chip_gw_v6, active.ipv6Gateway)) },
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

            // traceroute card
            ToolCard(
                icon = Icons.Filled.Timeline,
                title = stringResource(R.string.tools_traceroute_title),
            ) {
                OutlinedTextField(
                    value = traceTarget,
                    onValueChange = { traceTarget = it },
                    label = { Text(stringResource(R.string.tools_traceroute_target_label)) },
                    placeholder = { Text(stringResource(R.string.tools_traceroute_target_hint)) },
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
                            label = { Text(stringResource(R.string.tools_ping_chip_cur_v4)) },
                        )
                    }
                    if (active.ipv6Gateway.isNotBlank()) {
                        AssistChip(
                            onClick = { traceTarget = active.ipv6Gateway },
                            label = { Text(stringResource(R.string.tools_ping_chip_cur_v6)) },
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
                        text = stringResource(R.string.tools_traceroute_mode_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TracerouteIpMode.entries.forEach { mode ->
                        FilterChip(
                            selected = traceIpMode == mode,
                            enabled = !state.isRunningTraceroute,
                            onClick = { traceIpMode = mode },
                            label = { Text(stringResource(mode.labelRes)) },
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
                            label = { Text(stringResource(R.string.tools_traceroute_hops_value, h)) },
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

            // CIDR <-> Subnet mask converter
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

            // Read-only route table dump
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
                        Text(
                            stringResource(
                                R.string.tools_route_dump_btn_iface,
                                stringResource(R.string.tools_route_dump_btn),
                                state.selectedInterfaceName,
                            ),
                        )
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

            // Usage notes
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
private fun WebAccessCheckToolCard(
    url: String,
    onUrlChange: (String) -> Unit,
    mode: WebCheckIpMode,
    onModeChange: (WebCheckIpMode) -> Unit,
    isRunning: Boolean,
    result: WebCheckResult?,
    onRun: () -> Unit,
    onCopyText: (String) -> Unit,
) {
    var showHeaders by remember { mutableStateOf(false) }

    LaunchedEffect(result?.checkedAt) {
        showHeaders = false
    }

    ToolCard(
        icon = Icons.Filled.Language,
        title = stringResource(R.string.tools_web_check_title),
    ) {
        OutlinedTextField(
            value = url,
            onValueChange = onUrlChange,
            label = { Text(stringResource(R.string.tools_web_check_url_label)) },
            placeholder = { Text(stringResource(R.string.tools_web_check_url_hint)) },
            textStyle = MonoValueStyle,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tools_web_check_url_input"),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                "https://www.google.com",
                "https://www.youtube.com",
                "https://github.com",
                "https://www.baidu.com",
                "https://www.cloudflare.com",
            ).forEach { preset ->
                AssistChip(
                    onClick = { onUrlChange(preset) },
                    label = { Text(preset.removePrefix("https://")) },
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
                text = stringResource(R.string.tools_web_check_mode_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WebCheckIpMode.entries.forEach { entry ->
                FilterChip(
                    selected = mode == entry,
                    enabled = !isRunning,
                    onClick = { onModeChange(entry) },
                    label = { Text(stringResource(entry.labelRes)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier.testTag("tools_web_check_mode_${entry.name.lowercase()}"),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onRun,
                enabled = !isRunning && url.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .testTag("tools_web_check_button"),
            ) {
                if (isRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.tools_web_check_running))
                } else {
                    Text(stringResource(R.string.tools_web_check_btn))
                }
            }
            if (result != null && result.results.any { it.rawHeaders.isNotBlank() || !it.errorMessage.isNullOrBlank() }) {
                IconButton(
                    onClick = {
                        val copyBlock = buildString {
                            appendLine("URL: ${result.url}")
                            if (result.dnsSummary.isNotBlank()) appendLine("DNS: ${result.dnsSummary}")
                            result.results.forEachIndexed { idx, r ->
                                if (idx > 0) appendLine()
                                appendLine("=== ${r.family.label} ===")
                                if (!r.resolvedIp.isNullOrBlank()) appendLine("IP: ${r.resolvedIp}")
                                if (r.durationMs != null) appendLine("Elapsed: ${r.durationMs} ms")
                                if (r.rawHeaders.isNotBlank()) {
                                    appendLine(r.rawHeaders)
                                } else if (!r.errorMessage.isNullOrBlank()) {
                                    appendLine(r.errorMessage)
                                }
                            }
                        }.trimEnd()
                        onCopyText(copyBlock)
                    },
                    modifier = Modifier.testTag("tools_web_check_copy_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = stringResource(R.string.action_copy),
                    )
                }
            }
        }
        AnimatedVisibility(visible = result != null) {
            result?.let { res ->
                val overallColor = when {
                    res.overallSuccess -> StatusSuccess
                    res.partialSuccess -> StatusWarning
                    else -> StatusError
                }
                val overallIcon = when {
                    res.overallSuccess -> Icons.Filled.CheckCircle
                    res.partialSuccess -> Icons.Filled.Warning
                    else -> Icons.Filled.Cancel
                }
                val overallText = stringResource(
                    when {
                        res.overallSuccess -> R.string.tools_web_check_overall_ok
                        res.partialSuccess -> R.string.tools_web_check_overall_partial
                        else -> R.string.tools_web_check_overall_fail
                    },
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        color = overallColor.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, overallColor.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = overallIcon,
                                contentDescription = null,
                                tint = overallColor,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = overallText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = overallColor,
                            )
                        }
                    }

                    if (res.dnsSummary.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            SelectionContainer {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Dns,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.tools_web_check_dns_label, res.dnsSummary),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    res.results.forEach { familyRes ->
                        WebCheckFamilyTile(familyRes)
                    }

                    if (res.results.any { it.rawHeaders.isNotBlank() }) {
                        TextButton(
                            onClick = { showHeaders = !showHeaders },
                            modifier = Modifier.testTag("tools_web_check_toggle_headers"),
                        ) {
                            Icon(
                                imageVector = if (showHeaders) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(
                                    if (showHeaders) R.string.tools_web_check_headers_hide
                                    else R.string.tools_web_check_headers_show,
                                ),
                            )
                        }
                        AnimatedVisibility(visible = showHeaders) {
                            Surface(
                                color = ConsoleBackground,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 80.dp, max = 280.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .verticalScroll(rememberScrollState())
                                        .horizontalScroll(rememberScrollState())
                                        .padding(12.dp),
                                ) {
                                    SelectionContainer {
                                        val headersText = res.results
                                            .filter { it.rawHeaders.isNotBlank() }
                                            .joinToString("\n\n") { item ->
                                                "=== ${item.family.label} (${item.resolvedIp.orEmpty()}) ===\n${item.rawHeaders}"
                                            }
                                        Text(
                                            text = headersText,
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
        SelectionContainer {
            Text(
                text = stringResource(R.string.tools_web_check_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun WebCheckFamilyTile(item: WebCheckFamilyResult) {
    val accent = when {
        item.success -> StatusSuccess
        item.statusCode != null -> StatusWarning
        else -> StatusError
    }
    val statusBadge = when {
        item.success -> stringResource(R.string.tools_web_check_status_ok)
        item.statusCode != null -> stringResource(R.string.tools_web_check_status_http, item.statusCode)
        else -> stringResource(R.string.tools_web_check_status_fail)
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        SelectionContainer {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = item.family.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        item.durationMs?.let { ms ->
                            Text(
                                text = "$ms ms",
                                style = MonoValueStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Surface(
                        color = accent.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = statusBadge,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                if (!item.resolvedIp.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.tools_web_check_ip_label, item.resolvedIp),
                        style = MonoValueStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!item.serverHeader.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.tools_web_check_server_label, item.serverHeader),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!item.locationHeader.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.tools_web_check_location_label, item.locationHeader),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!item.errorMessage.isNullOrBlank()) {
                    Text(
                        text = item.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusError,
                    )
                }
            }
        }
    }
}

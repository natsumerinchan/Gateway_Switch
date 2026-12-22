package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.GatewayCommandBuilder
import com.example.core.GatewayProfile
import com.example.core.InterfaceSnapshot
import com.example.core.IpValidator
import com.example.ui.components.NativeScrollContainer
import com.example.ui.theme.MonoValueStyle
import com.example.ui.theme.ProfileTagColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileEditorScreen(
    initial: GatewayProfile,
    availableInterfaces: List<InterfaceSnapshot>,
    currentSnapshot: InterfaceSnapshot,
    currentWifiSsid: String? = null,
    showBackgroundKeepAliveHint: Boolean = false,
    onOpenKeepAliveSettings: (() -> Unit)? = null,
    onSave: (GatewayProfile) -> Unit,
    onPreviewScript: (GatewayProfile) -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)

    var name by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.name) }
    var description by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.description) }
    var iface by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.interfaceName) }
    var keepCurrentIpv4 by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.keepCurrentIpv4) }
    var ipv4Address by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.ipv4Address) }
    var ipv4PrefixText by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.ipv4Prefix.toString()) }
    var ipv4Gateway by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.ipv4Gateway) }
    var ipv4Dns by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.ipv4Dns) }
    var ipv6Enabled by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.ipv6Enabled) }
    var ipv6Gateway by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.ipv6Gateway) }
    var ipv6Dns by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.ipv6Dns) }
    var wifiSsidMatchEnabled by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.wifiSsidMatchEnabled) }
    var matchedWifiSsids by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.matchedWifiSsids) }
    var autoRestoreDhcpOnDisconnect by remember(initial.id, initial.updatedAt) { mutableStateOf(initial.autoRestoreDhcpOnDisconnect) }
    var colorTag by remember(initial.id, initial.updatedAt) { mutableIntStateOf(initial.colorTag) }
    var validationErrors by remember { mutableStateOf<List<String>>(emptyList()) }

    val buildDraft: () -> GatewayProfile = {
        initial.copy(
            name = name.trim(),
            description = description.trim(),
            interfaceName = iface.trim(),
            keepCurrentIpv4 = keepCurrentIpv4,
            ipv4Address = ipv4Address.trim(),
            ipv4Prefix = ipv4PrefixText.toIntOrNull() ?: -1,
            ipv4Gateway = ipv4Gateway.trim(),
            ipv4Dns = ipv4Dns.trim(),
            ipv6Enabled = ipv6Enabled,
            ipv6Gateway = ipv6Gateway.trim(),
            ipv6Dns = ipv6Dns.trim(),
            wifiSsidMatchEnabled = wifiSsidMatchEnabled,
            matchedWifiSsids = matchedWifiSsids.trim(),
            autoRestoreDhcpOnDisconnect = wifiSsidMatchEnabled && autoRestoreDhcpOnDisconnect,
            colorTag = colorTag,
        )
    }

    val selectedIfaces = IpValidator.parseInterfaceList(iface)
    val isAutoMode = selectedIfaces.size == 1 &&
        GatewayCommandBuilder.isAutoInterface(selectedIfaces.first())

    val interfaceChoices = remember(availableInterfaces, initial.interfaceName) {
        val initialManual = IpValidator.parseInterfaceList(initial.interfaceName)
            .filterNot { GatewayCommandBuilder.isAutoInterface(it) }
        (listOf(GatewayCommandBuilder.AUTO_INTERFACE) +
            availableInterfaces.map { it.interfaceName } +
            initialManual +
            listOf("wlan0", "eth0")).distinct()
    }

    val context = LocalContext.current
    val prefixInt = ipv4PrefixText.toIntOrNull()
    val subnetHint = if (prefixInt != null && prefixInt in 1..32) {
        stringResource(R.string.editor_subnet_mask_value, IpValidator.prefixToSubnetMask(prefixInt))
    } else {
        stringResource(R.string.editor_subnet_mask_hint)
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("editor_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                title = {
                    Text(
                        text = if (initial.id == 0L) {
                            stringResource(R.string.editor_title_new)
                        } else {
                            stringResource(R.string.editor_title_edit)
                        },
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            val draft = buildDraft()
                            val errs = IpValidator.validateProfileMessages(draft).map { it.resolve(context) }
                            if (errs.isEmpty()) {
                                validationErrors = emptyList()
                                onPreviewScript(draft)
                            } else {
                                validationErrors = errs
                            }
                        },
                        modifier = Modifier.testTag("editor_preview_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Terminal,
                            contentDescription = stringResource(R.string.action_preview_script),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            NativeScrollContainer(
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 680.dp)
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // Import current network banner button
                        OutlinedButton(
                        onClick = {
                            if (!isAutoMode && selectedIfaces.size <= 1) {
                                iface = currentSnapshot.interfaceName
                            }
                            if (currentSnapshot.ipv4Address.isNotBlank()) {
                                ipv4Address = currentSnapshot.ipv4Address
                                ipv4PrefixText = currentSnapshot.ipv4Prefix.toString()
                            }
                            if (currentSnapshot.ipv4Gateway.isNotBlank()) {
                                ipv4Gateway = currentSnapshot.ipv4Gateway
                            }
                            if (currentSnapshot.ipv4DnsServers.isNotEmpty()) {
                                ipv4Dns = currentSnapshot.ipv4DnsServers.joinToString(", ")
                            }
                            if (currentSnapshot.ipv6Gateway.isNotBlank() || currentSnapshot.ipv6DnsServers.isNotEmpty()) {
                                ipv6Enabled = true
                                ipv6Gateway = currentSnapshot.ipv6Gateway
                                ipv6Dns = currentSnapshot.ipv6DnsServers.joinToString(", ")
                            }
                            validationErrors = emptyList()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("editor_import_current_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                R.string.tools_import_current_iface,
                                stringResource(R.string.editor_import_current),
                                currentSnapshot.interfaceName,
                            ),
                        )
                    }

                    // Validation errors card
                    AnimatedVisibility(visible = validationErrors.isNotEmpty()) {
                        Card(
                            shape = MaterialTheme.shapes.medium,
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.editor_validation_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                                validationErrors.forEach { msg ->
                                    Text(
                                        text = "• $msg",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                        }
                    }

                    // Section 1: Basic Info
                    EditorSectionCard(title = stringResource(R.string.editor_section_basic)) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text(stringResource(R.string.editor_field_name)) },
                            placeholder = { Text(stringResource(R.string.editor_field_name_hint)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("editor_name_input"),
                        )
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            label = { Text(stringResource(R.string.editor_field_desc)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = iface,
                            onValueChange = { iface = it },
                            label = { Text(stringResource(R.string.editor_field_iface)) },
                            textStyle = MonoValueStyle,
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("editor_interface_input"),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            interfaceChoices.forEach { choice ->
                                val isAutoChip = choice == GatewayCommandBuilder.AUTO_INTERFACE
                                val isSelected = if (isAutoChip) {
                                    isAutoMode
                                } else {
                                    !isAutoMode && selectedIfaces.contains(choice)
                                }
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        if (isAutoChip) {
                                            iface = GatewayCommandBuilder.AUTO_INTERFACE
                                        } else {
                                            val currentManual = if (isAutoMode) {
                                                emptyList()
                                            } else {
                                                selectedIfaces.filterNot {
                                                    GatewayCommandBuilder.isAutoInterface(it)
                                                }
                                            }
                                            val next = if (currentManual.contains(choice)) {
                                                if (currentManual.size > 1) {
                                                    currentManual - choice
                                                } else {
                                                    currentManual
                                                }
                                            } else {
                                                currentManual + choice
                                            }
                                            iface = next.joinToString(", ")
                                        }
                                    },
                                    leadingIcon = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    label = {
                                        if (isAutoChip) {
                                            Text(stringResource(R.string.editor_iface_auto_label))
                                        } else {
                                            Text(choice, style = MonoValueStyle)
                                        }
                                    },
                                    modifier = if (isAutoChip) {
                                        Modifier.testTag("editor_iface_auto_chip")
                                    } else {
                                        Modifier.testTag("editor_iface_chip_$choice")
                                    },
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.editor_field_iface_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.editor_section_color),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProfileTagColors.forEachIndexed { idx, color ->
                                val selected = colorTag == idx
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(color)
                                        .then(
                                            if (selected) {
                                                Modifier.border(2.5.dp, MaterialTheme.colorScheme.onBackground, CircleShape)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .clickable { colorTag = idx },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = stringResource(R.string.editor_color_selected_desc),
                                            tint = Color(0xFF062020),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Section 2: IPv4 Config
                    EditorSectionCard(title = stringResource(R.string.editor_section_ipv4)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.editor_keep_ipv4_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(R.string.editor_keep_ipv4_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = keepCurrentIpv4,
                                onCheckedChange = { keepCurrentIpv4 = it },
                                modifier = Modifier.testTag("editor_keep_ipv4_switch"),
                            )
                        }

                        AnimatedVisibility(visible = !keepCurrentIpv4) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    OutlinedTextField(
                                        value = ipv4Address,
                                        onValueChange = { ipv4Address = it },
                                        label = { Text(stringResource(R.string.editor_field_ipv4_addr)) },
                                        placeholder = { Text("192.168.1.120") },
                                        textStyle = MonoValueStyle,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                        singleLine = true,
                                        modifier = Modifier
                                            .weight(2f)
                                            .testTag("editor_ipv4_addr_input"),
                                    )
                                    OutlinedTextField(
                                        value = ipv4PrefixText,
                                        onValueChange = { value ->
                                            if (value.all { it.isDigit() } && value.length <= 2) {
                                                ipv4PrefixText = value
                                            }
                                        },
                                        label = { Text(stringResource(R.string.editor_cidr_label)) },
                                        placeholder = { Text("24") },
                                        textStyle = MonoValueStyle,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        modifier = Modifier.weight(0.9f),
                                    )
                                }
                                Text(
                                    text = subnetHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        OutlinedTextField(
                            value = ipv4Gateway,
                            onValueChange = { ipv4Gateway = it },
                            label = { Text(stringResource(R.string.editor_field_ipv4_gw)) },
                            placeholder = { Text(stringResource(R.string.editor_ipv4_gw_hint)) },
                            textStyle = MonoValueStyle,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("editor_ipv4_gw_input"),
                        )

                        OutlinedTextField(
                            value = ipv4Dns,
                            onValueChange = { ipv4Dns = it },
                            label = { Text(stringResource(R.string.editor_field_ipv4_dns)) },
                            placeholder = { Text("223.5.5.5, 119.29.29.29") },
                            textStyle = MonoValueStyle,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("editor_ipv4_dns_input"),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AssistChip(
                                onClick = { ipv4Dns = "223.5.5.5, 223.6.6.6" },
                                label = { Text(stringResource(R.string.editor_dns_preset_ali)) },
                            )
                            AssistChip(
                                onClick = { ipv4Dns = "119.29.29.29, 182.254.116.116" },
                                label = { Text(stringResource(R.string.editor_dns_preset_tencent)) },
                            )
                            AssistChip(
                                onClick = { ipv4Dns = "1.1.1.1, 8.8.8.8" },
                                label = { Text(stringResource(R.string.editor_dns_preset_cf_google)) },
                            )
                            if (ipv4Gateway.isNotBlank()) {
                                AssistChip(
                                    onClick = { ipv4Dns = ipv4Gateway.trim() },
                                    label = { Text(stringResource(R.string.editor_dns_preset_same_gw)) },
                                )
                            }
                        }
                    }

                    // Section 3: IPv6 Config
                    EditorSectionCard(title = stringResource(R.string.editor_section_ipv6)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.editor_enable_ipv6_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(R.string.editor_enable_ipv6_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = ipv6Enabled,
                                onCheckedChange = { ipv6Enabled = it },
                                modifier = Modifier.testTag("editor_ipv6_switch"),
                            )
                        }

                        AnimatedVisibility(visible = ipv6Enabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = ipv6Gateway,
                                    onValueChange = { ipv6Gateway = it },
                                    label = { Text(stringResource(R.string.editor_field_ipv6_gw)) },
                                    placeholder = { Text("fe80::1") },
                                    textStyle = MonoValueStyle,
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("editor_ipv6_gw_input"),
                                )
                                OutlinedTextField(
                                    value = ipv6Dns,
                                    onValueChange = { ipv6Dns = it },
                                    label = { Text(stringResource(R.string.editor_field_ipv6_dns)) },
                                    placeholder = { Text("2400:3200::1, 2402:4e00::") },
                                    textStyle = MonoValueStyle,
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("editor_ipv6_dns_input"),
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    AssistChip(
                                        onClick = { ipv6Dns = "2400:3200::1, 2400:3200:baba::1" },
                                        label = { Text(stringResource(R.string.editor_ipv6_dns_preset_ali)) },
                                    )
                                    AssistChip(
                                        onClick = { ipv6Dns = "2402:4e00::, 2402:4e00:1::" },
                                        label = { Text(stringResource(R.string.editor_ipv6_dns_preset_tencent)) },
                                    )
                                    AssistChip(
                                        onClick = { ipv6Dns = "2606:4700:4700::1111, 2001:4860:4860::8888" },
                                        label = { Text(stringResource(R.string.editor_dns_preset_cf_google)) },
                                    )
                                }
                            }
                        }
                    }

                    // Section 4: Wi-Fi SSID Match & Disconnect Auto-DHCP
                    EditorSectionCard(title = stringResource(R.string.editor_section_wifi_match)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.editor_wifi_match_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(R.string.editor_wifi_match_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = wifiSsidMatchEnabled,
                                onCheckedChange = { wifiSsidMatchEnabled = it },
                                modifier = Modifier.testTag("editor_wifi_match_switch"),
                            )
                        }

                        AnimatedVisibility(visible = wifiSsidMatchEnabled) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = matchedWifiSsids,
                                    onValueChange = { matchedWifiSsids = it },
                                    label = { Text(stringResource(R.string.editor_field_wifi_ssid)) },
                                    placeholder = { Text(stringResource(R.string.editor_field_wifi_ssid_hint)) },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("editor_wifi_ssid_input"),
                                )
                                if (!currentWifiSsid.isNullOrBlank()) {
                                    AssistChip(
                                        onClick = {
                                            val existing = IpValidator.parseSsidList(matchedWifiSsids)
                                            matchedWifiSsids = if (existing.contains(currentWifiSsid)) {
                                                existing.joinToString(", ")
                                            } else {
                                                (existing + currentWifiSsid).joinToString(", ")
                                            }
                                        },
                                        label = { Text(stringResource(R.string.editor_insert_current_wifi, currentWifiSsid)) },
                                        modifier = Modifier.testTag("editor_insert_current_wifi_chip"),
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.editor_wifi_auto_dhcp_title),
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                        Text(
                                            text = stringResource(R.string.editor_wifi_auto_dhcp_desc),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Switch(
                                        checked = autoRestoreDhcpOnDisconnect,
                                        onCheckedChange = { autoRestoreDhcpOnDisconnect = it },
                                        modifier = Modifier.testTag("editor_wifi_auto_dhcp_switch"),
                                    )
                                }
                                Text(
                                    text = stringResource(R.string.editor_wifi_match_note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                )
                                if (showBackgroundKeepAliveHint) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("editor_wifi_keepalive_hint_card"),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.ErrorOutline,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.editor_wifi_keepalive_hint_title),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                )
                                                Text(
                                                    text = stringResource(R.string.editor_wifi_keepalive_hint_desc),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.9f),
                                                )
                                            }
                                            if (onOpenKeepAliveSettings != null) {
                                                TextButton(
                                                    onClick = onOpenKeepAliveSettings,
                                                    modifier = Modifier.testTag("editor_wifi_keepalive_goto_button"),
                                                ) {
                                                    Text(stringResource(R.string.editor_wifi_keepalive_hint_btn))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bottom Save + Preview buttons
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                val draft = buildDraft()
                                val errs = IpValidator.validateProfileMessages(draft).map { it.resolve(context) }
                                if (errs.isEmpty()) {
                                    validationErrors = emptyList()
                                    onPreviewScript(draft)
                                } else {
                                    validationErrors = errs
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp),
                        ) {
                            Icon(Icons.Filled.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_preview_script))
                        }
                        Button(
                            onClick = {
                                val draft = buildDraft()
                                val errs = IpValidator.validateProfileMessages(draft).map { it.resolve(context) }
                                if (errs.isEmpty()) {
                                    validationErrors = emptyList()
                                    onSave(draft)
                                } else {
                                    validationErrors = errs
                                }
                            },
                            modifier = Modifier
                                .weight(1.3f)
                                .height(50.dp)
                                .testTag("editor_save_button"),
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_save), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
}

@Composable
private fun EditorSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.GatewayCommandBuilder
import com.example.core.GatewayProfile
import com.example.core.InterfaceSnapshot
import com.example.core.IpValidator
import com.example.core.Ipv6AddressInfo
import com.example.core.Ipv6AddressScope
import com.example.core.MacAddressMode
import com.example.core.NetworkInspector
import com.example.core.PublicIpState
import com.example.ui.MainUiState
import com.example.ui.components.MetricCell
import com.example.ui.components.NativeScrollContainer
import com.example.ui.components.NetworkTopologyCanvas
import com.example.ui.components.RootStatusBadge
import com.example.ui.components.SmallTagPill
import com.example.ui.theme.MonoValueStyle
import com.example.ui.theme.ProfileTagColors
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SwitchboardScreen(
    state: MainUiState,
    onCheckRoot: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onRefreshPublicIps: () -> Unit,
    onSelectInterface: (String) -> Unit,
    onSaveCurrentAsProfile: () -> Unit,
    onCreateNewProfile: () -> Unit,
    onRestoreDhcp: () -> Unit,
    onApplyProfile: (GatewayProfile) -> Unit,
    onEditProfile: (GatewayProfile) -> Unit,
    onDuplicateProfile: (GatewayProfile) -> Unit,
    onDeleteProfile: (GatewayProfile) -> Unit,
    onPreviewScript: (GatewayProfile) -> Unit,
    onOpenWifiSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NativeScrollContainer(
        modifier = modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.app_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RootStatusBadge(
                    status = state.rootStatus,
                    onClick = onCheckRoot,
                )
                IconButton(
                    onClick = onRefreshNetwork,
                    modifier = Modifier.testTag("refresh_network_button"),
                ) {
                    if (state.isRefreshingNetwork) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.refresh_network_desc),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Hero Current Network Card
        CurrentNetworkHeroCard(
            interfaces = state.interfaces,
            active = state.activeSnapshot,
            publicIp = state.publicIp,
            lastUpdatedAt = state.lastNetworkUpdatedAt,
            isRealtimeMonitoring = state.isRealtimeMonitoring,
            currentWifiSsid = state.currentWifiSsid,
            isRestoringDhcp = state.isRestoringDhcp,
            onSelectInterface = onSelectInterface,
            onRefreshPublicIps = onRefreshPublicIps,
            onSaveCurrentAsProfile = onSaveCurrentAsProfile,
            onRestoreDhcp = onRestoreDhcp,
            onOpenWifiSettings = onOpenWifiSettings,
        )

        // Profiles Section Title + inline New Profile button (avoids floating FAB seam artifacts)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.profiles_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (state.profiles.isNotEmpty()) {
                    SmallTagPill(
                        text = "${state.profiles.size}",
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            FilledTonalButton(
                onClick = onCreateNewProfile,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.testTag("fab_new_profile"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.action_new_profile),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        // Empty state or profile list
        if (state.profiles.isEmpty()) {
            AnimatedVisibility(
                visible = true,
                enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            ) {
                EmptyProfilesCard(
                    onSaveCurrent = onSaveCurrentAsProfile,
                    onCreateNew = onCreateNewProfile,
                )
            }
        } else {
            state.profiles.forEach { profile ->
                GatewayProfileCard(
                    profile = profile,
                    activeInterfaceName = state.activeSnapshot.interfaceName,
                    currentWifiSsid = state.currentWifiSsid,
                    isApplying = state.applyingProfileId == profile.id,
                    isBusy = state.applyingProfileId != null || state.isRestoringDhcp,
                    onApply = { onApplyProfile(profile) },
                    onEdit = { onEditProfile(profile) },
                    onDuplicate = { onDuplicateProfile(profile) },
                    onDelete = { onDeleteProfile(profile) },
                    onPreviewScript = { onPreviewScript(profile) },
                )
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CurrentNetworkHeroCard(
    interfaces: List<InterfaceSnapshot>,
    active: InterfaceSnapshot,
    publicIp: PublicIpState,
    lastUpdatedAt: Long?,
    isRealtimeMonitoring: Boolean,
    currentWifiSsid: String?,
    isRestoringDhcp: Boolean,
    onSelectInterface: (String) -> Unit,
    onRefreshPublicIps: () -> Unit,
    onSaveCurrentAsProfile: () -> Unit,
    onRestoreDhcp: () -> Unit,
    onOpenWifiSettings: () -> Unit,
) {
    val gradientStart = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    val gradientEnd = MaterialTheme.colorScheme.surface
    val ipv6AddressList = remember(active.ipv6AddressDetails, active.ipv6Addresses) {
        active.ipv6AddressDetails.ifEmpty {
            active.ipv6Addresses.map { NetworkInspector.classifyIpv6Address(it) }
        }
    }
    val hasIpv6 = active.ipv6Gateway.isNotBlank() ||
        active.ipv6DnsServers.isNotEmpty() ||
        ipv6AddressList.isNotEmpty()
    val ifaceLower = active.interfaceName.lowercase()
    val isWired = ifaceLower.startsWith("eth") ||
        ifaceLower.startsWith("enp") ||
        ifaceLower.startsWith("enx") ||
        ifaceLower.startsWith("ens") ||
        ifaceLower.startsWith("eno") ||
        ifaceLower.startsWith("usb") ||
        ifaceLower.startsWith("rndis") ||
        ifaceLower.startsWith("lan")

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(colors = listOf(gradientStart, gradientEnd)),
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Card header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isWired) {
                                Icons.Filled.Lan
                            } else {
                                Icons.Filled.Wifi
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.current_network_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (active.isUp) StatusSuccess
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    ),
                            )
                            Text(
                                text = buildString {
                                    append(active.interfaceName)
                                    active.netId?.let { append(" · netId ").append(it) }
                                    append(" · ")
                                    append(
                                        stringResource(
                                            if (active.isUp) R.string.status_connected else R.string.status_disconnected,
                                        ),
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (hasIpv6) {
                    SmallTagPill(
                        text = stringResource(R.string.badge_dual_stack_ipv6),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }

            if (isRealtimeMonitoring || lastUpdatedAt != null || !currentWifiSsid.isNullOrBlank()) {
                val formattedTime = remember(lastUpdatedAt) {
                    lastUpdatedAt?.let {
                        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(it))
                    }
                }
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("realtime_monitor_status"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isRealtimeMonitoring) {
                        SmallTagPill(
                            text = "● ${stringResource(R.string.status_realtime_monitoring)}",
                            color = StatusSuccess,
                        )
                    }
                    if (!currentWifiSsid.isNullOrBlank()) {
                        SmallTagPill(
                            text = "Wi-Fi: $currentWifiSsid",
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (!isWired && active.isUp) {
                        when (active.macAddressMode) {
                            MacAddressMode.DEVICE -> SmallTagPill(
                                text = stringResource(R.string.mac_badge_device),
                                color = StatusSuccess,
                            )
                            MacAddressMode.RANDOMIZED -> SmallTagPill(
                                text = stringResource(R.string.mac_badge_randomized),
                                color = StatusWarning,
                            )
                            else -> Unit
                        }
                    }
                    if (formattedTime != null) {
                        Text(
                            text = stringResource(R.string.label_updated_at, formattedTime),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                    }
                }
            }

            if (!isWired && active.isUp && active.macAddressMode == MacAddressMode.RANDOMIZED) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StatusWarning.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("random_mac_warning_banner"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.banner_random_mac_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = StatusWarning,
                        )
                        Text(
                            text = stringResource(R.string.banner_random_mac_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (active.macAddress.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.dialog_random_mac_address, active.macAddress),
                                style = MonoValueStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DisableSelection {
                            OutlinedButton(
                                onClick = onOpenWifiSettings,
                                border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.55f)),
                                modifier = Modifier.testTag("banner_open_wifi_settings_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.action_open_wifi_settings),
                                    color = StatusWarning,
                                )
                            }
                        }
                    }
                }
            }

            // Interface selector chips when multiple interfaces detected
            if (interfaces.size > 1) {
                DisableSelection {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        interfaces.forEach { snap ->
                            FilterChip(
                                selected = snap.interfaceName == active.interfaceName,
                                onClick = { onSelectInterface(snap.interfaceName) },
                                label = {
                                    Text(
                                        text = snap.interfaceName,
                                        style = MonoValueStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize),
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                                ),
                            )
                        }
                    }
                }
            }

            // Animated route topology diagram (clearly distinguishes Device / Gateway / DNS)
            NetworkTopologyCanvas(
                isUp = active.isUp,
                hasIpv6 = hasIpv6,
                interfaceLabel = active.interfaceName,
                gatewayLabel = active.ipv4Gateway.ifBlank {
                    active.ipv6Gateway.ifBlank { stringResource(R.string.value_not_detected) }
                },
                dnsLabel = active.ipv4DnsServers.firstOrNull()
                    ?: active.ipv6DnsServers.firstOrNull()
                    ?: stringResource(R.string.value_not_detected),
                isWired = isWired,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

            // IPv4 grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MetricCell(
                        label = stringResource(R.string.label_ipv4_address),
                        value = if (active.ipv4Address.isNotBlank()) {
                            "${active.ipv4Address}/${active.ipv4Prefix}"
                        } else "",
                    )
                    if (active.systemIpv4Address.isNotBlank() &&
                        (active.systemIpv4Address != active.ipv4Address || active.systemIpv4Prefix != active.ipv4Prefix)
                    ) {
                        Text(
                            text = stringResource(
                                R.string.label_system_setting_value,
                                "${active.systemIpv4Address}/${active.systemIpv4Prefix}",
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MetricCell(
                        label = stringResource(R.string.label_ipv4_gateway),
                        value = active.ipv4Gateway,
                        accentColor = MaterialTheme.colorScheme.primary,
                    )
                    if (active.systemIpv4Gateway.isNotBlank() && active.systemIpv4Gateway != active.ipv4Gateway) {
                        Text(
                            text = stringResource(R.string.label_system_setting_value, active.systemIpv4Gateway),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.label_ipv4_dns),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (active.activeDnsOverrideNote.isNotBlank()) {
                        SmallTagPill(
                            text = active.activeDnsOverrideNote,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(
                    text = active.ipv4DnsServers.joinToString("  ·  ").ifBlank {
                        stringResource(R.string.value_not_detected)
                    },
                    style = MonoValueStyle,
                    color = if (active.ipv4DnsServers.isEmpty()) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                if (active.systemIpv4DnsServers.isNotEmpty() && active.systemIpv4DnsServers != active.ipv4DnsServers) {
                    Text(
                        text = stringResource(
                            R.string.label_system_setting_value,
                            active.systemIpv4DnsServers.joinToString(" · "),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    )
                }
            }

            // IPv6 section: all addresses (global, temporary, ULA, link-local) + gateway/DNS
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Ipv6AddressesSection(addresses = ipv6AddressList)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MetricCell(
                        label = stringResource(R.string.label_ipv6_gateway),
                        value = active.ipv6Gateway,
                        accentColor = MaterialTheme.colorScheme.secondary,
                    )
                    if (active.systemIpv6Gateway.isNotBlank() && active.systemIpv6Gateway != active.ipv6Gateway) {
                        Text(
                            text = stringResource(R.string.label_system_setting_value, active.systemIpv6Gateway),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MetricCell(
                        label = stringResource(R.string.label_ipv6_dns),
                        value = active.ipv6DnsServers.joinToString("\n"),
                        accentColor = MaterialTheme.colorScheme.secondary,
                    )
                    if (active.systemIpv6DnsServers.isNotEmpty() && active.systemIpv6DnsServers != active.ipv6DnsServers) {
                        Text(
                            text = stringResource(
                                R.string.label_system_setting_value,
                                active.systemIpv6DnsServers.joinToString(" · "),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        )
                    }
                }
            }

            // Public IPv4 / IPv6 exit address section (icanhazip.com)
            PublicIpSection(
                publicIp = publicIp,
                onRefresh = onRefreshPublicIps,
            )

            // Action row
            DisableSelection {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = onSaveCurrentAsProfile,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_current_network_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BookmarkAdd,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_save_current),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = onRestoreDhcp,
                        enabled = !isRestoringDhcp,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("restore_dhcp_button"),
                    ) {
                        if (isRestoringDhcp) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_restore_dhcp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun PublicIpSection(
    publicIp: PublicIpState,
    onRefresh: () -> Unit,
) {
    val noneText = stringResource(R.string.value_none)
    val fetchingText = stringResource(R.string.status_fetching)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("public_ip_section"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Public,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = stringResource(R.string.label_public_ip_section),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DisableSelection {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("refresh_public_ip_button"),
                ) {
                    if (publicIp.isFetching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.refresh_public_ip_desc),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.background.copy(alpha = 0.62f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PublicIpRow(
                    label = stringResource(R.string.label_public_ipv4),
                    value = publicIp.ipv4 ?: if (publicIp.isFetching) fetchingText else noneText,
                    isAvailable = publicIp.ipv4 != null,
                    isLoading = publicIp.isFetching && publicIp.ipv4 == null,
                    accentColor = MaterialTheme.colorScheme.primary,
                    compactMono = false,
                    testTag = "public_ipv4_value",
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                )
                PublicIpRow(
                    label = stringResource(R.string.label_public_ipv6),
                    value = publicIp.ipv6 ?: if (publicIp.isFetching) fetchingText else noneText,
                    isAvailable = publicIp.ipv6 != null,
                    isLoading = publicIp.isFetching && publicIp.ipv6 == null,
                    accentColor = MaterialTheme.colorScheme.secondary,
                    compactMono = true,
                    testTag = "public_ipv6_value",
                )
            }
        }
    }
}

@Composable
private fun PublicIpRow(
    label: String,
    value: String,
    isAvailable: Boolean,
    isLoading: Boolean,
    accentColor: Color,
    compactMono: Boolean,
    testTag: String,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = if (compactMono && isAvailable) {
                MonoValueStyle.copy(
                    fontSize = 10.5.sp,
                    lineHeight = 14.5.sp,
                    letterSpacing = (-0.25).sp,
                )
            } else {
                MonoValueStyle
            },
            color = when {
                isAvailable -> accentColor
                isLoading -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ipv6AddressesSection(
    addresses: List<Ipv6AddressInfo>,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.label_ipv6_address),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (addresses.isNotEmpty()) {
                SmallTagPill(
                    text = "${addresses.size}",
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
        if (addresses.isEmpty()) {
            Text(
                text = stringResource(R.string.value_not_detected),
                style = MonoValueStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            )
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.62f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("current_ipv6_addresses_list"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    addresses.forEachIndexed { index, info ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                        }
                        val scopeColor = when (info.scope) {
                            Ipv6AddressScope.GLOBAL -> MaterialTheme.colorScheme.primary
                            Ipv6AddressScope.GLOBAL_TEMP -> MaterialTheme.colorScheme.tertiary
                            Ipv6AddressScope.ULA -> MaterialTheme.colorScheme.secondary
                            Ipv6AddressScope.LINK_LOCAL -> MaterialTheme.colorScheme.onSurfaceVariant
                            Ipv6AddressScope.LOOPBACK -> MaterialTheme.colorScheme.onSurfaceVariant
                            Ipv6AddressScope.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                SmallTagPill(text = stringResource(info.scope.labelRes), color = scopeColor)
                                if (info.isTemporary && info.scope != Ipv6AddressScope.GLOBAL_TEMP) {
                                    SmallTagPill(
                                        text = stringResource(R.string.ipv6_flag_temporary),
                                        color = MaterialTheme.colorScheme.tertiary,
                                    )
                                }
                                if (info.isDeprecated) {
                                    SmallTagPill(
                                        text = stringResource(R.string.ipv6_flag_deprecated),
                                        color = StatusWarning,
                                    )
                                }
                                if (info.isTentative) {
                                    SmallTagPill(
                                        text = stringResource(R.string.ipv6_flag_tentative),
                                        color = StatusWarning,
                                    )
                                }
                            }
                            Text(
                                text = "${info.address}/${info.prefixLength}",
                                style = MonoValueStyle.copy(
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.5.sp,
                                    letterSpacing = (-0.25).sp,
                                ),
                                color = if (info.isDeprecated) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 2,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyProfilesCard(
    onSaveCurrent: () -> Unit,
    onCreateNew: () -> Unit,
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
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Router,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
            }
            Text(
                text = stringResource(R.string.profiles_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.profiles_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onSaveCurrent,
                    modifier = Modifier.testTag("empty_save_current_button"),
                ) {
                    Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_import_current))
                }
                Button(
                    onClick = onCreateNew,
                    modifier = Modifier.testTag("empty_create_profile_button"),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_new_profile))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GatewayProfileCard(
    profile: GatewayProfile,
    activeInterfaceName: String,
    currentWifiSsid: String?,
    isApplying: Boolean,
    isBusy: Boolean,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onPreviewScript: () -> Unit,
) {
    val accentColor = ProfileTagColors[profile.colorTag.coerceIn(0, ProfileTagColors.lastIndex)]
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_card_${profile.id}"),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(
            width = if (profile.isLastApplied) 1.5.dp else 1.dp,
            color = if (profile.isLastApplied) accentColor else MaterialTheme.colorScheme.outlineVariant,
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (profile.isLastApplied) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Top bar of card: Accent dot + Title + Overflow menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 4.dp, height = 28.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(accentColor),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = profile.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (profile.isLastApplied) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = stringResource(R.string.badge_applied),
                                tint = StatusSuccess,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    if (profile.description.isNotBlank()) {
                        Text(
                            text = profile.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("profile_menu_${profile.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.action_more_options),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_edit)) },
                            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_preview_script)) },
                            leadingIcon = { Icon(Icons.Filled.Terminal, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onPreviewScript()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_duplicate)) },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    Icons.Filled.DeleteOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }

            // Metadata pills row (wraps cleanly instead of clipping on narrow phones)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (profile.isLastApplied) {
                    SmallTagPill(text = stringResource(R.string.badge_applied), color = StatusSuccess)
                }
                val ifaceList = IpValidator.parseInterfaceList(profile.interfaceName)
                val ifaceBadge = when {
                    GatewayCommandBuilder.isAutoInterface(profile.interfaceName) ->
                        stringResource(R.string.badge_auto_iface_target, activeInterfaceName)
                    ifaceList.size > 1 ->
                        ifaceList.joinToString(" / ")
                    else ->
                        ifaceList.firstOrNull() ?: profile.interfaceName
                }
                SmallTagPill(text = ifaceBadge, color = accentColor)
                SmallTagPill(
                    text = if (profile.keepCurrentIpv4) {
                        stringResource(R.string.badge_route_dns_only)
                    } else {
                        stringResource(R.string.badge_full_config)
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (profile.ipv6Enabled && (profile.ipv6Gateway.isNotBlank() || profile.ipv6Dns.isNotBlank())) {
                    SmallTagPill(
                        text = stringResource(R.string.badge_ipv6),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                if (profile.wifiSsidMatchEnabled) {
                    val ssidList = IpValidator.parseSsidList(profile.matchedWifiSsids)
                    val matchedNow = IpValidator.matchesWifiSsid(profile, currentWifiSsid)
                    SmallTagPill(
                        text = stringResource(
                            R.string.badge_wifi_ssid,
                            ssidList.joinToString(" / ").ifBlank { stringResource(R.string.value_not_set) },
                        ),
                        color = if (matchedNow) StatusSuccess else MaterialTheme.colorScheme.tertiary,
                    )
                    if (profile.autoRestoreDhcpOnDisconnect) {
                        SmallTagPill(
                            text = stringResource(R.string.badge_wifi_auto_dhcp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Details grid
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        MetricCell(
                            label = stringResource(R.string.label_ipv4_address),
                            value = if (profile.keepCurrentIpv4) {
                                stringResource(R.string.value_keep_current)
                            } else if (profile.ipv4Address.isNotBlank()) {
                                "${profile.ipv4Address}/${profile.ipv4Prefix}"
                            } else stringResource(R.string.value_unmodified),
                            modifier = Modifier.weight(1f),
                        )
                        MetricCell(
                            label = stringResource(R.string.label_ipv4_gateway),
                            value = profile.ipv4Gateway.ifBlank { stringResource(R.string.value_unmodified) },
                            accentColor = accentColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (profile.ipv4Dns.isNotBlank()) {
                        MetricCell(
                            label = stringResource(R.string.label_ipv4_dns_short),
                            value = profile.ipv4Dns,
                        )
                    }
                    if (profile.ipv6Enabled && (profile.ipv6Gateway.isNotBlank() || profile.ipv6Dns.isNotBlank())) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        if (profile.ipv6Gateway.isNotBlank()) {
                            MetricCell(
                                label = stringResource(R.string.label_ipv6_gateway),
                                value = profile.ipv6Gateway,
                                accentColor = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        if (profile.ipv6Dns.isNotBlank()) {
                            MetricCell(
                                label = stringResource(R.string.label_ipv6_dns_short),
                                value = profile.ipv6Dns,
                                accentColor = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }

            // Bottom action bar (keeps Apply button crisp and strictly single-line)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    DisableSelection {
                        IconButton(onClick = onPreviewScript) {
                            Icon(
                                imageVector = Icons.Filled.Terminal,
                                contentDescription = stringResource(R.string.action_preview_script),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        IconButton(onClick = onEdit) {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = stringResource(R.string.action_edit),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    profile.lastAppliedAt?.let { ts ->
                        Text(
                            text = formatShortTime(ts),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }

                DisableSelection {
                    Button(
                        onClick = onApply,
                        enabled = !isBusy,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = Color(0xFF062020),
                        ),
                        modifier = Modifier.testTag("apply_profile_button_${profile.id}"),
                    ) {
                        if (isApplying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFF062020),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_applying),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        } else {
                            Icon(
                                imageVector = if (profile.isLastApplied) Icons.AutoMirrored.Filled.AltRoute else Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.action_apply_now),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun formatShortTime(epochMs: Long): String {
    val sdf = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    return stringResource(R.string.label_last_applied_time, sdf.format(Date(epochMs)))
}

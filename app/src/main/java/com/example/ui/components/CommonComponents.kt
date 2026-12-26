package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.RootStatus
import com.example.ui.theme.ConsoleBackground
import com.example.ui.theme.ConsoleText
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.MonoValueStyle
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun RootStatusBadge(
    status: RootStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (label, accent, icon) = when (status) {
        RootStatus.CHECKING -> Triple(
            stringResource(R.string.root_checking),
            MaterialTheme.colorScheme.secondary,
            Icons.Filled.Security,
        )
        RootStatus.GRANTED -> Triple(
            stringResource(R.string.root_granted),
            StatusSuccess,
            Icons.Filled.AdminPanelSettings,
        )
        RootStatus.DENIED_OR_MISSING -> Triple(
            stringResource(R.string.root_denied),
            StatusWarning,
            Icons.Filled.ErrorOutline,
        )
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .testTag("root_status_badge")
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (status == RootStatus.CHECKING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = accent,
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = stringResource(R.string.root_recheck_desc),
                    tint = accent,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun NetworkTopologyCanvas(
    isUp: Boolean,
    hasIpv6: Boolean,
    interfaceLabel: String = "wlan0",
    gatewayLabel: String = stringResource(R.string.value_not_detected_short),
    dnsLabel: String = stringResource(R.string.value_not_detected_short),
    isWired: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val outline = MaterialTheme.colorScheme.outline
    val neutralAccent = MaterialTheme.colorScheme.onSurfaceVariant

    val deviceTitle = stringResource(R.string.topology_label_device)
    val gatewayTitle = stringResource(R.string.topology_label_gateway)
    val dnsTitle = stringResource(R.string.topology_label_dns)

    val transition = rememberInfiniteTransition(label = "topology_flow")
    val flowProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "packet_progress",
    )

    val activePrimary = if (isUp) primary else outline.copy(alpha = 0.55f)
    val activeSecondary = if (isUp) secondary else outline.copy(alpha = 0.45f)
    val badgeSize = 34.dp
    val summary = "$deviceTitle $interfaceLabel → $gatewayTitle $gatewayLabel → $dnsTitle $dnsLabel"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = summary },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            // Animated connector tracks aligned to the exact center of the 3 icon badges
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(badgeSize)
                    .align(Alignment.TopCenter),
            ) {
                val w = size.width
                val y = size.height / 2f
                val badgeRadius = (badgeSize / 2f).toPx()
                val gap = 4.dp.toPx()
                val arrowLen = 6.dp.toPx()
                val arrowHalfH = 3.8.dp.toPx()

                val c0 = w / 6f
                val c1 = w * 0.5f
                val c2 = w * 5f / 6f

                val seg1Start = c0 + badgeRadius + gap
                val seg1End = c1 - badgeRadius - gap
                val seg2Start = c1 + badgeRadius + gap
                val seg2End = c2 - badgeRadius - gap

                if (seg1End > seg1Start) {
                    val lineEnd = (seg1End - arrowLen).coerceAtLeast(seg1Start)
                    drawLine(
                        color = outline.copy(alpha = 0.45f),
                        start = Offset(seg1Start, y),
                        end = Offset(lineEnd, y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 7f), 0f),
                    )
                    if (isUp) {
                        drawLine(
                            brush = Brush.horizontalGradient(
                                colors = listOf(activePrimary.copy(alpha = 0.35f), activePrimary),
                                startX = seg1Start,
                                endX = lineEnd,
                            ),
                            start = Offset(seg1Start, y),
                            end = Offset(lineEnd, y),
                            strokeWidth = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                    // Arrow pointing into Gateway node
                    val arrow1 = Path().apply {
                        moveTo(seg1End, y)
                        lineTo(seg1End - arrowLen, y - arrowHalfH)
                        lineTo(seg1End - arrowLen, y + arrowHalfH)
                        close()
                    }
                    drawPath(path = arrow1, color = activePrimary.copy(alpha = if (isUp) 0.9f else 0.45f))

                    if (isUp) {
                        val px1 = seg1Start + (lineEnd - seg1Start) * flowProgress
                        drawCircle(color = activePrimary.copy(alpha = 0.25f), radius = 6.5.dp.toPx(), center = Offset(px1, y))
                        drawCircle(color = activePrimary, radius = 3.2.dp.toPx(), center = Offset(px1, y))
                    }
                }

                if (seg2End > seg2Start) {
                    val lineEnd = (seg2End - arrowLen).coerceAtLeast(seg2Start)
                    drawLine(
                        color = outline.copy(alpha = 0.45f),
                        start = Offset(seg2Start, y),
                        end = Offset(lineEnd, y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 7f), 0f),
                    )
                    if (isUp) {
                        drawLine(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    activePrimary.copy(alpha = 0.6f),
                                    if (hasIpv6) activeSecondary else activeSecondary.copy(alpha = 0.85f),
                                ),
                                startX = seg2Start,
                                endX = lineEnd,
                            ),
                            start = Offset(seg2Start, y),
                            end = Offset(lineEnd, y),
                            strokeWidth = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                    // Arrow pointing into DNS node
                    val arrow2 = Path().apply {
                        moveTo(seg2End, y)
                        lineTo(seg2End - arrowLen, y - arrowHalfH)
                        lineTo(seg2End - arrowLen, y + arrowHalfH)
                        close()
                    }
                    drawPath(path = arrow2, color = activeSecondary.copy(alpha = if (isUp) 0.95f else 0.45f))

                    if (isUp) {
                        val p2 = (flowProgress + 0.5f) % 1f
                        val px2 = seg2Start + (lineEnd - seg2Start) * p2
                        drawCircle(color = activeSecondary.copy(alpha = 0.25f), radius = 6.5.dp.toPx(), center = Offset(px2, y))
                        drawCircle(color = activeSecondary, radius = 3.2.dp.toPx(), center = Offset(px2, y))
                    }
                }
            }

            // Three distinctly styled and labeled nodes
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                TopologyNodeColumn(
                    icon = if (isWired) Icons.Filled.Lan else Icons.Filled.Wifi,
                    roleLabel = deviceTitle,
                    valueLabel = interfaceLabel,
                    accentColor = if (isUp) neutralAccent else outline,
                    badgeContainer = if (isUp) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    badgeBorder = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                    modifier = Modifier.weight(1f),
                )
                TopologyNodeColumn(
                    icon = Icons.Filled.Router,
                    roleLabel = gatewayTitle,
                    valueLabel = gatewayLabel,
                    accentColor = activePrimary,
                    badgeContainer = activePrimary.copy(alpha = if (isUp) 0.16f else 0.08f),
                    badgeBorder = activePrimary.copy(alpha = if (isUp) 0.55f else 0.3f),
                    modifier = Modifier.weight(1f),
                )
                TopologyNodeColumn(
                    icon = Icons.Filled.Dns,
                    roleLabel = dnsTitle,
                    valueLabel = dnsLabel,
                    accentColor = activeSecondary,
                    badgeContainer = activeSecondary.copy(alpha = if (isUp) 0.16f else 0.08f),
                    badgeBorder = activeSecondary.copy(alpha = if (isUp) 0.55f else 0.3f),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TopologyNodeColumn(
    icon: ImageVector,
    roleLabel: String,
    valueLabel: String,
    accentColor: Color,
    badgeContainer: Color,
    badgeBorder: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Surface(
            modifier = Modifier.size(34.dp),
            shape = CircleShape,
            color = badgeContainer,
            border = BorderStroke(1.2.dp, badgeBorder),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(accentColor.copy(alpha = 0.14f))
                .padding(horizontal = 6.dp, vertical = 1.dp),
        ) {
            Text(
                text = roleLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.sp,
                ),
                color = accentColor,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            text = valueLabel,
            style = MonoValueStyle.copy(fontSize = 10.5.sp, lineHeight = 13.sp),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun MetricCell(
    label: String,
    value: String,
    accentColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value.ifBlank { stringResource(R.string.value_not_detected) },
            style = MonoValueStyle,
            color = if (value.isBlank()) {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            } else {
                accentColor
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun SmallTagPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun ScriptPreviewDialog(
    title: String,
    script: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        },
        text = {
            Surface(
                color = ConsoleBackground,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 380.dp),
            ) {
                Box(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = script,
                            style = MonoCodeStyle,
                            color = ConsoleText,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onCopy,
                modifier = Modifier.testTag("copy_script_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_copy))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmText: String,
    isDestructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            SelectionContainer {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (isDestructive) {
                    ButtonDefaults.buttonColors(
                        containerColor = StatusError,
                        contentColor = Color.White,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier.testTag("confirm_dialog_button"),
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
fun NoRootWarningDialog(
    onRecheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = StatusWarning,
            )
        },
        title = {
            Text(
                text = stringResource(R.string.dialog_no_root_title),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            SelectionContainer {
                Text(
                    text = stringResource(R.string.dialog_no_root_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    onDismiss()
                    onRecheck()
                },
            ) {
                Text(stringResource(R.string.tools_check_root_btn))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
    )
}

@Composable
fun RandomMacWarningDialog(
    macAddress: String,
    onOpenWifiSettings: () -> Unit,
    onRecheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = StatusWarning,
            )
        },
        title = {
            Text(
                text = stringResource(R.string.dialog_random_mac_title),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_random_mac_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (macAddress.isNotBlank()) {
                        Surface(
                            color = StatusWarning.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.35f)),
                        ) {
                            Text(
                                text = stringResource(R.string.dialog_random_mac_address, macAddress),
                                style = MonoValueStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    onDismiss()
                    onOpenWifiSettings()
                },
                modifier = Modifier.testTag("random_mac_open_wifi_settings"),
            ) {
                Text(stringResource(R.string.action_open_wifi_settings))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        onDismiss()
                        onRecheck()
                    },
                    modifier = Modifier.testTag("random_mac_recheck_button"),
                ) {
                    Text(stringResource(R.string.action_recheck))
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("random_mac_close_button"),
                ) {
                    Text(stringResource(R.string.action_close))
                }
            }
        },
    )
}

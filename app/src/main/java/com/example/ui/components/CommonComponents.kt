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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val outline = MaterialTheme.colorScheme.outline
    val transition = rememberInfiniteTransition(label = "topology_pulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulse_progress",
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp),
    ) {
        val w = size.width
        val h = size.height
        val y = h / 2f
        val startX = 16f
        val midX = w * 0.5f
        val endX = w - 16f
        val activeColor = if (isUp) primary else outline.copy(alpha = 0.5f)
        val v6Color = if (isUp && hasIpv6) secondary else outline.copy(alpha = 0.35f)

        // Base dashed line: Device -> Gateway -> DNS
        drawLine(
            color = outline.copy(alpha = 0.55f),
            start = Offset(startX, y),
            end = Offset(endX, y),
            strokeWidth = 3f,
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
        )

        // Animated flow glow for IPv4 path
        if (isUp) {
            val flowX1 = startX + (midX - startX) * pulse
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, activeColor, Color.Transparent),
                    startX = (flowX1 - 60f).coerceAtLeast(startX),
                    endX = (flowX1 + 60f).coerceAtMost(midX),
                ),
                start = Offset(startX, y - 2.5f),
                end = Offset(midX, y - 2.5f),
                strokeWidth = 4.5f,
                cap = StrokeCap.Round,
            )

            val flowX2 = midX + (endX - midX) * pulse
            val secondBrushColor = if (hasIpv6) v6Color else activeColor
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, secondBrushColor, Color.Transparent),
                    startX = (flowX2 - 60f).coerceAtLeast(midX),
                    endX = (flowX2 + 60f).coerceAtMost(endX),
                ),
                start = Offset(midX, y + 2.5f),
                end = Offset(endX, y + 2.5f),
                strokeWidth = 4.5f,
                cap = StrokeCap.Round,
            )
        }

        // Nodes: Device, Gateway, DNS
        drawCircle(color = activeColor.copy(alpha = 0.25f), radius = 14f, center = Offset(startX, y))
        drawCircle(color = activeColor, radius = 6.5f, center = Offset(startX, y))

        drawCircle(color = activeColor.copy(alpha = 0.22f), radius = 16f, center = Offset(midX, y))
        drawCircle(color = activeColor, radius = 7.5f, center = Offset(midX, y))

        drawCircle(color = v6Color.copy(alpha = 0.25f), radius = 14f, center = Offset(endX, y))
        drawCircle(color = if (hasIpv6) v6Color else activeColor, radius = 6.5f, center = Offset(endX, y))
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
                    Text(
                        text = script,
                        style = MonoCodeStyle,
                        color = ConsoleText,
                    )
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
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
            Text(
                text = stringResource(R.string.dialog_no_root_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

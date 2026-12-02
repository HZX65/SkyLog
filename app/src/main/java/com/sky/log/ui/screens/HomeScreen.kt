package com.sky.log.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sky.log.BuildConfig
import com.sky.log.data.CapturePhase
import com.sky.log.data.CaptureState
import com.sky.log.data.LogTarget
import com.sky.log.ui.SkyLogViewModel
import com.sky.log.ui.components.ActionRow
import com.sky.log.ui.components.InfoRow
import com.sky.log.ui.components.SectionHeader
import com.sky.log.ui.components.SkyCard
import com.sky.log.ui.components.SkyLogo
import com.sky.log.ui.components.StatusDot
import com.sky.log.ui.components.StatusPill
import com.sky.log.ui.components.ThinDivider
import com.sky.log.ui.components.formatCount
import com.sky.log.ui.components.statusErrorColor
import com.sky.log.ui.components.statusInfoColor
import com.sky.log.ui.components.statusWarnColor

@Composable
fun HomeScreen(
    viewModel: SkyLogViewModel,
    onOpenSettings: () -> Unit,
    onOpenApps: () -> Unit,
    onOpenLogs: () -> Unit,
    onStartAll: () -> Unit,
    onStartLast: () -> Unit,
) {
    val access by viewModel.access.collectAsStateWithLifecycle()
    val capture by viewModel.capture.collectAsStateWithLifecycle()
    val target by viewModel.target.collectAsStateWithLifecycle()
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val stats by viewModel.logStats.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()

    val userCount = apps.count { !it.isSystem }
    val systemCount = apps.count { it.isSystem }
    val activeTarget = capture.target ?: target

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            HeroCard(accessReady = access.anyAccessReady)
        }
        item {
            AccessCard(
                access = access,
                busy = busy,
                onOpenSettings = onOpenSettings,
                onRequestPermission = viewModel::requestShizukuPermission,
            )
        }
        item {
            StatsGrid(
                userCount = userCount,
                systemCount = systemCount,
                buffered = stats.buffered,
                captured = stats.captured,
            )
        }
        item {
            CaptureCard(
                capture = capture,
                lastTarget = activeTarget,
                buffered = stats.buffered,
                onStartAll = onStartAll,
                onStartLast = onStartLast,
                onOpenLogs = onOpenLogs,
                onStop = viewModel::stopCapture,
                onDismissError = viewModel::dismissCaptureError,
            )
        }
        item {
            SkyCard {
                SectionHeader(title = "Quick actions", subtitle = "Everything is one tap away")
                Spacer(Modifier.height(4.dp))
                ActionRow(
                    icon = Icons.Rounded.Apps,
                    title = "Applications",
                    subtitle = "${formatCount(userCount)} user · ${formatCount(systemCount)} system",
                    onClick = onOpenApps,
                )
                ActionRow(
                    icon = Icons.Rounded.Terminal,
                    title = "Open logs",
                    subtitle = "${formatCount(stats.buffered)} lines in the live buffer",
                    onClick = onOpenLogs,
                )
                ActionRow(
                    icon = Icons.Rounded.Settings,
                    title = "Settings",
                    subtitle = "Access mode, buffer, theme and more",
                    onClick = onOpenSettings,
                )
                ActionRow(
                    icon = Icons.Rounded.Refresh,
                    title = "Refresh applications",
                    subtitle = "Reload the installed app list",
                    onClick = { viewModel.refreshApps() },
                )
            }
        }
        item {
            DeviceCard()
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "SkyLog ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Android 10 → 17 · Root · Shizuku · Sui · Shizuku-Next",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.95f),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "MCP is optional and off by default. Logs stay on device unless you expose the server.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                )
            }
        }
    }
}

@Composable
private fun HeroCard(accessReady: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                        MaterialTheme.colorScheme.surface,
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.10f),
                    )
                )
            )
            .then(
                Modifier.background(
                    Brush.radialGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            Color.Transparent,
                        ),
                        radius = 700f,
                    )
                )
            )
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SkyLogo(size = 82.dp)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "SkyLog",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "A fast, local LogCat console with real root and Shizuku power.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(
                        text = if (accessReady) "READY" else "SETUP",
                        color = if (accessReady) statusInfoColor() else statusWarnColor(),
                    )
                    StatusPill(text = "100% LOCAL", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun AccessCard(
    access: com.sky.log.data.AccessSnapshot,
    busy: Boolean,
    onOpenSettings: () -> Unit,
    onRequestPermission: () -> Unit,
) {
    val (title, detail, color) = when {
        access.rootVerified -> Triple(
            "Root access active",
            access.rootPath ?: "su verified · uid=0",
            statusInfoColor(),
        )

        access.shizukuReady -> Triple(
            "${access.activeServiceLabel} connected",
            buildString {
                append("UID ")
                append(access.shizukuUid)
                if (access.shizukuUid == 0) append(" (root)") else if (access.shizukuUid == 2000) append(" (shell)")
                access.shizukuManagerVersion?.let { append(" · v").append(it) }
            },
            statusInfoColor(),
        )

        access.shizukuBinder -> Triple(
            "Shizuku permission needed",
            "Grant SkyLog access in ${access.activeServiceLabel}.",
            statusWarnColor(),
        )

        access.rootDetected -> Triple(
            "Root binary detected",
            access.rootMessage ?: "Verify root access to begin.",
            statusWarnColor(),
        )

        access.shizukuInstalled -> Triple(
            "${access.activeServiceLabel} is installed",
            "Start the Shizuku service, then grant SkyLog access.",
            statusWarnColor(),
        )

        else -> Triple(
            "Privileged access required",
            "Start Shizuku, Sui or Shizuku-Next, or root this device.",
            MaterialTheme.colorScheme.error,
        )
    }

    SkyCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(color.copy(alpha = 0.12f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = color)
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(color, 7.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (access.shizukuBinder && !access.shizukuPermission) {
                Button(onClick = onRequestPermission, enabled = !busy) {
                    Text("Grant Shizuku")
                }
            }
            OutlinedButton(onClick = onOpenSettings) {
                Text(if (access.anyAccessReady) "Access settings" else "Set up access")
            }
            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .width(42.dp)
                        .align(Alignment.CenterVertically),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatsGrid(
    userCount: Int,
    systemCount: Int,
    buffered: Int,
    captured: Long,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                icon = Icons.Rounded.Person,
                value = formatCount(userCount),
                label = "User apps",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                icon = Icons.Rounded.Android,
                value = formatCount(systemCount),
                label = "System apps",
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                icon = Icons.Rounded.Storage,
                value = formatCount(buffered),
                label = "Lines buffered",
                tint = statusInfoColor(),
                modifier = Modifier.weight(1f),
            )
            StatTile(
                icon = Icons.Rounded.Bolt,
                value = formatCount(captured),
                label = "Captured total",
                tint = statusWarnColor(),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatTile(
    icon: ImageVector,
    value: String,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.padding(13.dp)) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(8.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CaptureCard(
    capture: CaptureState,
    lastTarget: LogTarget,
    buffered: Int,
    onStartAll: () -> Unit,
    onStartLast: () -> Unit,
    onOpenLogs: () -> Unit,
    onStop: () -> Unit,
    onDismissError: () -> Unit,
) {
    val stateColor = when (capture.phase) {
        CapturePhase.RUNNING -> statusInfoColor()
        CapturePhase.WAITING, CapturePhase.STARTING -> statusWarnColor()
        CapturePhase.ERROR -> statusErrorColor()
        CapturePhase.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val stateLabel = when (capture.phase) {
        CapturePhase.RUNNING -> "LIVE"
        CapturePhase.WAITING -> "WAITING"
        CapturePhase.STARTING -> "STARTING"
        CapturePhase.ERROR -> "ERROR"
        CapturePhase.IDLE -> "IDLE"
    }

    SkyCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionHeader(
                title = "Live capture",
                subtitle = when {
                    capture.isActive -> "${formatCount(buffered)} lines captured"
                    capture.phase == CapturePhase.ERROR -> "The last attempt failed"
                    else -> "Pick a target and start streaming"
                },
                modifier = Modifier.weight(1f),
            )
            StatusPill(text = stateLabel, color = stateColor)
        }
        Spacer(Modifier.height(12.dp))

        when {
            capture.phase == CapturePhase.ERROR -> {
                Text(
                    capture.message ?: "Capture failed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onStartLast) { Text("Retry") }
                    OutlinedButton(onClick = onDismissError) { Text("Dismiss") }
                }
            }

            capture.isActive -> {
                Text(
                    capture.target?.displayName() ?: lastTarget.displayName(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(capture.target?.modeLabel() ?: "ALL", MaterialTheme.colorScheme.primary)
                    capture.backend?.let { StatusPill(it.label, MaterialTheme.colorScheme.secondary) }
                    if (capture.pid != null) {
                        StatusPill("PID ${capture.pid}", statusInfoColor())
                    } else {
                        capture.uid?.let { StatusPill("UID $it", statusInfoColor()) }
                    }
                }
                if (capture.phase == CapturePhase.STARTING || capture.phase == CapturePhase.WAITING) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = stateColor,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenLogs) {
                        Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open logs")
                    }
                    OutlinedButton(
                        onClick = onStop,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop")
                    }
                }
            }

            else -> {
                Text(
                    if (!lastTarget.isAll) "Ready for ${lastTarget.displayName()}" else "Capture every log line",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (!lastTarget.isAll) {
                        "Process, tag and access are restored from your last selection."
                    } else {
                        "Uses the selected access method to stream the full device log buffer."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = onStartAll) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("All logs")
                    }
                    if (!lastTarget.isAll) {
                        OutlinedButton(
                            onClick = onStartLast,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                "Start ${lastTarget.displayName()}",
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
private fun DeviceCard() {
    SkyCard {
        SectionHeader(title = "Device", subtitle = "Runtime environment")
        Spacer(Modifier.height(4.dp))
        InfoRow(
            icon = Icons.Rounded.PhoneAndroid,
            label = "Model",
            value = "${Build.MANUFACTURER} ${Build.MODEL}",
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.Android,
            label = "Android",
            value = "${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.Memory,
            label = "ABI",
            value = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            mono = true,
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.Build,
            label = "Build",
            value = Build.DISPLAY,
            mono = true,
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.Security,
            label = "Security patch",
            value = Build.VERSION.SECURITY_PATCH.ifBlank { "unknown" },
            mono = true,
        )
    }
}

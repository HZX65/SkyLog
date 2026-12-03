package com.sky.log.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sky.log.BuildConfig
import com.sky.log.data.AccessPreference
import com.sky.log.data.AccessSnapshot
import com.sky.log.data.SettingsRepository
import com.sky.log.data.ThemeMode
import com.sky.log.mcp.McpInterfacePreference
import com.sky.log.mcp.McpMode
import com.sky.log.mcp.McpNetwork
import com.sky.log.mcp.McpVpnApps
import com.sky.log.mcp.McpRuntimeState
import com.sky.log.mcp.McpSettings
import com.sky.log.mcp.McpSettingsRepository
import com.sky.log.ui.SkyLogViewModel
import com.sky.log.ui.UpdateUiState
import com.sky.log.ui.components.InfoRow
import com.sky.log.ui.components.SectionHeader
import com.sky.log.ui.components.SkyCard
import com.sky.log.ui.components.StatusDot
import com.sky.log.ui.components.StatusPill
import com.sky.log.ui.components.ThinDivider
import com.sky.log.ui.components.formatCount
import com.sky.log.ui.components.statusInfoColor
import com.sky.log.ui.components.statusWarnColor
import com.sky.log.update.UpdateRepository
import com.sky.log.util.AppActions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class SettingsDialog { CLEAR_LOGS, CLEAR_TAGS, RESET_SETTINGS }

@Composable
fun SettingsScreen(
    viewModel: SkyLogViewModel,
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val access by viewModel.access.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val stats by viewModel.logStats.collectAsStateWithLifecycle()
    val mcpSettings by viewModel.mcpSettings.collectAsStateWithLifecycle()
    val mcpRuntime by viewModel.mcpRuntime.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            AccessSection(
                access = access,
                preference = settings.accessPreference,
                busy = busy,
                onPreference = viewModel::setAccessPreference,
                onVerifyRoot = viewModel::verifyRoot,
                onRequestShizuku = viewModel::requestShizukuPermission,
                onOpenManager = viewModel::openShizukuManager,
                onDownload = viewModel::openShizukuDownload,
                onRefresh = { viewModel.onResume() },
            )
        }

        item {
            McpSection(
                settings = mcpSettings,
                runtime = mcpRuntime,
                onEnabled = viewModel::setMcpEnabled,
                onMode = viewModel::setMcpMode,
                onInterface = viewModel::setMcpInterface,
                onPort = viewModel::setMcpPort,
                onAllowActions = viewModel::setMcpAllowActions,
                onNetworkConsent = viewModel::setMcpNetworkConsent,
                onRegenerateToken = { viewModel.regenerateMcpToken() },
                onRestart = viewModel::restartMcpServer,
                onStop = viewModel::stopMcpServer,
            )
        }

        item {
            LoggingSection(
                settings = settings,
                onBuffer = viewModel::setBufferSize,
                onFontSize = viewModel::setFontSize,
                onAutoScroll = viewModel::setAutoScroll,
                onWrap = viewModel::setWrapLines,
                onKeepAwake = viewModel::setKeepScreenOn,
                onStealth = viewModel::setStealthMode,
                onPrivateLogcat = viewModel::setPrivateLogcat,
            )
        }

        item {
            AppearanceSection(
                settings = settings,
                onTheme = viewModel::setThemeMode,
                onDynamic = viewModel::setDynamicColor,
            )
        }

        item {
            DataSection(
                buffered = stats.buffered,
                onBatteryOptimization = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: Throwable) {
                        viewModel.showMessage("Unable to open battery optimization settings.")
                    }
                },
                onClearLogs = { dialog = SettingsDialog.CLEAR_LOGS },
                onClearTags = { dialog = SettingsDialog.CLEAR_TAGS },
                onClearActivated = viewModel::clearActivated,
                onReset = { dialog = SettingsDialog.RESET_SETTINGS },
            )
        }

        item {
            UpdatesSection(
                currentVersion = BuildConfig.VERSION_NAME,
                autoCheck = settings.autoUpdateCheck,
                state = updateState,
                onAutoCheck = viewModel::setAutoUpdateCheck,
                onCheck = viewModel::checkForUpdates,
                onDownload = viewModel::downloadUpdate,
            )
        }

        item {
            AboutSection(
                onDownload = viewModel::openShizukuDownload,
            )
        }
    }

    when (dialog) {
        SettingsDialog.CLEAR_LOGS -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null) },
            title = { Text("Clear log buffer?") },
            text = { Text("All ${formatCount(stats.buffered)} captured lines will be removed. An active capture keeps running.") },
            confirmButton = {
                Button(onClick = {
                    dialog = null
                    viewModel.clearLogs()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )

        SettingsDialog.CLEAR_TAGS -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(Icons.Rounded.CleaningServices, contentDescription = null) },
            title = { Text("Clear service tags?") },
            text = { Text("Per-application Service TAG values will be removed. The current capture target is kept.") },
            confirmButton = {
                Button(onClick = {
                    dialog = null
                    viewModel.clearAppTags()
                }) { Text("Clear tags") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )

        SettingsDialog.RESET_SETTINGS -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Reset SkyLog settings?") },
            text = { Text("Theme, access preference, buffer, filters and typography return to defaults. Logs and service tags are kept.") },
            confirmButton = {
                Button(
                    onClick = {
                        dialog = null
                        viewModel.resetSettings()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )

        null -> Unit
    }
}

@Composable
private fun AccessSection(
    access: AccessSnapshot,
    preference: AccessPreference,
    busy: Boolean,
    onPreference: (AccessPreference) -> Unit,
    onVerifyRoot: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenManager: () -> Unit,
    onDownload: () -> Unit,
    onRefresh: () -> Unit,
) {
    SkyCard {
        SectionHeader(
            title = "Access",
            subtitle = "Root, Shizuku, Sui, Shizuku-Next and compatible managers",
            trailing = {
                StatusPill(
                    text = if (access.anyAccessReady) "READY" else "NOT READY",
                    color = if (access.anyAccessReady) statusInfoColor() else statusWarnColor(),
                )
            },
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AccessPreference.entries.forEach { pref ->
                FilterChip(
                    selected = preference == pref,
                    onClick = { onPreference(pref) },
                    label = { Text(pref.label) },
                )
            }
        }
        Text(
            preference.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(14.dp))
        AccessStatusCard(
            icon = Icons.Rounded.Security,
            title = "Root",
            statusColor = when {
                access.rootVerified -> statusInfoColor()
                access.rootDetected -> statusWarnColor()
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            statusText = when {
                access.checkingRoot -> "Waiting for the superuser prompt…"
                access.rootVerified -> "Verified · uid=0"
                access.rootDetected -> "su binary detected, not verified"
                else -> "No su binary detected"
            },
            detail = access.rootMessage,
            buttons = {
                Button(onClick = onVerifyRoot, enabled = !busy && !access.checkingRoot) {
                    Text(if (access.checkingRoot) "Testing…" else "Test root")
                }
            },
        )

        Spacer(Modifier.height(10.dp))
        AccessStatusCard(
            icon = Icons.Rounded.Key,
            title = access.activeServiceLabel,
            statusColor = when {
                access.shizukuReady -> statusInfoColor()
                access.shizukuBinder -> statusWarnColor()
                access.shizukuInstalled -> statusWarnColor()
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            statusText = when {
                access.shizukuReady -> "${access.activeServiceKind} · UID ${access.shizukuUid}"
                access.shizukuBinder -> "Running · permission not granted"
                access.shizukuInstalled -> "Installed · service not running"
                else -> "Not detected"
            },
            detail = buildString {
                access.shizukuManagerVersion?.let { append("v").append(it).append(" · ") }
                access.shizukuManagerPackage?.let { append(it) }
                if (isNotEmpty()) append('\n')
                if (access.isSui) {
                    append("Sui is the active root module. ")
                }
                append("Active service: ${access.activeServiceLabel} (${access.activeServiceKind}).")
            },
            buttons = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (access.shizukuBinder && !access.shizukuPermission) {
                        Button(onClick = onRequestShizuku, enabled = !busy) {
                            Text("Grant permission")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if ((access.shizukuInstalled || access.shizukuBinder) && !access.isSui) {
                            OutlinedButton(onClick = onOpenManager) { Text("Open manager") }
                        }
                        if (!access.shizukuInstalled && !access.isSui) {
                            OutlinedButton(onClick = onDownload) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Get Shizuku")
                            }
                        }
                        OutlinedButton(onClick = onRefresh) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            },
        )

        Spacer(Modifier.height(10.dp))
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Text(
                "Root is verified only when a feature needs it, so SkyLog does not trigger a superuser prompt at launch. " +
                        "Shizuku users may start the service over wireless debugging, USB or root.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

@Composable
private fun AccessStatusCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    statusColor: Color,
    statusText: String,
    detail: String?,
    buttons: @Composable () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.20f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(statusColor.copy(alpha = 0.12f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = statusColor, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(statusColor, 6.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColor,
                        )
                    }
                }
            }
            if (!detail.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Spacer(Modifier.height(10.dp))
            buttons()
        }
    }
}

@Composable
private fun LoggingSection(
    settings: com.sky.log.data.AppSettings,
    onBuffer: (Int) -> Unit,
    onFontSize: (Float) -> Unit,
    onAutoScroll: (Boolean) -> Unit,
    onWrap: (Boolean) -> Unit,
    onKeepAwake: (Boolean) -> Unit,
    onStealth: (Boolean) -> Unit,
    onPrivateLogcat: (Boolean) -> Unit,
) {
    var buffer by remember(settings.bufferSize) { mutableFloatStateOf(settings.bufferSize.toFloat()) }
    var fontSize by remember(settings.fontSize) { mutableFloatStateOf(settings.fontSize) }

    SkyCard {
        SectionHeader(
            title = "Logging",
            subtitle = "Buffer, typography and capture behaviour",
            trailing = { Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        )
        Spacer(Modifier.height(14.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Log buffer", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Older lines are discarded first",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusPill(formatCount(buffer.roundToInt()), MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = buffer,
            onValueChange = { buffer = it },
            valueRange = SettingsRepository.MIN_BUFFER.toFloat()..SettingsRepository.MAX_BUFFER.toFloat(),
            steps = 47,
            onValueChangeFinished = { onBuffer(buffer.roundToInt()) },
        )

        ThinDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.TextFields, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Monospace size", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Log viewer text size",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusPill("${fontSize.roundToInt()} sp", MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = fontSize,
            onValueChange = { fontSize = it },
            valueRange = SettingsRepository.MIN_FONT..SettingsRepository.MAX_FONT,
            steps = 7,
            onValueChangeFinished = { onFontSize(fontSize) },
        )

        ThinDivider()
        SettingSwitch(
            icon = Icons.Rounded.Visibility,
            title = "Auto-scroll",
            subtitle = "Follow new log lines automatically",
            checked = settings.autoScroll,
            onCheckedChange = onAutoScroll,
        )
        SettingSwitch(
            icon = Icons.Rounded.Code,
            title = "Wrap long lines",
            subtitle = "Show multi-line stack traces instead of truncating",
            checked = settings.wrapLines,
            onCheckedChange = onWrap,
        )
        SettingSwitch(
            icon = Icons.Rounded.Lock,
            title = "Keep screen on in Logs",
            subtitle = "Useful while watching a live capture",
            checked = settings.keepScreenOn,
            onCheckedChange = onKeepAwake,
        )
        SettingSwitch(
            icon = Icons.Rounded.VisibilityOff,
            title = "Stealth notification",
            subtitle = "Hide app name, PID, TAG and mode from the notification and lock screen",
            checked = settings.stealthMode,
            onCheckedChange = onStealth,
        )
        SettingSwitch(
            icon = Icons.Rounded.Security,
            title = "Private logcat",
            subtitle = "Capture without putting the app PID or TAG in the logcat command line; filter by UID inside SkyLog. Applies to the next capture.",
            checked = settings.privateLogcat,
            onCheckedChange = onPrivateLogcat,
        )
    }
}

@Composable
private fun SettingSwitch(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AppearanceSection(
    settings: com.sky.log.data.AppSettings,
    onTheme: (ThemeMode) -> Unit,
    onDynamic: (Boolean) -> Unit,
) {
    SkyCard {
        SectionHeader(
            title = "Appearance",
            subtitle = "Theme and color",
            trailing = { Icon(Icons.Rounded.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeChip(Icons.Rounded.DarkMode, "System", settings.themeMode == ThemeMode.SYSTEM) {
                onTheme(ThemeMode.SYSTEM)
            }
            ThemeChip(Icons.Rounded.DarkMode, "Dark", settings.themeMode == ThemeMode.DARK) {
                onTheme(ThemeMode.DARK)
            }
            ThemeChip(Icons.Rounded.DarkMode, "Light", settings.themeMode == ThemeMode.LIGHT) {
                onTheme(ThemeMode.LIGHT)
            }
        }
        Spacer(Modifier.height(10.dp))
        SettingSwitch(
            icon = Icons.Rounded.Palette,
            title = "Dynamic color",
            subtitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "Use wallpaper colors on Android 12+"
            } else {
                "Requires Android 12 or newer"
            },
            checked = settings.dynamicColor,
            enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            onCheckedChange = onDynamic,
        )
    }
}

@Composable
private fun ThemeChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
        },
    )
}

@Composable
private fun DataSection(
    buffered: Int,
    onBatteryOptimization: () -> Unit,
    onClearLogs: () -> Unit,
    onClearTags: () -> Unit,
    onClearActivated: () -> Unit,
    onReset: () -> Unit,
) {
    SkyCard {
        SectionHeader(
            title = "Data & maintenance",
            subtitle = "Everything is stored locally",
            trailing = { Icon(Icons.Rounded.CleaningServices, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        )
        Spacer(Modifier.height(6.dp))
        MaintenanceRow(
            icon = Icons.Rounded.BatterySaver,
            title = "Battery optimization",
            subtitle = "Allow SkyLog capture to keep running in the background",
            actionLabel = "Open",
            onClick = onBatteryOptimization,
        )
        MaintenanceRow(
            icon = Icons.Rounded.DeleteOutline,
            title = "Clear log buffer",
            subtitle = "${formatCount(buffered)} lines currently stored",
            tint = MaterialTheme.colorScheme.onSurface,
            actionLabel = "Clear",
            onClick = onClearLogs,
        )
        MaintenanceRow(
            icon = Icons.Rounded.CleaningServices,
            title = "Clear service tags",
            subtitle = "Remove per-app Service TAG values",
            actionLabel = "Clear",
            onClick = onClearTags,
        )
        MaintenanceRow(
            icon = Icons.Rounded.StarBorder,
            title = "Clear active apps",
            subtitle = "Remove the quick-access Active section",
            actionLabel = "Clear",
            onClick = onClearActivated,
        )
        MaintenanceRow(
            icon = Icons.Rounded.RestartAlt,
            title = "Reset settings",
            subtitle = "Restore all preferences to defaults",
            tint = MaterialTheme.colorScheme.error,
            actionLabel = "Reset",
            onClick = onReset,
        )
    }
}

@Composable
private fun MaintenanceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    tint: Color = MaterialTheme.colorScheme.primary,
    actionLabel: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onClick) { Text(actionLabel) }
    }
}

@Composable
private fun UpdatesSection(
    currentVersion: String,
    autoCheck: Boolean,
    state: UpdateUiState,
    onAutoCheck: (Boolean) -> Unit,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
) {
    val context = LocalContext.current
    var pendingDownload by remember { mutableStateOf(false) }
    var pendingInstall by remember { mutableStateOf(false) }
    val info = state.info
    val available = info?.takeIf { UpdateRepository.isNewer(it) }
    val newer = available != null

    val installLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (pendingInstall) {
            pendingInstall = false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                context.packageManager.canRequestPackageInstalls()
            ) {
                onDownload()
            }
        }
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        if (pendingDownload) {
            pendingDownload = false
            if (!context.packageManager.canRequestPackageInstalls()) {
                pendingInstall = true
                installLauncher.launch(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    )
                )
            } else {
                onDownload()
            }
        }
    }

    fun requestDownload() {
        val needsNotification = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        if (needsNotification) {
            pendingDownload = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstall = true
            installLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                )
            )
            return
        }
        onDownload()
    }

    SkyCard {
        SectionHeader(
            title = "Updates",
            subtitle = "GitHub Releases",
            trailing = {
                StatusPill(
                    if (state.checking) "CHECKING" else if (newer) "UPDATE" else "STABLE",
                    if (newer) statusWarnColor() else statusInfoColor(),
                )
            },
        )
        Spacer(Modifier.height(10.dp))
        InfoRow(
            icon = Icons.Rounded.Android,
            label = "Installed version",
            value = currentVersion,
        )
        if (available != null) {
            ThinDivider()
            InfoRow(
                icon = Icons.Rounded.Download,
                label = "Available version",
                value = available.versionName,
                valueColor = statusWarnColor(),
            )
        }
        ThinDivider()
        SettingSwitch(
            icon = Icons.Rounded.Refresh,
            title = "Check automatically",
            subtitle = "Every 6 hours and when SkyLog starts. A notification appears when a new release is published.",
            checked = autoCheck,
            onCheckedChange = onAutoCheck,
        )
        Spacer(Modifier.height(6.dp))
        when {
            state.checking -> Text(
                "Checking GitHub Releases…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.error != null -> Text(
                state.error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )

            info == null -> Text(
                "No release checked yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            available != null -> {
                Text(
                    "SkyLog ${available.versionName} is available.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = statusWarnColor(),
                )
                if (available.notes.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        available.notes.take(1_200),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 14,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            else -> Text(
                "SkyLog is up to date.",
                style = MaterialTheme.typography.bodySmall,
                color = statusInfoColor(),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCheck, enabled = !state.checking && !state.downloading) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Check now")
            }
            if (available?.apkUrl != null) {
                Button(onClick = ::requestDownload, enabled = !state.downloading) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (state.downloading) "Downloading…" else "Download & install")
                }
            }
        }
        if (state.checkedAt > 0L) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Last check: " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                    .format(Date(state.checkedAt)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AboutSection(onDownload: () -> Unit) {
    SkyCard {
        SectionHeader(
            title = "About SkyLog",
            subtitle = "Version ${BuildConfig.VERSION_NAME}",
            trailing = { Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        )
        Spacer(Modifier.height(6.dp))
        InfoRow(
            icon = Icons.Rounded.Android,
            label = "Supported Android",
            value = "10 → 17",
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.Memory,
            label = "Target SDK",
            value = "API 36",
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.Code,
            label = "Device SDK",
            value = "API ${Build.VERSION.SDK_INT}",
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.Shield,
            label = "Access methods",
            value = "Root · Shizuku · Sui",
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.Security,
            label = "Release signature",
            value = "V1 + V2 + V3",
            valueColor = statusInfoColor(),
        )
        ThinDivider()
        InfoRow(
            icon = Icons.Rounded.WifiOff,
            label = "Network",
            value = "Optional MCP only",
            valueColor = statusWarnColor(),
        )
        Spacer(Modifier.height(10.dp))
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Text(
                "INTERNET is used only by the optional SkyLogMCP server. Logs are not uploaded automatically; remote access requires the token and is disabled by default.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(12.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Privileged access is provided by the Shizuku API (MIT, RikkaApps). " +
                    "Sui, Shizuku-Next and other compatible managers work through the same API.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = onDownload) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Shizuku download")
            }
            StatusPill("NO TELEMETRY", statusInfoColor())
        }
    }
}

@Composable
private fun McpSection(
    settings: McpSettings,
    runtime: McpRuntimeState,
    onEnabled: (Boolean) -> Unit,
    onMode: (McpMode) -> Unit,
    onInterface: (McpInterfacePreference) -> Unit,
    onPort: (Int) -> Unit,
    onAllowActions: (Boolean) -> Unit,
    onNetworkConsent: (Boolean) -> Unit,
    onRegenerateToken: () -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit,
) {
    val context = LocalContext.current
    var portText by remember(settings.port) { mutableStateOf(settings.port.toString()) }
    var showNetworkConsent by remember { mutableStateOf(false) }
    var networkEpoch by remember { mutableStateOf(0) }
    val portValue = portText.toIntOrNull()
    val portValid = portValue != null &&
            portValue in McpSettingsRepository.MIN_PORT..McpSettingsRepository.MAX_PORT
    val endpoints = remember(settings.mode, settings.port, settings.interfacePreference, networkEpoch) {
        listOfNotNull(
            McpNetwork.endpoint(
                settings.mode,
                settings.port,
                settings.interfacePreference,
            )
        )
    }
    val vpnAddresses = remember(networkEpoch) { McpNetwork.vpnAddresses() }
    val tailscaleInstalled = remember { McpVpnApps.tailscaleInstalled(context) }
    val primaryEndpoint = endpoints.firstOrNull()
    val configJson = if (primaryEndpoint != null) {
        """{"mcpServers":{"skylog":{"type":"http","url":"$primaryEndpoint","headers":{"Authorization":"Bearer ${settings.token}"}}}}"""
    } else {
        ""
    }
    val openCodeConfigJson = if (primaryEndpoint != null) {
        """{"mcp":{"servers":{"skylog":{"type":"remote","url":"$primaryEndpoint","oauth":false,"headers":{"Authorization":"Bearer ${settings.token}"}}}}}"""
    } else {
        ""
    }
    val statusColor = when {
        runtime.running -> statusInfoColor()
        runtime.error != null -> MaterialTheme.colorScheme.error
        settings.enabled -> statusWarnColor()
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusText = when {
        runtime.running -> "RUNNING"
        runtime.error != null -> "ERROR"
        settings.enabled -> "STARTING"
        else -> "OFF"
    }

    SkyCard {
        SectionHeader(
            title = "SkyLogMCP",
            subtitle = "MCP server for local or remote automation",
            trailing = { StatusPill(statusText, statusColor) },
        )
        Spacer(Modifier.height(10.dp))

        SettingSwitch(
            icon = Icons.Rounded.Dns,
            title = "Enable SkyLogMCP",
            subtitle = "Start an MCP endpoint on this device. Disabled by default.",
            checked = settings.enabled,
            onCheckedChange = { enabled ->
                if (enabled && !settings.networkConsent) {
                    showNetworkConsent = true
                } else {
                    onEnabled(enabled)
                }
            },
        )

        Spacer(Modifier.height(8.dp))
        Text(
            "Mode",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.mode == McpMode.LOCAL,
                onClick = { onMode(McpMode.LOCAL) },
                label = { Text("Local") },
                leadingIcon = {
                    Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                },
            )
            FilterChip(
                selected = settings.mode == McpMode.REMOTE,
                onClick = { onMode(McpMode.REMOTE) },
                label = { Text("Remote") },
                leadingIcon = {
                    Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                },
            )
        }
        Text(
            if (settings.mode == McpMode.LOCAL) {
                "Local binds 127.0.0.1 (localhost). For a PC client: adb forward tcp:${settings.port} tcp:${settings.port}"
            } else {
                "Remote binds all interfaces. Use only a trusted LAN or VPN."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(8.dp))
        Text(
            "Transport: HTTP only. Use Tailscale, ZeroTier, WireGuard or a trusted LAN.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (settings.mode == McpMode.REMOTE) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Remote address",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(5.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                McpInterfacePreference.entries.forEach { preference ->
                    FilterChip(
                        selected = settings.interfacePreference == preference,
                        onClick = { onInterface(preference) },
                        label = { Text(preference.label) },
                    )
                }
            }
            val selectedAddress = McpNetwork.preferredAddress(settings.interfacePreference)
            Text(
                when {
                    settings.interfacePreference == McpInterfacePreference.VPN && vpnAddresses.isEmpty() ->
                        "No VPN interface detected. Install Tailscale, ZeroTier or WireGuard and connect it."
                    selectedAddress != null ->
                        "Using ${selectedAddress.interfaceName} · ${selectedAddress.address}"
                    else ->
                        "No address detected for this preference."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (settings.interfacePreference == McpInterfacePreference.VPN && vpnAddresses.isEmpty()) {
                    statusWarnColor()
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "Remote without same Wi-Fi",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Install Tailscale (or ZeroTier/WireGuard) on this phone and on the OpenCode computer, join the same tailnet/VPN, choose VPN above and refresh the IP. It works over mobile data; the overlay encrypts HTTP.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            if (tailscaleInstalled) {
                                if (!McpVpnApps.openTailscale(context)) {
                                    AppActions.copyText(
                                        context,
                                        "SkyLogMCP",
                                        "https://tailscale.com/download/android",
                                    )
                                }
                            } else if (!McpVpnApps.openDownload(context)) {
                                AppActions.copyText(
                                    context,
                                    "SkyLogMCP",
                                    "https://tailscale.com/download/android",
                                )
                            }
                        }) {
                            Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(if (tailscaleInstalled) "Open Tailscale" else "Get Tailscale")
                        }
                        OutlinedButton(onClick = { networkEpoch++ }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Refresh IP")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter(Char::isDigit).take(5) },
                modifier = Modifier.width(140.dp),
                label = { Text("Port") },
                singleLine = true,
                isError = !portValid,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (portValid) onPort(portValue!!) },
                ),
            )
            Button(
                onClick = { if (portValid) onPort(portValue!!) },
                enabled = portValid && portValue != settings.port,
            ) { Text("Apply") }
            if (!portValid) {
                Text(
                    "1024–65535",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            "Bearer token",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = settings.token,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = {
                    AppActions.copyText(context, "SkyLogMCP token", settings.token)
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy token")
                }
                IconButton(onClick = onRegenerateToken) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Regenerate token")
                }
            }
        }
        Text(
            "Every request must send: Authorization: Bearer <token>",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(6.dp))
        SettingSwitch(
            icon = Icons.Rounded.WarningAmber,
            title = "Allow app actions",
            subtitle = "Force-stop and restart apps from MCP. Each call must include confirm=true.",
            checked = settings.allowActions,
            onCheckedChange = onAllowActions,
        )

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        Spacer(Modifier.height(10.dp))

        when {
            runtime.error != null -> {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Text(
                        runtime.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            runtime.running -> {
                Text(
                    "Listening on ${runtime.mode.label} · port ${runtime.port}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = statusInfoColor(),
                )
            }

            settings.enabled -> {
                Text(
                    "Starting SkyLogMCP…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = statusWarnColor(),
                )
            }

            else -> {
                Text(
                    "SkyLogMCP is stopped.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (endpoints.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { networkEpoch++ }) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("Refresh IP")
            }
            endpoints.forEach { endpoint ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (settings.mode == McpMode.LOCAL) Icons.Rounded.Language else Icons.Rounded.Public,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        endpoint,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        AppActions.copyText(context, "SkyLogMCP endpoint", endpoint)
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy endpoint")
                    }
                }
            }
            if (settings.mode == McpMode.REMOTE) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = statusWarnColor(),
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        "Remote mode uses HTTP. Use Tailscale/ZeroTier/WireGuard (encrypted overlay) or a trusted LAN/VPN. The Bearer token is mandatory. Mobile data works through the overlay; carrier NAT may require VPN or port forwarding.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (settings.mode == McpMode.REMOTE) {
            Text(
                "No LAN IPv4 address detected. Connect to Wi-Fi or a hotspot.",
                style = MaterialTheme.typography.bodySmall,
                color = statusWarnColor(),
            )
        }

        if (configJson.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    AppActions.copyText(context, "SkyLogMCP config", configJson)
                }) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Copy client config")
                }
                if (openCodeConfigJson.isNotBlank()) {
                    TextButton(onClick = {
                        AppActions.copyText(context, "SkyLogMCP OpenCode config", openCodeConfigJson)
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Copy OpenCode")
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (!settings.networkConsent) {
                    showNetworkConsent = true
                } else {
                    onRestart()
                }
            }) {
                Icon(
                    if (settings.enabled) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(if (settings.enabled) "Restart server" else "Start server")
            }
            OutlinedButton(onClick = onStop, enabled = settings.enabled || runtime.running) {
                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
                Text("Stop")
            }
        }
    }

    if (showNetworkConsent) {
        AlertDialog(
            onDismissRequest = { showNetworkConsent = false },
            icon = { Icon(Icons.Rounded.Public, contentDescription = null) },
            title = { Text("Allow network access for SkyLogMCP?") },
            text = {
                Text(
                    "SkyLogMCP uses Android's INTERNET permission to listen for MCP clients. " +
                            "Every request requires the Bearer token. " +
                            if (settings.mode == McpMode.REMOTE) {
                                "Remote mode binds all interfaces; use a trusted Wi-Fi, hotspot or VPN."
                            } else {
                                "Local mode binds only 127.0.0.1."
                            }
                )
            },
            confirmButton = {
                Button(onClick = {
                    showNetworkConsent = false
                    onNetworkConsent(true)
                    onEnabled(true)
                }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = { showNetworkConsent = false }) { Text("Cancel") }
            },
        )
    }
}


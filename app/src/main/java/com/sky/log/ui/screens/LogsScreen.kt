package com.sky.log.ui.screens

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sky.log.data.CapturePhase
import com.sky.log.data.CaptureState
import com.sky.log.data.LogLevel
import com.sky.log.data.HttpEntry
import com.sky.log.data.LogLine
import com.sky.log.data.LogTarget
import com.sky.log.ui.SkyLogViewModel
import com.sky.log.ui.components.EmptyState
import com.sky.log.ui.components.logLevelColor
import com.sky.log.ui.components.SkyCard
import com.sky.log.ui.components.StatusDot
import com.sky.log.ui.components.StatusPill
import com.sky.log.ui.components.formatCount
import com.sky.log.ui.components.statusErrorColor
import com.sky.log.ui.components.statusInfoColor
import com.sky.log.ui.components.statusWarnColor
import com.sky.log.util.LogExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(
    viewModel: SkyLogViewModel,
    onPickApp: () -> Unit,
    onStartAll: () -> Unit,
    currentTarget: LogTarget,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val access by viewModel.access.collectAsStateWithLifecycle()
    val capture by viewModel.capture.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val lines by viewModel.displayedLogs.collectAsStateWithLifecycle()
    val httpEntries by viewModel.httpEntries.collectAsStateWithLifecycle()
    val httpCapture by viewModel.httpCapture.collectAsStateWithLifecycle()
    val activeTraffic by viewModel.activeTraffic.collectAsStateWithLifecycle()
    val stats by viewModel.logStats.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var following by rememberSaveable { mutableStateOf(settings.autoScroll) }
    var showTraffic by rememberSaveable { mutableStateOf(false) }
    val trafficRunning = activeTraffic != null || httpCapture.running
    var confirmClear by remember { mutableStateOf(false) }
    var exportSnapshot by remember { mutableStateOf<List<LogLine>>(emptyList()) }
    var exportTarget by remember { mutableStateOf(LogTarget()) }
    var exportHttpSnapshot by remember { mutableStateOf<List<HttpEntry>>(emptyList()) }
    var exportHttpTarget by remember { mutableStateOf(LogTarget()) }
    var lastAutoScrollAt by remember { mutableLongStateOf(0L) }

    LaunchedEffect(trafficRunning, capture.isActive) {
        // Traffic-only: open the traffic log automatically. When both are active, keep
        // Service Log visible and let the user open Traffic with the button.
        if (trafficRunning && !capture.isActive) showTraffic = true
    }

    DisposableEffect(settings.keepScreenOn) {
        val previous = view.keepScreenOn
        view.keepScreenOn = settings.keepScreenOn
        onDispose { view.keepScreenOn = previous }
    }

    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            if (total == 0) {
                true
            } else {
                val last = info.visibleItemsInfo.lastOrNull()
                last != null && last.index >= total - 1 &&
                        last.offset + last.size <= info.viewportEndOffset + 12
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && !atBottom &&
                System.currentTimeMillis() - lastAutoScrollAt > 350
            ) {
                following = false
            }
        }
    }

    LaunchedEffect(lines.lastOrNull()?.id, following) {
        if (following && lines.isNotEmpty()) {
            lastAutoScrollAt = System.currentTimeMillis()
            // Include the footer item so "at bottom" stays true while following.
            listState.scrollToItem(lines.size)
        }
    }

    val createLogDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val snapshot = exportSnapshot
        val target = exportTarget
        val text = LogExporter.build(context, target, snapshot)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open the destination file.")
                }
                viewModel.showMessage("Exported ${formatCount(snapshot.size)} log lines to SkyLog.txt.")
            } catch (t: Throwable) {
                viewModel.showMessage("Export failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    val createHttpDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val snapshot = exportHttpSnapshot
        val target = exportHttpTarget
        val text = LogExporter.buildHttp(context, target, snapshot)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { output ->
                        output.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open the destination file.")
                }
                viewModel.showMessage("Exported ${formatCount(snapshot.size)} HTTP/S entries to SkyHTTP.txt.")
            } catch (t: Throwable) {
                viewModel.showMessage("HTTP/S export failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    fun exportLogs() {
        if (lines.isEmpty()) {
            viewModel.showMessage("There are no visible log lines to export.")
            return
        }
        exportSnapshot = lines
        exportTarget = currentTarget
        createLogDocument.launch(LogExporter.suggestedLogFileName())
    }

    fun exportHttp() {
        if (httpEntries.isEmpty()) {
            viewModel.showMessage("There are no HTTP/S entries to export.")
            return
        }
        exportHttpSnapshot = httpEntries
        exportHttpTarget = currentTarget
        createHttpDocument.launch(LogExporter.suggestedHttpFileName())
    }

    fun shareLogs() {
        if (lines.isEmpty()) {
            viewModel.showMessage("There are no visible log lines to share.")
            return
        }
        val snapshot = lines
        val text = LogExporter.build(context, currentTarget, snapshot)
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val directory = File(context.cacheDir, "exports").apply {
                        mkdirs()
                        // Keep only the share being prepared; cache files are disposable.
                        listFiles()?.forEach { it.delete() }
                    }
                    File(directory, LogExporter.suggestedLogFileName()).apply {
                        writeText(text, Charsets.UTF_8)
                    }
                }
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.files",
                    file,
                )
                val intent = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, "SkyLog logs")
                    .apply { clipData = ClipData.newRawUri("SkyLog logs", uri) }
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(Intent.createChooser(intent, "Share SkyLog logs"))
            } catch (t: Throwable) {
                viewModel.showMessage("Share failed: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp)
    ) {
        CaptureStatusCard(
            capture = capture,
            target = currentTarget,
            buffered = stats.buffered,
            onStop = viewModel::stopCapture,
            onStartAll = onStartAll,
            onPickApp = onPickApp,
            onRetry = viewModel::startCaptureFromLastTarget,
            onDismissError = viewModel::dismissCaptureError,
        )
        Spacer(Modifier.height(10.dp))
        FilterControls(
            query = filter.query,
            levels = filter.levels,
            paused = filter.paused,
            following = following,
            onQuery = viewModel::setQuery,
            onToggleLevel = viewModel::toggleLevel,
            onAllLevels = viewModel::setAllLevels,
            onPause = { viewModel.setPaused(!filter.paused) },
            onClear = { confirmClear = true },
            onExport = ::exportLogs,
            onExportHttp = ::exportHttp,
            onShare = ::shareLogs,
            trafficRunning = trafficRunning,
            trafficCount = httpEntries.size,
            onTraffic = { showTraffic = true },
            onFollow = { following = !following },
        )
        Spacer(Modifier.height(10.dp))

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                lines.isNotEmpty() -> {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        ),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 8.dp),
                        ) {
                            items(lines, key = { it.id }, contentType = { "log" }) { line ->
                                LogRow(
                                    line = line,
                                    wrap = settings.wrapLines,
                                    fontSize = settings.fontSize,
                                )
                            }
                            item(key = "buffer_footer") {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Showing ${formatCount(lines.size)} of ${formatCount(stats.captured)} captured lines" +
                                            if (stats.captured > lines.size) " · ${formatCount(stats.captured - lines.size)} hidden by filter/buffer" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.92f),
                                    modifier = Modifier.padding(6.dp),
                                )
                            }
                        }
                    }
                    if (!atBottom) {
                        SmallFloatingActionButton(
                            onClick = {
                                following = true
                                scope.launch {
                                    if (lines.isNotEmpty()) listState.scrollToItem(lines.size)
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(14.dp),
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Icon(Icons.Rounded.ArrowDownward, contentDescription = "Jump to latest logs")
                        }
                    }
                }

                filter.paused -> {
                    EmptyState(
                        icon = Icons.Rounded.Pause,
                        title = "Log view paused",
                        message = "Capture keeps running in the background. Resume the view to show the newest lines.",
                        modifier = Modifier.fillMaxSize(),
                        primaryLabel = "Resume view",
                        onPrimary = { viewModel.setPaused(false) },
                    )
                }

                capture.isActive -> {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(14.dp))
                        Text(
                            when (capture.phase) {
                                CapturePhase.WAITING -> "Waiting for the app process…"
                                CapturePhase.STARTING -> "Preparing privileged log stream…"
                                else -> "Listening for log lines…"
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            currentTarget.displayName(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                capture.phase == CapturePhase.ERROR -> {
                    EmptyState(
                        icon = Icons.Rounded.ErrorOutline,
                        title = "Capture stopped",
                        message = capture.message ?: "The privileged log stream could not be started.",
                        modifier = Modifier.fillMaxSize(),
                        primaryLabel = "Retry capture",
                        onPrimary = viewModel::startCaptureFromLastTarget,
                        secondaryLabel = "Dismiss",
                        onSecondary = viewModel::dismissCaptureError,
                    )
                }

                else -> {
                    EmptyState(
                        icon = Icons.Rounded.Terminal,
                        title = "No logs yet",
                        message = if (access.anyAccessReady) {
                            "Start a capture for every log line, or choose an application and follow its PID."
                        } else {
                            "Root or Shizuku access is required to read the device log buffer. Set up access in Settings."
                        },
                        modifier = Modifier.fillMaxSize(),
                        primaryLabel = "Start all logs",
                        onPrimary = onStartAll,
                        secondaryLabel = "Choose an application",
                        onSecondary = onPickApp,
                    )
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null) },
            title = { Text("Clear the log buffer?") },
            text = { Text("This removes every captured line from SkyLog. The active capture, if any, continues.") },
            confirmButton = {
                Button(onClick = {
                    confirmClear = false
                    viewModel.clearLogs()
                    following = true
                }) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }
    if (showTraffic) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTraffic = false },
            sheetState = sheetState,
        ) {
            TrafficLogsPanel(
                entries = httpEntries,
                onClose = { showTraffic = false },
                onExport = ::exportHttp,
                onClear = viewModel::clearHttpEntries,
            )
        }
    }
}

@Composable
private fun CaptureStatusCard(
    capture: CaptureState,
    target: LogTarget,
    buffered: Int,
    onStop: () -> Unit,
    onStartAll: () -> Unit,
    onPickApp: () -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
) {
    val color = when (capture.phase) {
        CapturePhase.RUNNING -> statusInfoColor()
        CapturePhase.WAITING, CapturePhase.STARTING -> statusWarnColor()
        CapturePhase.ERROR -> MaterialTheme.colorScheme.error
        CapturePhase.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    SkyCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color, 8.dp)
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    capture.target?.displayName() ?: target.displayName(),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when (capture.phase) {
                        CapturePhase.RUNNING ->
                            buildString {
                                append(capture.backend?.label ?: "Privileged")
                                if (capture.pid != null) {
                                    append(" · PID ").append(capture.pid)
                                } else {
                                    capture.uid?.let { append(" · UID ").append(it) }
                                }
                                capture.target?.tag?.takeIf { it.isNotBlank() }
                                    ?.let { append(" · TAG ").append(it) }
                                append(" · ").append(formatCount(buffered)).append(" lines")
                            }
                        CapturePhase.WAITING -> "Waiting for the app process…"
                        CapturePhase.STARTING -> "Preparing log stream…"
                        CapturePhase.ERROR -> capture.message ?: "Capture failed"
                        CapturePhase.IDLE -> "No active log service"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (capture.phase == CapturePhase.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                capture.isActive -> {
                    StatusPill(capture.target?.modeLabel() ?: "LIVE", color)
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = onStop) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Stop capture", tint = MaterialTheme.colorScheme.error)
                    }
                }
                capture.phase == CapturePhase.ERROR -> {
                    TextButton(onClick = onDismissError) { Text("Dismiss") }
                }
                else -> {
                    IconButton(onClick = if (target.isAll) onStartAll else onRetry) {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = if (target.isAll) "Start all logs" else "Start ${target.displayName()}",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        if (capture.phase == CapturePhase.STARTING || capture.phase == CapturePhase.WAITING) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = color,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
        if (capture.phase == CapturePhase.ERROR) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRetry) { Text("Retry") }
                TextButton(onClick = onPickApp) { Text("Change target") }
            }
        }
    }
}

@Composable
private fun FilterControls(
    query: String,
    levels: Set<LogLevel>,
    paused: Boolean,
    following: Boolean,
    onQuery: (String) -> Unit,
    onToggleLevel: (LogLevel) -> Unit,
    onAllLevels: () -> Unit,
    onPause: () -> Unit,
    onClear: () -> Unit,
    onExport: () -> Unit,
    onExportHttp: () -> Unit,
    onShare: () -> Unit,
    trafficRunning: Boolean,
    trafficCount: Int,
    onTraffic: () -> Unit,
    onFollow: () -> Unit,
) {
    SkyCard(contentPadding = PaddingValues(12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Filter tag, message, PID, UID or raw line") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQuery("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear filter")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = ImeAction.Search
            ),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.18f),
                focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
            ),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = levels == LogLevel.all,
                onClick = onAllLevels,
                label = { Text("All") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                ),
            )
            LogLevel.entries.forEach { level ->
                val selected = level in levels
                val color = logLevelColor(level)
                FilterChip(
                    selected = selected,
                    onClick = { onToggleLevel(level) },
                    label = {
                        Text(
                            level.label,
                            color = if (selected) color else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingIcon = {
                        StatusDot(if (selected) color else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f), 6.dp)
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = color.copy(alpha = 0.14f),
                    ),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ToolButton(
                icon = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                label = if (paused) "Resume" else "Pause",
                tint = if (paused) statusWarnColor() else MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = onPause,
            )
            ToolButton(
                icon = Icons.Rounded.ArrowDownward,
                label = if (following) "Following" else "Follow",
                tint = if (following) statusInfoColor() else MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = onFollow,
            )
            ToolButton(
                icon = Icons.Rounded.FileDownload,
                label = "SkyLog.txt",
                onClick = onExport,
            )
            ToolButton(
                icon = Icons.Rounded.Public,
                label = "SkyHTTP.txt",
                onClick = onExportHttp,
            )
            if (trafficRunning) {
                ToolButton(
                    icon = Icons.Rounded.Visibility,
                    label = "Traffic (${formatCount(trafficCount)})",
                    onClick = onTraffic,
                )
            }
            ToolButton(
                icon = Icons.Rounded.Share,
                label = "Share",
                onClick = onShare,
            )
            ToolButton(
                icon = Icons.Rounded.DeleteOutline,
                label = "Clear",
                tint = MaterialTheme.colorScheme.error,
                onClick = onClear,
            )
        }
    }
}

@Composable
private fun TrafficLogsPanel(
    entries: List<HttpEntry>,
    onClose: () -> Unit,
    onExport: () -> Unit,
    onClear: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.92f)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Traffic logs", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${formatCount(entries.size)} connections · encrypted payload shown as [Cifrado]",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onClose) { Text("Service Log") }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onExport, enabled = entries.isNotEmpty()) {
                Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(5.dp))
                Text("SkyHTTP.txt")
            }
            TextButton(onClick = onClear, enabled = entries.isNotEmpty()) { Text("Clear") }
        }
        Spacer(Modifier.height(8.dp))
        if (entries.isEmpty()) {
            Text(
                "No connections captured yet. Keep Traffic Capture active and use the target app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SelectionContainer {
                            Text(
                                text = entry.exportBlock().trimEnd(),
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.primary,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = tint.copy(alpha = 0.10f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = androidx.compose.foundation.BorderStroke(1.dp, tint.copy(alpha = 0.20f)),
        modifier = Modifier.clip(CircleShape),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
        }
    }
}

@Composable
private fun LogRow(
    line: LogLine,
    wrap: Boolean,
    fontSize: Float,
) {
    val levelColor = logLevelColor(line.level)
    val time = line.timestamp?.substringAfter(' ') ?: ""
    val colorScheme = MaterialTheme.colorScheme
    val text = buildAnnotatedString {
        if (time.isNotEmpty()) {
            withStyle(SpanStyle(color = colorScheme.onSurfaceVariant)) {
                append(time)
            }
            append(" ")
        }
        withStyle(
            SpanStyle(
                color = levelColor,
                fontWeight = FontWeight.Bold,
            )
        ) {
            append(line.level.letter.toString())
        }
        append(" ")
        val tag = line.tag ?: line.pid?.let { "pid:$it" }
        if (tag != null) {
            withStyle(SpanStyle(color = colorScheme.primary)) {
                append(tag)
            }
            withStyle(SpanStyle(color = colorScheme.onSurfaceVariant)) {
                append(": ")
            }
        }
        withStyle(
            SpanStyle(
                color = if (line.level == LogLevel.UNKNOWN) {
                    colorScheme.onSurfaceVariant
                } else {
                    colorScheme.onSurface
                },
                fontStyle = if (line.level == LogLevel.UNKNOWN) FontStyle.Italic else FontStyle.Normal,
            )
        ) {
            append(line.message)
        }
    }
    val rowBackground = if (line.level == LogLevel.ERROR || line.level == LogLevel.FATAL) {
        colorScheme.error.copy(alpha = 0.055f)
    } else {
        Color.Transparent
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(rowBackground)
    ) {
        SelectionContainer {
            Text(
                text = text,
                fontFamily = FontFamily.Monospace,
                fontSize = fontSize.sp,
                lineHeight = (fontSize * 1.45f).sp,
                maxLines = if (wrap) Int.MAX_VALUE else 1,
                overflow = if (wrap) TextOverflow.Clip else TextOverflow.Ellipsis,
                softWrap = wrap,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 1.5.dp),
            )
        }
    }
}

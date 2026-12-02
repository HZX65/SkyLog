package com.sky.log.ui.screens

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sky.log.data.AppEntry
import com.sky.log.data.CapturePhase
import com.sky.log.data.CaptureState
import com.sky.log.ui.SkyLogViewModel
import com.sky.log.ui.components.ActionRow
import com.sky.log.ui.components.AppIcon
import com.sky.log.ui.components.EmptyState
import com.sky.log.ui.components.SectionHeader
import com.sky.log.ui.components.StatusDot
import com.sky.log.ui.components.StatusPill
import com.sky.log.ui.components.ThinDivider
import com.sky.log.ui.components.formatCount
import com.sky.log.ui.components.statusInfoColor
import com.sky.log.util.AppActions
import com.sky.log.privileged.ShellCommand
import java.text.Normalizer
import java.util.Locale

private enum class AppFilter { ALL, USER, SYSTEM }

private sealed interface AppAction {
    data class ForceStop(val app: AppEntry) : AppAction
    data class Uninstall(val app: AppEntry) : AppAction
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    viewModel: SkyLogViewModel,
    onOpenLogs: () -> Unit,
    onStartCapture: (AppEntry, String) -> Unit,
) {
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val loading by viewModel.appsLoading.collectAsStateWithLifecycle()
    val error by viewModel.appsError.collectAsStateWithLifecycle()
    val capture by viewModel.capture.collectAsStateWithLifecycle()
    val activated by viewModel.activated.collectAsStateWithLifecycle()
    val pids by viewModel.pids.collectAsStateWithLifecycle()
    val pidLoading by viewModel.pidLoading.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }
    var filterName by rememberSaveable { mutableStateOf(AppFilter.ALL.name) }
    val filter = AppFilter.valueOf(filterName)
    var selectedPackage by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingAction by remember { mutableStateOf<AppAction?>(null) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    val totalUser = apps.count { !it.isSystem }
    val totalSystem = apps.count { it.isSystem }

    val visible = remember(apps, query, filter) {
        val needle = normalize(query)
        apps.filter { app ->
            val matchesFilter = when (filter) {
                AppFilter.ALL -> true
                AppFilter.USER -> !app.isSystem
                AppFilter.SYSTEM -> app.isSystem
            }
            val matchesQuery = needle.isBlank() ||
                    normalize(app.label).contains(needle) ||
                    app.packageName.lowercase(Locale.ROOT).contains(needle)
            matchesFilter && matchesQuery
        }
    }
    val userApps = visible.filter { !it.isSystem }
    val systemApps = visible.filter { it.isSystem }
    val pinnedApps = remember(visible, activated, capture.target?.packageName) {
        visible.filter { it.packageName in activated }
            .sortedByDescending { it.packageName == capture.target?.packageName }
    }
    val selectedApp = selectedPackage?.let { pkg -> apps.firstOrNull { it.packageName == pkg } }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search name or package") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                ),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = filter == AppFilter.ALL,
                    onClick = { filterName = AppFilter.ALL.name },
                    label = { Text("All (${formatCount(apps.size)})") },
                )
                FilterChip(
                    selected = filter == AppFilter.USER,
                    onClick = { filterName = AppFilter.USER.name },
                    label = { Text("User (${formatCount(totalUser)})") },
                )
                FilterChip(
                    selected = filter == AppFilter.SYSTEM,
                    onClick = { filterName = AppFilter.SYSTEM.name },
                    label = { Text("System (${formatCount(totalSystem)})") },
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
            loading && apps.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Reading installed applications…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            error != null && apps.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(38.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text("Application list unavailable", style = MaterialTheme.typography.titleMedium)
                        Text(
                            error.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(onClick = { viewModel.refreshApps() }) { Text("Retry") }
                    }
                }
            }

            visible.isEmpty() -> {
                EmptyState(
                    icon = Icons.Rounded.Search,
                    title = "No matches",
                    message = "Try a different application name or package, or change the User/System filter.",
                    modifier = Modifier.fillMaxSize(),
                    primaryLabel = "Clear filters",
                    onPrimary = {
                        query = ""
                        filterName = AppFilter.ALL.name
                    },
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 24.dp),
                ) {
                    if (pinnedApps.isNotEmpty()) {
                        item(key = "active_header") {
                            SectionHeader(
                                title = "Active (${formatCount(pinnedApps.size)})",
                                subtitle = "Quick access · also listed in User/System",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                trailing = {
                                    Icon(
                                        Icons.Rounded.Star,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                            )
                        }
                        items(pinnedApps, key = { "a_${it.packageName}" }, contentType = { "app" }) { app ->
                            AppRow(
                                app = app,
                                active = capture.isActive && capture.target?.packageName == app.packageName,
                                pinned = true,
                                onClick = {
                                    focusManager.clearFocus()
                                    selectedPackage = app.packageName
                                },
                            )
                        }
                        item(key = "active_divider") {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )
                        }
                    }

                    if (userApps.isNotEmpty() || filter != AppFilter.SYSTEM) {
                        item(key = "user_header") {
                            SectionHeader(
                                title = "User (${formatCount(totalUser)})",
                                subtitle = if (visible.size != apps.size) "${formatCount(userApps.size)} shown" else "Installed by you",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                trailing = {
                                    StatusDot(MaterialTheme.colorScheme.primary, 7.dp)
                                },
                            )
                        }
                        if (userApps.isEmpty()) {
                            item(key = "user_empty") {
                                Text(
                                    if (query.isBlank()) "No user applications found." else "No user apps match this search.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                        items(userApps, key = { "u_${it.packageName}" }, contentType = { "app" }) { app ->
                            AppRow(
                                app = app,
                                active = capture.isActive && capture.target?.packageName == app.packageName,
                                pinned = app.packageName in activated,
                                onClick = {
                                    focusManager.clearFocus()
                                    selectedPackage = app.packageName
                                },
                            )
                        }
                    }

                    if (systemApps.isNotEmpty() || filter != AppFilter.USER) {
                        item(key = "system_header") {
                            SectionHeader(
                                title = "System (${formatCount(totalSystem)})",
                                subtitle = if (visible.size != apps.size) "${formatCount(systemApps.size)} shown" else "Preinstalled with the OS",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                trailing = {
                                    StatusDot(MaterialTheme.colorScheme.secondary, 7.dp)
                                },
                            )
                        }
                        if (systemApps.isEmpty()) {
                            item(key = "system_empty") {
                                Text(
                                    if (query.isBlank()) "No system applications found." else "No system apps match this search.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                        items(systemApps, key = { "s_${it.packageName}" }, contentType = { "app" }) { app ->
                            AppRow(
                                app = app,
                                active = capture.isActive && capture.target?.packageName == app.packageName,
                                pinned = app.packageName in activated,
                                onClick = {
                                    focusManager.clearFocus()
                                    selectedPackage = app.packageName
                                },
                            )
                        }
                    }

                    item(key = "footer") {
                        Spacer(Modifier.height(18.dp))
                        Text(
                            "System apps are shown even when they have no launcher icon.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.92f),
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
            }
            }
        }
    }

    if (selectedApp != null) {
        ModalBottomSheet(
            onDismissRequest = { selectedPackage = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            AppActionsSheet(
                app = selectedApp,
                viewModel = viewModel,
                capture = capture,
                activated = selectedApp.packageName in activated,
                pid = pids[selectedApp.packageName],
                pidLoading = selectedApp.packageName in pidLoading,
                busy = busy,
                onToggleActivated = {
                    viewModel.setActivated(selectedApp, selectedApp.packageName !in activated)
                },
                onDismiss = { selectedPackage = null },
                onOpenLogs = {
                    selectedPackage = null
                    onOpenLogs()
                },
                onStartCapture = { app, tag ->
                    selectedPackage = null
                    onStartCapture(app, tag)
                },
                onForceStop = { app ->
                    selectedPackage = null
                    pendingAction = AppAction.ForceStop(app)
                },
                onUninstall = { app ->
                    selectedPackage = null
                    pendingAction = AppAction.Uninstall(app)
                },
            )
        }
    }

    when (val action = pendingAction) {
        is AppAction.ForceStop -> AlertDialog(
            onDismissRequest = { pendingAction = null },
            icon = { Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Force stop ${action.app.label}?") },
            text = {
                Text("Every process belonging to ${action.app.packageName} will be killed. This needs Root or Shizuku and may discard unsaved state.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingAction = null
                        viewModel.forceStop(action.app)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Force stop") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) { Text("Cancel") }
            },
        )

        is AppAction.Uninstall -> AlertDialog(
            onDismissRequest = { pendingAction = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Uninstall ${action.app.label}?") },
            text = {
                Text(
                    buildString {
                        append("The system uninstaller will open for ")
                        append(action.app.packageName)
                        append(".")
                        if (action.app.isSystem) {
                            append(" This is a system app: Android may only allow disabling it or removing updates.")
                        }
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingAction = null
                        viewModel.markAppsRefreshOnResume()
                        AppActions.uninstall(context, action.app.packageName)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Uninstall") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) { Text("Cancel") }
            },
        )

        null -> Unit
    }
}

@Composable
private fun AppRow(
    app: AppEntry,
    active: Boolean,
    pinned: Boolean,
    onClick: () -> Unit,
) {
    val background = if (active) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.09f)
    } else {
        Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(packageName = app.packageName, label = app.label, size = 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (active) {
            StatusPill("LIVE", statusInfoColor())
            Spacer(Modifier.width(6.dp))
        } else if (pinned) {
            Icon(
                Icons.Rounded.Star,
                contentDescription = "In Active",
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppActionsSheet(
    app: AppEntry,
    viewModel: SkyLogViewModel,
    capture: CaptureState,
    activated: Boolean,
    pid: Int?,
    pidLoading: Boolean,
    busy: Boolean,
    onToggleActivated: () -> Unit,
    onDismiss: () -> Unit,
    onOpenLogs: () -> Unit,
    onStartCapture: (AppEntry, String) -> Unit,
    onForceStop: (AppEntry) -> Unit,
    onUninstall: (AppEntry) -> Unit,
) {
    val context = LocalContext.current
    val isThisActive = capture.isActive && capture.target?.packageName == app.packageName
    val httpApps by viewModel.httpApps.collectAsStateWithLifecycle()
    val httpCapture by viewModel.httpCapture.collectAsStateWithLifecycle()
    val activeTraffic by viewModel.activeTraffic.collectAsStateWithLifecycle()
    val access by viewModel.access.collectAsStateWithLifecycle()
    val httpEnabled = app.packageName in httpApps
    val trafficActive = activeTraffic == app.packageName
    var pendingHttpApp by remember { mutableStateOf<AppEntry?>(null) }
    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pending = pendingHttpApp
        pendingHttpApp = null
        if (pending == null) return@rememberLauncherForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.setHttpCaptureEnabled(pending, true)
        } else {
            viewModel.showMessage("VPN permission denied; HTTP/S capture was not enabled.")
        }
    }
    var tagDraft by remember(app.packageName) { mutableStateOf(viewModel.savedTag(app.packageName)) }
    var savedTag by remember(app.packageName) { mutableStateOf(viewModel.savedTag(app.packageName)) }
    val trimmedTag = tagDraft.trim()
    val tagValid = ShellCommand.isValidTag(trimmedTag)
    val activePid = if (isThisActive) capture.pid else pid
    val effectivePid = activePid
    val switchBusy = busy || capture.phase == CapturePhase.STARTING

    LaunchedEffect(app.packageName) {
        if (!isThisActive) viewModel.resolvePid(app.packageName)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(packageName = app.packageName, label = app.label, size = 64.dp)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    app.label,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(
                        if (app.isSystem) "SYSTEM" else "USER",
                        if (app.isSystem) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                    )
                    if (isThisActive) {
                        StatusPill("ACTIVE", statusInfoColor())
                    } else if (activated) {
                        StatusPill("PINNED", MaterialTheme.colorScheme.primary)
                    }
                    app.versionName?.let { StatusPill("v$it", MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Process", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        when {
                            pidLoading -> "Resolving…"
                            effectivePid != null -> "PID $effectivePid"
                            isThisActive && capture.uid != null -> "UID ${capture.uid}"
                            isThisActive && capture.phase == CapturePhase.WAITING -> "Waiting for process"
                            else -> "Not running / unknown"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        color = if (effectivePid != null) statusInfoColor() else MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    "UID ${app.uid}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )
                IconButton(
                    onClick = { viewModel.resolvePid(app.packageName, requireAccess = true) },
                    enabled = !pidLoading && !busy,
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh PID")
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionHeader(
            title = "Log service",
            subtitle = "Capture only this app; a TAG narrows it further.",
        )
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = if (isThisActive) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
            },
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(
                1.dp,
                if (isThisActive) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                }
            ),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Enable Log Service",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            when {
                                isThisActive && capture.phase == CapturePhase.RUNNING ->
                                    "${capture.backend?.label ?: "Privileged"} · streaming ${
                                        capture.pid?.let { "PID $it" }
                                            ?: capture.uid?.let { "UID $it" }
                                            ?: capture.target?.modeLabel()
                                    }"
                                isThisActive && capture.phase == CapturePhase.WAITING -> "Waiting for the app to start…"
                                isThisActive -> "Starting capture…"
                                capture.isActive -> "Replaces the current capture (${capture.target?.displayName() ?: "active"})"
                                else -> "Follow this application's process"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isThisActive) statusInfoColor() else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = isThisActive,
                        enabled = !switchBusy && tagValid,
                        onCheckedChange = { checked ->
                            if (checked) {
                                onStartCapture(app, trimmedTag)
                            } else {
                                viewModel.stopCapture()
                            }
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = tagDraft,
                    onValueChange = { tagDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Service TAG") },
                    placeholder = { Text("Empty = all logs from this app PID") },
                    supportingText = {
                        Text(
                            if (tagValid) {
                                "Empty shows all lines from this app. A TAG narrows the same app only."
                            } else {
                                "Use letters, numbers, '.', '_', ':', '/' or '-'."
                            }
                        )
                    },
                    isError = !tagValid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (trimmedTag != savedTag) {
                        Button(
                            onClick = {
                                viewModel.saveTag(app, trimmedTag)
                                savedTag = trimmedTag
                            },
                            enabled = tagValid && !busy,
                        ) { Text("Save TAG") }
                    } else {
                        Text(
                            if (trimmedTag.isBlank()) "Mode: PID" else "Mode: TAG",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (isThisActive) {
                        TextButton(onClick = onOpenLogs) {
                            Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Open logs")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = if (httpEnabled) {
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.10f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
            },
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(
                1.dp,
                if (httpEnabled) {
                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.38f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                }
            ),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Intercept HTTP / HTTPS",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            when {
                                !httpEnabled -> "Off · captures request metadata only for this app"
                                trafficActive && httpCapture.running ->
                                    "Capturing (${httpCapture.mode ?: "auto"}) · ${formatCount(httpCapture.requests)} requests"
                                trafficActive && httpCapture.error != null -> httpCapture.error.orEmpty()
                                trafficActive -> "Starting traffic capture…"
                                else -> "Enabled · not active"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (httpEnabled && trafficActive && httpCapture.error != null) {
                                MaterialTheme.colorScheme.error
                            } else if (httpEnabled && trafficActive && httpCapture.running) {
                                statusInfoColor()
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = httpEnabled,
                        enabled = !busy,
                        onCheckedChange = { checked ->
                            if (!checked) {
                                viewModel.setHttpCaptureEnabled(app, false)
                            } else {
                                val rootReady = access.rootVerified
                                val consent = VpnService.prepare(context)
                                if (!rootReady && consent != null) {
                                    pendingHttpApp = app
                                    vpnLauncher.launch(consent)
                                } else {
                                    viewModel.setHttpCaptureEnabled(app, true)
                                }
                            }
                        },
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Only ${app.label}. Traffic capture works independently from Log Service. Root: iptables + all TCP/IPv6, no VPN conflict. No Root: local VPN + TCP/UDP. HTTP keeps headers/body; HTTPS/QUIC payload stays encrypted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
        Spacer(Modifier.height(6.dp))

        ActionRow(
            icon = if (activated) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            title = if (activated) "Remove from Active" else "Pin to Active",
            subtitle = "Active apps are shown first in the application list",
            tint = MaterialTheme.colorScheme.primary,
            onClick = onToggleActivated,
        )
        ActionRow(
            icon = Icons.AutoMirrored.Rounded.OpenInNew,
            title = "Open Application",
            subtitle = if (isThisActive) "Capture keeps running in the background" else "Launch the app's main activity",
            onClick = {
                if (!AppActions.launchApp(context, app.packageName)) {
                    viewModel.showMessage("No launchable activity found for ${app.label}.")
                }
            },
        )
        ActionRow(
            icon = Icons.Rounded.RestartAlt,
            title = "Restart Application",
            subtitle = "Force-stop, then launch again (Root / Shizuku)",
            enabled = !busy,
            onClick = {
                onDismiss()
                viewModel.restartApp(app)
            },
        )
        ActionRow(
            icon = Icons.Rounded.PowerSettingsNew,
            title = "Forced Stop",
            subtitle = "Kill every process owned by this app",
            tint = MaterialTheme.colorScheme.error,
            enabled = !busy,
            onClick = { onForceStop(app) },
        )
        ActionRow(
            icon = Icons.Rounded.Info,
            title = "App Info",
            subtitle = "Open Android's application settings",
            onClick = {
                onDismiss()
                AppActions.openAppInfo(context, app.packageName)
            },
        )
        ActionRow(
            icon = Icons.Rounded.ContentCopy,
            title = "Copy Package",
            subtitle = app.packageName,
            onClick = { AppActions.copyPackage(context, app.packageName) },
        )
        ActionRow(
            icon = Icons.Rounded.DeleteOutline,
            title = "Uninstall Application",
            subtitle = if (app.isSystem) "System app — Android may only allow disabling" else "Open the system uninstaller",
            tint = MaterialTheme.colorScheme.error,
            onClick = { onUninstall(app) },
        )
    }
}

private fun normalize(value: String): String {
    val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
    return decomposed.replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)
}

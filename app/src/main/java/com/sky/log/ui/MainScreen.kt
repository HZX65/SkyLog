package com.sky.log.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sky.log.data.CapturePhase
import com.sky.log.ui.components.SkyLogo
import com.sky.log.ui.components.StatusDot
import com.sky.log.ui.components.formatCount
import com.sky.log.ui.components.statusErrorColor
import com.sky.log.ui.components.statusInfoColor
import com.sky.log.ui.components.statusWarnColor
import com.sky.log.ui.screens.AppsScreen
import com.sky.log.ui.screens.HomeScreen
import com.sky.log.ui.screens.LogsScreen
import com.sky.log.ui.screens.SettingsScreen

enum class MainTab(val label: String, val icon: ImageVector) {
    APPS("Application", Icons.Rounded.Apps),
    HOME("Home", Icons.Rounded.Home),
    LOGS("Logs", Icons.Rounded.Terminal),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: SkyLogViewModel) {
    var tab by rememberSaveable { mutableStateOf(MainTab.HOME) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val access by viewModel.access.collectAsStateWithLifecycle()
    val capture by viewModel.capture.collectAsStateWithLifecycle()
    val target by viewModel.target.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            viewModel.showMessage("Notifications are blocked. Capture will continue without a visible notification.")
        }
    }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    BackHandler(enabled = showSettings) { showSettings = false }
    BackHandler(enabled = !showSettings && tab != MainTab.HOME) { tab = MainTab.HOME }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.07f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background,
                    )
                )
            )
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                if (showSettings) {
                    SettingsTopBar(onBack = { showSettings = false })
                } else {
                    MainTopBar(
                        tab = tab,
                        appCount = apps.size,
                        capturePhase = capture.phase,
                        accessReady = access.anyAccessReady,
                        onSettings = { showSettings = true },
                        onRefreshApps = { viewModel.refreshApps() },
                    )
                }
            },
            bottomBar = {
                if (!showSettings) {
                    SkyBottomBar(
                        selected = tab,
                        onSelect = { tab = it },
                    )
                }
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showSettings) {
                    SettingsScreen(
                        viewModel = viewModel,
                        onBack = { showSettings = false },
                    )
                } else {
                    when (tab) {
                        MainTab.APPS -> AppsScreen(
                            viewModel = viewModel,
                            onOpenLogs = { tab = MainTab.LOGS },
                            onStartCapture = { app, tag ->
                                ensureNotificationPermission()
                                viewModel.startCaptureForApp(app, tag)
                                tab = MainTab.LOGS
                            },
                        )

                        MainTab.HOME -> HomeScreen(
                            viewModel = viewModel,
                            onOpenSettings = { showSettings = true },
                            onOpenApps = { tab = MainTab.APPS },
                            onOpenLogs = { tab = MainTab.LOGS },
                            onStartAll = {
                                ensureNotificationPermission()
                                viewModel.startCaptureAll()
                                tab = MainTab.LOGS
                            },
                            onStartLast = {
                                ensureNotificationPermission()
                                viewModel.startCaptureFromLastTarget()
                                tab = MainTab.LOGS
                            },
                        )

                        MainTab.LOGS -> LogsScreen(
                            viewModel = viewModel,
                            onPickApp = { tab = MainTab.APPS },
                            onStartAll = {
                                ensureNotificationPermission()
                                viewModel.startCaptureAll()
                            },
                            currentTarget = capture.target ?: target,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainTopBar(
    tab: MainTab,
    appCount: Int,
    capturePhase: CapturePhase,
    accessReady: Boolean,
    onSettings: () -> Unit,
    onRefreshApps: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = MaterialTheme.colorScheme.surface,
        ),
        title = {
            when (tab) {
                MainTab.HOME -> Row(verticalAlignment = Alignment.CenterVertically) {
                    SkyLogo(size = 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            "SkyLog",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Privileged LogCat console",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                MainTab.APPS -> Column {
                    Text("Application", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${formatCount(appCount)} installed apps",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                MainTab.LOGS -> Column {
                    Text("Logs", style = MaterialTheme.typography.titleLarge)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val color = when (capturePhase) {
                            CapturePhase.RUNNING -> statusInfoColor()
                            CapturePhase.WAITING, CapturePhase.STARTING -> statusWarnColor()
                            CapturePhase.ERROR -> statusErrorColor()
                            CapturePhase.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        StatusDot(color, 6.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(
                            when (capturePhase) {
                                CapturePhase.RUNNING -> "Live"
                                CapturePhase.WAITING -> "Waiting for process"
                                CapturePhase.STARTING -> "Starting"
                                CapturePhase.ERROR -> "Capture error"
                                CapturePhase.IDLE -> "Idle"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = color,
                        )
                    }
                }
            }
        },
        actions = {
            if (tab == MainTab.APPS) {
                IconButton(onClick = onRefreshApps) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh applications")
                }
            }
            IconButton(onClick = onSettings) {
                Icon(
                    Icons.Rounded.Settings,
                    contentDescription = "Settings",
                    tint = if (!accessReady) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                )
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsTopBar(onBack: () -> Unit) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
        },
        title = {
            Column {
                Text("Settings", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Access, logging and appearance",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun SkyBottomBar(selected: MainTab, onSelect: (MainTab) -> Unit) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 0.dp,
    ) {
        MainTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = selected == tab,
                onClick = { onSelect(tab) },
                icon = {
                    Icon(
                        tab.icon,
                        contentDescription = tab.label,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)),
                    )
                },
                label = { Text(tab.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

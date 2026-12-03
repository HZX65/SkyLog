package com.sky.log.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sky.log.data.AccessPreference
import com.sky.log.data.AppEntry
import com.sky.log.data.AppRepository
import com.sky.log.data.AppSettings
import com.sky.log.data.BackendType
import com.sky.log.data.CaptureRepository
import com.sky.log.data.CaptureState
import com.sky.log.data.HttpCaptureState
import com.sky.log.data.HttpEntry
import com.sky.log.data.HttpRepository
import com.sky.log.data.LogLevel
import com.sky.log.data.LogLine
import com.sky.log.data.LogRepository
import com.sky.log.data.LogTarget
import com.sky.log.data.SettingsRepository
import com.sky.log.data.TargetStore
import com.sky.log.data.ThemeMode
import com.sky.log.http.TrafficController
import com.sky.log.mcp.McpController
import com.sky.log.mcp.McpInterfacePreference
import com.sky.log.mcp.McpMode
import com.sky.log.mcp.McpRuntime
import com.sky.log.mcp.McpRuntimeState
import com.sky.log.mcp.McpSettings
import com.sky.log.mcp.McpSettingsRepository
import com.sky.log.privileged.AccessManager
import com.sky.log.privileged.ShellCommand
import com.sky.log.service.LogCaptureService
import com.sky.log.update.UpdateInfo
import com.sky.log.update.UpdateManager
import com.sky.log.update.UpdateRepository
import com.sky.log.update.UpdateScheduler
import com.sky.log.util.AppActions
import com.sky.log.util.LogParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UpdateUiState(
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val info: UpdateInfo? = null,
    val checkedAt: Long = 0L,
    val error: String? = null,
)

data class LogsFilter(
    val query: String = "",
    val levels: Set<LogLevel> = LogLevel.all,
    val paused: Boolean = false,
)

class SkyLogViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository.get(application)
    private val targetStore = TargetStore.get(application)
    private val accessManager = AccessManager.get(application)
    private val mcpSettingsRepo = McpSettingsRepository.get(application)

    val settings: StateFlow<AppSettings> = settingsRepo.settings
    val access = accessManager.state
    val target: StateFlow<LogTarget> = targetStore.target
    val activated: StateFlow<Set<String>> = targetStore.activated
    val httpApps: StateFlow<Set<String>> = targetStore.httpApps
    val activeTraffic: StateFlow<String?> = targetStore.activeTraffic
    val httpCapture: StateFlow<HttpCaptureState> = HttpRepository.state
    val httpEntries: StateFlow<List<HttpEntry>> = HttpRepository.entries
    val capture: StateFlow<CaptureState> = CaptureRepository.state
    val logStats = LogRepository.stats
    val lastBackend: StateFlow<BackendType?> = accessManager.lastBackend
    val mcpSettings: StateFlow<McpSettings> = mcpSettingsRepo.settings
    val mcpRuntime: StateFlow<McpRuntimeState> = McpRuntime.state

    private val _updateState = MutableStateFlow(UpdateUiState())
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val _appsLoading = MutableStateFlow(true)
    val appsLoading: StateFlow<Boolean> = _appsLoading.asStateFlow()

    private val _appsError = MutableStateFlow<String?>(null)
    val appsError: StateFlow<String?> = _appsError.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _pids = MutableStateFlow<Map<String, Int?>>(emptyMap())
    val pids: StateFlow<Map<String, Int?>> = _pids.asStateFlow()

    private val _pidLoading = MutableStateFlow<Set<String>>(emptySet())
    val pidLoading: StateFlow<Set<String>> = _pidLoading.asStateFlow()

    private val _filter = MutableStateFlow(
        LogsFilter(levels = settings.value.levels)
    )
    val filter: StateFlow<LogsFilter> = _filter.asStateFlow()

    private val _displayedLogs = MutableStateFlow<List<LogLine>>(emptyList())
    val displayedLogs: StateFlow<List<LogLine>> = _displayedLogs.asStateFlow()

    private val messagesChannel = Channel<String>(Channel.BUFFERED)
    val messages = messagesChannel.receiveAsFlow()

    private var pendingStart: LogTarget? = null
    private var lastAppsRefresh = 0L
    private var refreshAppsOnResume = false

    init {
        viewModelScope.launch {
            settings.map { it.bufferSize }.distinctUntilChanged().collect {
                LogRepository.setMaxLines(it)
            }
        }
        viewModelScope.launch {
            settings.map { it.levels }.distinctUntilChanged().collect { levels ->
                _filter.update { it.copy(levels = levels) }
            }
        }
        viewModelScope.launch {
            combine(LogRepository.lines, _filter) { lines, currentFilter ->
                val filtered = LogParser.filter(
                    lines = lines,
                    levels = currentFilter.levels,
                    query = currentFilter.query,
                    limit = MAX_VISIBLE_LINES,
                )
                currentFilter to filtered
            }
                .flowOn(Dispatchers.Default)
                .collect { (currentFilter, filtered) ->
                    if (!currentFilter.paused) {
                        _displayedLogs.value = filtered
                    }
                }
        }
        viewModelScope.launch {
            accessManager.permissionEvents.collect { granted ->
                if (granted) {
                    notify("Shizuku permission granted.")
                    pendingStart?.let { target ->
                        pendingStart = null
                        startCapture(target)
                    }
                } else {
                    notify("Shizuku permission was denied.")
                }
            }
        }
        refreshApps(force = true)
        accessManager.onResume()
    }

    fun onResume() {
        accessManager.onResume()
        McpController.sync(getApplication(), mcpSettingsRepo.settings.value)
        if (refreshAppsOnResume) {
            refreshAppsOnResume = false
            refreshApps(force = true)
        } else if (System.currentTimeMillis() - lastAppsRefresh > APP_REFRESH_INTERVAL_MS) {
            refreshApps(force = false)
        }
    }

    fun markAppsRefreshOnResume() {
        refreshAppsOnResume = true
    }

    fun refreshApps(force: Boolean = true) {
        if (_appsLoading.value && !force) return
        viewModelScope.launch {
            _appsLoading.value = true
            _appsError.value = null
            val loaded = runCatching {
                withContext(Dispatchers.IO) {
                    AppRepository.loadInstalledApps(getApplication())
                }
            }
            loaded.onSuccess {
                _apps.value = it
                lastAppsRefresh = System.currentTimeMillis()
            }.onFailure {
                _appsError.value = it.message ?: "Unable to read installed applications."
            }
            _appsLoading.value = false
        }
    }

    fun resolvePid(packageName: String, requireAccess: Boolean = false) {
        if (packageName in _pidLoading.value) return
        viewModelScope.launch {
            _pidLoading.update { it + packageName }
            try {
                if (requireAccess) {
                    val backend = accessManager.ensureBackend(settings.value.accessPreference)
                    if (backend.isFailure) {
                        notify(backend.exceptionOrNull()?.message ?: "Privileged access is unavailable.")
                        _pids.update { it + (packageName to null) }
                        return@launch
                    }
                }
                val pid = accessManager.resolvePidIfReady(packageName)
                _pids.update { it + (packageName to pid) }
            } finally {
                _pidLoading.update { it - packageName }
            }
        }
    }

    fun setAccessPreference(preference: AccessPreference) {
        settingsRepo.setAccessPreference(preference)
    }

    fun verifyRoot() {
        viewModelScope.launch {
            _busy.value = true
            val result = accessManager.verifyRoot()
            _busy.value = false
            notify(
                result.fold(
                    onSuccess = { "Root verified — uid=0." },
                    onFailure = { it.message ?: "Root verification failed." },
                )
            )
        }
    }

    fun requestShizukuPermission() {
        if (accessManager.state.value.shizukuReady) {
            notify("Shizuku permission is already granted.")
            return
        }
        val result = accessManager.requestShizukuPermission()
        result.onSuccess {
            notify("Approve SkyLog in the Shizuku prompt.")
        }.onFailure {
            notify(it.message ?: "Unable to request Shizuku permission.")
        }
    }

    fun openShizukuManager() {
        if (!accessManager.openShizukuManager()) {
            notify("The Shizuku manager is not installed. Use Sui, Shizuku-Next or start Shizuku over ADB.")
        }
    }

    fun openShizukuDownload() {
        if (!accessManager.openShizukuDownload()) {
            notify("No browser available.")
        }
    }

    fun startCaptureAll() {
        startCapture(LogTarget(packageName = null, label = null, tag = ""))
    }

    fun startCaptureForApp(app: AppEntry, tag: String) {
        if (!validateTag(tag)) return
        targetStore.setTag(app.packageName, tag)
        startCapture(
            LogTarget(
                packageName = app.packageName,
                label = app.label,
                tag = tag.trim(),
            )
        )
    }

    fun startCaptureFromLastTarget() {
        startCapture(targetStore.target.value)
    }

    private fun startCapture(target: LogTarget) {
        if (!validateTarget(target)) return
        targetStore.setTarget(target.packageName, target.label, target.tag)
        viewModelScope.launch {
            _busy.value = true
            val backend = accessManager.ensureBackend(settings.value.accessPreference)
            _busy.value = false
            if (backend.isSuccess) {
                launchCaptureService(target)
            } else {
                val snapshot = accessManager.state.value
                if (snapshot.shizukuBinder && !snapshot.shizukuPermission) {
                    pendingStart = target
                    val request = accessManager.requestShizukuPermission()
                    request.onFailure {
                        notify(it.message ?: "Unable to request Shizuku permission.")
                    }.onSuccess {
                        notify("Grant Shizuku permission to continue. Capture will start automatically.")
                    }
                } else {
                    notify(backend.exceptionOrNull()?.message ?: "Privileged access is unavailable.")
                }
            }
        }
    }

    private fun launchCaptureService(target: LogTarget) {
        try {
            val context = getApplication<Application>()
            val intent = Intent(context, LogCaptureService::class.java)
                .setAction(LogCaptureService.ACTION_START)
                .putExtra(LogCaptureService.EXTRA_PACKAGE, target.packageName)
                .putExtra(LogCaptureService.EXTRA_LABEL, target.label)
                .putExtra(LogCaptureService.EXTRA_TAG, target.tag)
            ContextCompat.startForegroundService(context, intent)
        } catch (t: Throwable) {
            notify("Unable to start the log service: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun dismissCaptureError() {
        if (CaptureRepository.state.value.phase == com.sky.log.data.CapturePhase.ERROR) {
            CaptureRepository.idle()
        }
    }

    fun stopCapture() {
        val context = getApplication<Application>()
        val intent = Intent(context, LogCaptureService::class.java)
            .setAction(LogCaptureService.ACTION_STOP)
        try {
            context.startService(intent)
        } catch (_: Throwable) {
            try {
                context.stopService(Intent(context, LogCaptureService::class.java))
            } catch (_: Throwable) {
                // Best effort.
            }
        }
    }

    fun toggleCaptureForApp(app: AppEntry, tag: String) {
        val state = CaptureRepository.state.value
        if (state.isActive && state.target?.packageName == app.packageName) {
            stopCapture()
        } else {
            startCaptureForApp(app, tag)
        }
    }

    fun saveTag(app: AppEntry, tag: String) {
        if (!validateTag(tag)) return
        targetStore.setTag(app.packageName, tag)
        val state = CaptureRepository.state.value
        if (state.isActive && state.target?.packageName == app.packageName && state.target?.tag != tag.trim()) {
            notify("Service TAG updated. Restarting capture…")
            startCaptureForApp(app, tag)
        } else {
            notify("Service TAG saved.")
        }
    }

    fun forceStop(app: AppEntry) {
        runPrivilegedAction("Unable to stop ${app.label}") { backend ->
            val result = accessManager.runCommand(
                backend,
                ShellCommand.forceStop(app.packageName),
            )
            if (result.ok && !result.output.contains("Error", ignoreCase = true)) {
                _pids.update { it + (app.packageName to null) }
                notify("${app.label} force-stopped.")
            } else {
                notify(result.output.ifBlank { "The force-stop command failed." })
            }
        }
    }

    fun restartApp(app: AppEntry) {
        viewModelScope.launch {
            _busy.value = true
            val backend = accessManager.ensureBackend(settings.value.accessPreference)
            if (backend.isFailure) {
                _busy.value = false
                notify(backend.exceptionOrNull()?.message ?: "Privileged access is unavailable.")
                return@launch
            }
            val result = accessManager.runCommand(
                backend.getOrThrow(),
                ShellCommand.forceStop(app.packageName),
            )
            _busy.value = false
            if (!result.ok) {
                notify(result.output.ifBlank { "Force-stop failed." })
                return@launch
            }
            _pids.update { it + (app.packageName to null) }
            delay(650)
            val launched = AppActions.launchApp(getApplication(), app.packageName)
            notify(if (launched) "${app.label} restarted." else "Force-stopped, but this app has no launchable activity.")
        }
    }

    private fun runPrivilegedAction(failurePrefix: String, block: suspend (BackendType) -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            val backend = accessManager.ensureBackend(settings.value.accessPreference)
            if (backend.isFailure) {
                _busy.value = false
                notify(backend.exceptionOrNull()?.message ?: failurePrefix)
                return@launch
            }
            try {
                block(backend.getOrThrow())
            } catch (t: Throwable) {
                notify("$failurePrefix: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                _busy.value = false
            }
        }
    }

    fun setQuery(query: String) {
        _filter.update { it.copy(query = query) }
    }

    fun toggleLevel(level: LogLevel) {
        val current = _filter.value.levels
        val updated = if (level in current) current - level else current + level
        if (updated.isEmpty()) {
            notify("Keep at least one log level enabled.")
            return
        }
        _filter.update { it.copy(levels = updated) }
        settingsRepo.setLevels(updated)
    }

    fun setAllLevels() {
        val updated = LogLevel.all
        _filter.update { it.copy(levels = updated) }
        settingsRepo.setLevels(updated)
    }

    fun setPaused(paused: Boolean) {
        _filter.update { it.copy(paused = paused) }
    }

    fun clearLogs() {
        LogRepository.clear()
        _displayedLogs.value = emptyList()
    }

    fun setAutoScroll(enabled: Boolean) = settingsRepo.setAutoScroll(enabled)
    fun setWrapLines(enabled: Boolean) = settingsRepo.setWrapLines(enabled)
    fun setKeepScreenOn(enabled: Boolean) = settingsRepo.setKeepScreenOn(enabled)
    fun setPrivateLogcat(enabled: Boolean) {
        settingsRepo.setPrivateLogcat(enabled)
        if (CaptureRepository.state.value.isActive) {
            notify("Private logcat will apply to the next capture.")
        }
    }

    fun setStealthMode(enabled: Boolean) {
        settingsRepo.setStealthMode(enabled)
        if (CaptureRepository.state.value.isActive) {
            try {
                val context = getApplication<Application>()
                context.startService(
                    Intent(context, LogCaptureService::class.java)
                        .setAction(LogCaptureService.ACTION_REFRESH_NOTIFICATION)
                )
            } catch (_: Throwable) {
                // The notification will refresh on the next state change.
            }
        }
    }
    fun setFontSize(size: Float) = settingsRepo.setFontSize(size)
    fun setBufferSize(size: Int) = settingsRepo.setBufferSize(size)
    fun setThemeMode(mode: ThemeMode) = settingsRepo.setThemeMode(mode)
    fun setDynamicColor(enabled: Boolean) = settingsRepo.setDynamicColor(enabled)

    fun setAutoUpdateCheck(enabled: Boolean) {
        settingsRepo.setAutoUpdateCheck(enabled)
        UpdateScheduler.sync(getApplication(), enabled)
        if (enabled) checkForUpdates()
    }

    fun checkForUpdates() {
        if (_updateState.value.checking) return
        viewModelScope.launch {
            _updateState.update { it.copy(checking = true, error = null) }
            val context = getApplication<Application>()
            val result = UpdateManager.check(context, force = true)
            result.onSuccess { info ->
                _updateState.value = UpdateUiState(
                    checking = false,
                    info = info,
                    checkedAt = UpdateManager.lastCheck(context),
                    error = null,
                )
                when {
                    info == null -> notify("No releases found yet.")
                    UpdateRepository.isNewer(info) -> notify("SkyLog ${info.versionName} is available.")
                    else -> notify("SkyLog is up to date.")
                }
            }.onFailure { error ->
                _updateState.update {
                    it.copy(
                        checking = false,
                        error = error.message ?: "Unable to check GitHub releases.",
                    )
                }
                notify("Update check failed: ${error.message ?: "network error"}")
            }
        }
    }

    fun downloadUpdate() {
        val info = _updateState.value.info
        if (info == null) {
            notify("Check for updates first.")
            return
        }
        if (_updateState.value.downloading) return
        viewModelScope.launch {
            _updateState.update { it.copy(downloading = true, error = null) }
            UpdateManager.downloadAndInstall(getApplication(), info)
                .onSuccess {
                    notify("SkyLog ${info.versionName} downloaded. Follow the Android install prompt.")
                }
                .onFailure { error ->
                    val message = error.message.orEmpty()
                    if (message == "INSTALL_PERMISSION_REQUIRED") {
                        notify("Allow SkyLog to install unknown apps, then try again.")
                    } else {
                        notify("Download failed: ${message.ifBlank { error.javaClass.simpleName }}")
                    }
                }
            _updateState.update { it.copy(downloading = false) }
        }
    }

    fun resetSettings() {
        settingsRepo.reset()
        _filter.value = LogsFilter(levels = LogLevel.all)
    }

    fun clearAppTags() {
        targetStore.clearTags()
        notify("Per-app service tags cleared.")
    }


    fun setMcpEnabled(enabled: Boolean) {
        mcpSettingsRepo.setEnabled(enabled)
        val context = getApplication<Application>()
        if (enabled) McpController.start(context) else McpController.stop(context)
        notify(if (enabled) "SkyLogMCP starting." else "SkyLogMCP stopped.")
    }

    fun setMcpMode(mode: McpMode) {
        mcpSettingsRepo.setMode(mode)
        if (mcpSettingsRepo.settings.value.enabled) {
            McpController.restart(getApplication())
        }
    }

    fun setMcpInterface(preference: McpInterfacePreference) {
        mcpSettingsRepo.setInterfacePreference(preference)
    }

    fun setMcpPort(port: Int) {
        mcpSettingsRepo.setPort(port)
        if (mcpSettingsRepo.settings.value.enabled) {
            McpController.restart(getApplication())
            notify("SkyLogMCP restarting on port ${mcpSettingsRepo.settings.value.port}.")
        }
    }

    fun setMcpAllowActions(enabled: Boolean) {
        mcpSettingsRepo.setAllowActions(enabled)
    }

    fun setMcpNetworkConsent(allowed: Boolean) {
        mcpSettingsRepo.setNetworkConsent(allowed)
    }

    fun regenerateMcpToken(): String {
        val token = mcpSettingsRepo.regenerateToken()
        notify("SkyLogMCP token regenerated. Existing clients must update it.")
        return token
    }

    fun restartMcpServer() {
        if (!mcpSettingsRepo.settings.value.enabled) {
            mcpSettingsRepo.setEnabled(true)
        }
        McpController.restart(getApplication())
    }

    fun stopMcpServer() {
        mcpSettingsRepo.setEnabled(false)
        McpController.stop(getApplication())
    }

    fun setActivated(app: AppEntry, active: Boolean) {
        if (active) {
            targetStore.activate(app.packageName)
            notify("${app.label} added to Active.")
        } else {
            targetStore.deactivate(app.packageName)
            notify("${app.label} removed from Active.")
        }
    }

    fun clearActivated() {
        targetStore.clearActivated()
        notify("Active app list cleared.")
    }

    fun savedTag(packageName: String): String = targetStore.getTag(packageName)

    fun isHttpCaptureEnabled(packageName: String?): Boolean =
        packageName != null && targetStore.isHttpCaptureEnabled(packageName)

    fun setHttpCaptureEnabled(app: AppEntry, enabled: Boolean) {
        val context = getApplication<Application>()
        if (enabled) {
            // Traffic capture is single-target; turn off other app toggles first.
            targetStore.httpApps.value
                .filter { it != app.packageName }
                .forEach { targetStore.setHttpCaptureEnabled(it, false) }
        }
        targetStore.setHttpCaptureEnabled(app.packageName, enabled)
        if (enabled) {
            TrafficController.start(context, app.packageName)
            notify("Traffic capture started for ${app.label}.")
        } else {
            targetStore.setHttpCaptureEnabled(app.packageName, false)
            TrafficController.stopIfActive(context, app.packageName)
            notify("Traffic capture disabled for ${app.label}.")
        }
    }

    fun clearHttpEntries() {
        HttpRepository.clearEntries()
    }

    fun showMessage(message: String) = notify(message)

    private fun validateTarget(target: LogTarget): Boolean {
        if (target.hasApp && (target.packageName == null || !ShellCommand.isValidPackage(target.packageName))) {
            notify("Invalid package name.")
            return false
        }
        return validateTag(target.tag)
    }

    private fun validateTag(tag: String): Boolean {
        if (!ShellCommand.isValidTag(tag)) {
            notify("Service TAG may only contain letters, numbers, '.', '_', ':', '/' and '-'.")
            return false
        }
        return true
    }

    private fun notify(message: String) {
        messagesChannel.trySend(message)
    }

    companion object {
        private const val MAX_VISIBLE_LINES = 4_000
        private const val APP_REFRESH_INTERVAL_MS = 30_000L
    }
}

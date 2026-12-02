package com.sky.log.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColor: Boolean = false,
    val accessPreference: AccessPreference = AccessPreference.AUTO,
    val bufferSize: Int = 12_000,
    val fontSize: Float = 13f,
    val autoScroll: Boolean = true,
    val wrapLines: Boolean = false,
    val keepScreenOn: Boolean = false,
    val stealthMode: Boolean = true,
    val privateLogcat: Boolean = true,
    val autoUpdateCheck: Boolean = true,
    val levels: Set<LogLevel> = LogLevel.all,
    val firstRun: Boolean = true,
)

/**
 * Small, dependency-free preference store. All reads are in-memory after the first load,
 * and writes are asynchronous (`apply`).
 */
class SettingsRepository private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings = AppSettings(
        themeMode = enumOr(prefs.getString(KEY_THEME, null), ThemeMode.DARK),
        dynamicColor = prefs.getBoolean(KEY_DYNAMIC, false),
        accessPreference = enumOr(prefs.getString(KEY_ACCESS, null), AccessPreference.AUTO),
        bufferSize = prefs.getInt(KEY_BUFFER, 12_000).coerceIn(MIN_BUFFER, MAX_BUFFER),
        fontSize = prefs.getFloat(KEY_FONT_SIZE, 13f).coerceIn(MIN_FONT, MAX_FONT),
        autoScroll = prefs.getBoolean(KEY_AUTO_SCROLL, true),
        wrapLines = prefs.getBoolean(KEY_WRAP, false),
        keepScreenOn = prefs.getBoolean(KEY_KEEP_AWAKE, false),
        stealthMode = prefs.getBoolean(KEY_STEALTH, true),
        privateLogcat = prefs.getBoolean(KEY_PRIVATE_LOGCAT, true),
        autoUpdateCheck = prefs.getBoolean(KEY_AUTO_UPDATE, true),
        levels = LogLevel.parseSet(prefs.getString(KEY_LEVELS, null)),
        firstRun = prefs.getBoolean(KEY_FIRST_RUN, true),
    )

    fun update(transform: (AppSettings) -> AppSettings) {
        val updated = _settings.updateAndGet { current -> transform(current) }
        persist(updated)
    }

    fun setThemeMode(mode: ThemeMode) = update { it.copy(themeMode = mode) }
    fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }
    fun setAccessPreference(pref: AccessPreference) = update { it.copy(accessPreference = pref) }
    fun setBufferSize(size: Int) = update { it.copy(bufferSize = size.coerceIn(MIN_BUFFER, MAX_BUFFER)) }
    fun setFontSize(size: Float) = update { it.copy(fontSize = size.coerceIn(MIN_FONT, MAX_FONT)) }
    fun setAutoScroll(enabled: Boolean) = update { it.copy(autoScroll = enabled) }
    fun setWrapLines(enabled: Boolean) = update { it.copy(wrapLines = enabled) }
    fun setKeepScreenOn(enabled: Boolean) = update { it.copy(keepScreenOn = enabled) }
    fun setStealthMode(enabled: Boolean) = update { it.copy(stealthMode = enabled) }
    fun setPrivateLogcat(enabled: Boolean) = update { it.copy(privateLogcat = enabled) }
    fun setAutoUpdateCheck(enabled: Boolean) = update { it.copy(autoUpdateCheck = enabled) }
    fun setLevels(levels: Set<LogLevel>) =
        update { it.copy(levels = levels.ifEmpty { LogLevel.all }) }

    fun completeFirstRun() = update { it.copy(firstRun = false) }

    fun reset() {
        prefs.edit().clear().apply()
        _settings.value = AppSettings()
    }

    private fun persist(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_THEME, settings.themeMode.name)
            .putBoolean(KEY_DYNAMIC, settings.dynamicColor)
            .putString(KEY_ACCESS, settings.accessPreference.name)
            .putInt(KEY_BUFFER, settings.bufferSize)
            .putFloat(KEY_FONT_SIZE, settings.fontSize)
            .putBoolean(KEY_AUTO_SCROLL, settings.autoScroll)
            .putBoolean(KEY_WRAP, settings.wrapLines)
            .putBoolean(KEY_KEEP_AWAKE, settings.keepScreenOn)
            .putBoolean(KEY_STEALTH, settings.stealthMode)
            .putBoolean(KEY_PRIVATE_LOGCAT, settings.privateLogcat)
            .putBoolean(KEY_AUTO_UPDATE, settings.autoUpdateCheck)
            .putString(KEY_LEVELS, settings.levels.joinToString(",") { it.name })
            .putBoolean(KEY_FIRST_RUN, settings.firstRun)
            .apply()
    }

    private inline fun <reified T : Enum<T>> enumOr(value: String?, fallback: T): T {
        if (value == null) return fallback
        return enumValues<T>().firstOrNull { it.name == value } ?: fallback
    }

    companion object {
        const val MIN_BUFFER = 2_000
        const val MAX_BUFFER = 50_000
        const val MIN_FONT = 10f
        const val MAX_FONT = 18f

        private const val PREFS_NAME = "skylog_settings"
        private const val KEY_THEME = "theme"
        private const val KEY_DYNAMIC = "dynamic_color"
        private const val KEY_ACCESS = "access_preference"
        private const val KEY_BUFFER = "buffer_size"
        private const val KEY_FONT_SIZE = "font_size"
        private const val KEY_AUTO_SCROLL = "auto_scroll"
        private const val KEY_WRAP = "wrap_lines"
        private const val KEY_KEEP_AWAKE = "keep_screen_on"
        private const val KEY_STEALTH = "stealth_mode"
        private const val KEY_PRIVATE_LOGCAT = "private_logcat"
        private const val KEY_AUTO_UPDATE = "auto_update_check"
        private const val KEY_LEVELS = "levels"
        private const val KEY_FIRST_RUN = "first_run"

        @Volatile
        private var instance: SettingsRepository? = null

        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}

/**
 * Stores the most recent target plus the optional per-application service tag.
 */
class TargetStore private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _target = MutableStateFlow(load())
    val target: StateFlow<LogTarget> = _target.asStateFlow()

    private val _activated = MutableStateFlow(loadActivated())
    val activated: StateFlow<Set<String>> = _activated.asStateFlow()

    private val _httpApps = MutableStateFlow(loadHttpApps())
    val httpApps: StateFlow<Set<String>> = _httpApps.asStateFlow()

    private val _activeTraffic = MutableStateFlow(prefs.getString(KEY_ACTIVE_TRAFFIC, null))
    val activeTraffic: StateFlow<String?> = _activeTraffic.asStateFlow()

    private fun load(): LogTarget {
        val pkg = prefs.getString(KEY_PACKAGE, null)
        val label = prefs.getString(KEY_LABEL, null)
        val tag = prefs.getString(KEY_TAG, "").orEmpty()
        return LogTarget(packageName = pkg, label = label, tag = tag)
    }

    private fun loadActivated(): Set<String> =
        prefs.getStringSet(KEY_ACTIVATED, emptySet())?.toSet().orEmpty()

    private fun loadHttpApps(): Set<String> =
        prefs.getStringSet(KEY_HTTP_APPS, emptySet())?.toSet().orEmpty()

    fun setTarget(packageName: String?, label: String?, tag: String) {
        val cleanTag = tag.trim()
        val target = LogTarget(packageName = packageName, label = label, tag = cleanTag)
        _target.value = target
        prefs.edit()
            .putString(KEY_PACKAGE, packageName)
            .putString(KEY_LABEL, label)
            .putString(KEY_TAG, cleanTag)
            .apply()
        if (packageName != null) {
            activate(packageName)
            prefs.edit().putLong("last_used_$packageName", System.currentTimeMillis()).apply()
        }
    }

    fun activate(packageName: String) {
        val current = _activated.value
        if (packageName in current) return
        val updated = current + packageName
        _activated.value = updated
        prefs.edit().putStringSet(KEY_ACTIVATED, updated).apply()
    }

    fun deactivate(packageName: String) {
        val current = _activated.value
        if (packageName !in current) return
        val updated = current - packageName
        _activated.value = updated
        prefs.edit().putStringSet(KEY_ACTIVATED, updated).apply()
    }

    fun clearActivated() {
        // Never remove the app that is currently being captured.
        val active = _target.value.packageName
        val updated = if (active != null) setOf(active) else emptySet()
        _activated.value = updated
        prefs.edit().putStringSet(KEY_ACTIVATED, updated).apply()
    }

    fun clear() {
        _target.value = LogTarget()
        prefs.edit().remove(KEY_PACKAGE).remove(KEY_LABEL).remove(KEY_TAG).apply()
    }

    fun getTag(packageName: String): String =
        prefs.getString("tag_$packageName", "").orEmpty()

    fun isHttpCaptureEnabled(packageName: String): Boolean =
        packageName in _httpApps.value

    fun setHttpCaptureEnabled(packageName: String, enabled: Boolean) {
        val current = _httpApps.value
        val updated = if (enabled) current + packageName else current - packageName
        _httpApps.value = updated
        prefs.edit().putStringSet(KEY_HTTP_APPS, updated).apply()
    }

    fun setActiveTraffic(packageName: String?) {
        _activeTraffic.value = packageName
        prefs.edit().putString(KEY_ACTIVE_TRAFFIC, packageName).apply()
    }

    fun activeTrafficPackage(): String? = _activeTraffic.value

    fun setTag(packageName: String, tag: String) {
        prefs.edit().putString("tag_$packageName", tag.trim()).apply()
        if (_target.value.packageName == packageName) {
            setTarget(packageName, _target.value.label, tag)
        }
    }

    fun clearTags() {
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith("tag_") || it.startsWith("last_used_") }
            .forEach(editor::remove)
        editor.apply()
    }

    fun setCaptureActive(active: Boolean) {
        prefs.edit().putBoolean(KEY_ACTIVE, active).apply()
    }

    fun isCaptureActive(): Boolean = prefs.getBoolean(KEY_ACTIVE, false)

    companion object {
        private const val PREFS_NAME = "skylog_targets"
        private const val KEY_PACKAGE = "target_package"
        private const val KEY_LABEL = "target_label"
        private const val KEY_TAG = "target_tag"
        private const val KEY_ACTIVE = "capture_active"
        private const val KEY_ACTIVATED = "activated_apps"
        private const val KEY_HTTP_APPS = "http_capture_apps"
        private const val KEY_ACTIVE_TRAFFIC = "active_traffic_package"

        @Volatile
        private var instance: TargetStore? = null

        fun get(context: Context): TargetStore =
            instance ?: synchronized(this) {
                instance ?: TargetStore(context.applicationContext).also { instance = it }
            }
    }
}

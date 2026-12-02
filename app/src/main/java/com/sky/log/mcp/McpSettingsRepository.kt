package com.sky.log.mcp

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import java.security.SecureRandom

enum class McpMode {
    LOCAL,
    REMOTE;

    val label: String
        get() = when (this) {
            LOCAL -> "Local"
            REMOTE -> "Remote"
        }

    val bindHost: String
        get() = when (this) {
            LOCAL -> "127.0.0.1"
            REMOTE -> "0.0.0.0"
        }
}

data class McpSettings(
    val enabled: Boolean = false,
    val mode: McpMode = McpMode.LOCAL,
    val interfacePreference: McpInterfacePreference = McpInterfacePreference.AUTO,
    val port: Int = 8765,
    val token: String = "",
    val allowActions: Boolean = false,
    val networkConsent: Boolean = false,
)

/**
 * Persistent configuration for SkyLogMCP. The token is generated once with a CSPRNG
 * and is required for every request, including localhost.
 */
class McpSettingsRepository private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<McpSettings> = _settings.asStateFlow()

    private fun load(): McpSettings {
        var token = prefs.getString(KEY_TOKEN, null).orEmpty()
        if (token.length < 16) {
            token = generateToken()
            prefs.edit().putString(KEY_TOKEN, token).apply()
        }
        return McpSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            mode = when (prefs.getString(KEY_MODE, null)) {
                McpMode.REMOTE.name -> McpMode.REMOTE
                else -> McpMode.LOCAL
            },
            interfacePreference = when (prefs.getString(KEY_INTERFACE, null)) {
                McpInterfacePreference.WIFI.name -> McpInterfacePreference.WIFI
                McpInterfacePreference.VPN.name -> McpInterfacePreference.VPN
                else -> McpInterfacePreference.AUTO
            },
            port = prefs.getInt(KEY_PORT, 8765).coerceIn(MIN_PORT, MAX_PORT),
            token = token,
            allowActions = prefs.getBoolean(KEY_ALLOW_ACTIONS, false),
            networkConsent = prefs.getBoolean(KEY_NETWORK_CONSENT, false),
        )
    }

    fun setEnabled(enabled: Boolean) = update { it.copy(enabled = enabled) }
    fun setMode(mode: McpMode) = update { it.copy(mode = mode) }
    fun setInterfacePreference(preference: McpInterfacePreference) =
        update { it.copy(interfacePreference = preference) }
    fun setPort(port: Int) = update { it.copy(port = port.coerceIn(MIN_PORT, MAX_PORT)) }
    fun setAllowActions(enabled: Boolean) = update { it.copy(allowActions = enabled) }
    fun setNetworkConsent(allowed: Boolean) = update { it.copy(networkConsent = allowed) }

    fun regenerateToken(): String {
        val token = generateToken()
        update { it.copy(token = token) }
        return token
    }

    private fun update(transform: (McpSettings) -> McpSettings) {
        val updated = _settings.updateAndGet(transform)
        prefs.edit()
            .putBoolean(KEY_ENABLED, updated.enabled)
            .putString(KEY_MODE, updated.mode.name)
            .putString(KEY_INTERFACE, updated.interfacePreference.name)
            .putInt(KEY_PORT, updated.port)
            .putString(KEY_TOKEN, updated.token)
            .putBoolean(KEY_ALLOW_ACTIONS, updated.allowActions)
            .putBoolean(KEY_NETWORK_CONSENT, updated.networkConsent)
            .apply()
    }

    private fun generateToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
    }

    companion object {
        const val DEFAULT_PORT = 8765
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535

        private const val PREFS_NAME = "skylog_mcp"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_MODE = "mode"
        private const val KEY_INTERFACE = "interface_preference"
        private const val KEY_PORT = "port"
        private const val KEY_TOKEN = "token"
        private const val KEY_ALLOW_ACTIONS = "allow_actions"
        private const val KEY_NETWORK_CONSENT = "network_consent"

        @Volatile
        private var instance: McpSettingsRepository? = null

        fun get(context: Context): McpSettingsRepository =
            instance ?: synchronized(this) {
                instance ?: McpSettingsRepository(context.applicationContext).also { instance = it }
            }
    }
}

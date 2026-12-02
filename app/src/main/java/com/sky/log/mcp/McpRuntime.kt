package com.sky.log.mcp

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class McpRuntimeState(
    val running: Boolean = false,
    val mode: McpMode = McpMode.LOCAL,
    val port: Int = McpSettingsRepository.DEFAULT_PORT,
    val error: String? = null,
    val startedAt: Long = 0L,
)

object McpRuntime {
    private val _state = MutableStateFlow(McpRuntimeState())
    val state: StateFlow<McpRuntimeState> = _state.asStateFlow()

    fun set(state: McpRuntimeState) {
        _state.value = state
    }

    fun failed(message: String) {
        _state.value = McpRuntimeState(error = message)
    }

    fun stopped() {
        _state.value = McpRuntimeState()
    }
}

object McpController {

    fun start(context: Context) {
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, McpServerService::class.java)
                    .setAction(McpServerService.ACTION_START),
            )
        } catch (_: Throwable) {
            McpRuntime.failed("Unable to start the MCP service.")
        }
    }

    fun restart(context: Context) {
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, McpServerService::class.java)
                    .setAction(McpServerService.ACTION_RESTART),
            )
        } catch (_: Throwable) {
            McpRuntime.failed("Unable to restart the MCP service.")
        }
    }

    fun stop(context: Context) {
        try {
            context.stopService(Intent(context, McpServerService::class.java))
        } finally {
            McpRuntime.stopped()
        }
    }

    fun sync(context: Context, settings: McpSettings) {
        val runtime = McpRuntime.state.value
        if (!settings.enabled || !settings.networkConsent) {
            if (runtime.running) {
                stop(context)
            } else if (runtime.error != null) {
                McpRuntime.stopped()
            }
            return
        }
        if (!runtime.running || runtime.mode != settings.mode || runtime.port != settings.port) {
            if (runtime.running) restart(context) else start(context)
        }
    }
}

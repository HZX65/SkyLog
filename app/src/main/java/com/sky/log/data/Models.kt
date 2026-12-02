package com.sky.log.data

import java.util.Locale

/** How SkyLog is allowed to talk to the privileged log stream. */
enum class AccessPreference {
    AUTO,
    ROOT,
    SHIZUKU;

    val label: String
        get() = when (this) {
            AUTO -> "Auto"
            ROOT -> "Root"
            SHIZUKU -> "Shizuku"
        }

    val description: String
        get() = when (this) {
            AUTO -> "Use Shizuku when available, otherwise root"
            ROOT -> "Always use a local su binary"
            SHIZUKU -> "Always use Shizuku / Sui / Shizuku-Next"
        }
}

/** The backend that was actually selected for a running operation. */
enum class BackendType {
    ROOT,
    SHIZUKU;

    val label: String
        get() = when (this) {
            ROOT -> "Root"
            SHIZUKU -> "Shizuku"
        }
}

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT;
}

enum class LogLevel(val letter: Char, val label: String) {
    VERBOSE('V', "Verbose"),
    DEBUG('D', "Debug"),
    INFO('I', "Info"),
    WARN('W', "Warn"),
    ERROR('E', "Error"),
    FATAL('F', "Fatal"),
    UNKNOWN('?', "Other");

    companion object {
        val all: Set<LogLevel> = entries.toSet()
        val pretty: Set<LogLevel> = setOf(DEBUG, INFO, WARN, ERROR, FATAL)

        fun fromLetter(letter: Char): LogLevel = when (letter.uppercaseChar()) {
            'V' -> VERBOSE
            'D' -> DEBUG
            'I' -> INFO
            'W' -> WARN
            'E' -> ERROR
            'F', 'A' -> FATAL
            else -> UNKNOWN
        }

        fun parseSet(value: String?): Set<LogLevel> {
            if (value.isNullOrBlank()) return all
            val parsed = value.split(',').mapNotNull { token ->
                entries.firstOrNull { it.name.equals(token.trim(), ignoreCase = true) }
            }.toSet()
            return parsed.ifEmpty { all }
        }
    }
}

data class LogLine(
    val id: Long,
    val raw: String,
    val timestamp: String?,
    val uid: Int?,
    val pid: Int?,
    val tid: Int?,
    val level: LogLevel,
    val tag: String?,
    val message: String,
) {
    val searchText: String by lazy {
        buildString {
            append(raw)
            tag?.let { append(' ').append(it) }
            pid?.let { append(' ').append(it) }
        }.lowercase(Locale.ROOT)
    }
}

/** packageName == null && tag is blank means "all logs". */
data class LogTarget(
    val packageName: String? = null,
    val label: String? = null,
    val tag: String = "",
) {
    val isAll: Boolean get() = packageName == null && tag.isBlank()
    val isPidMode: Boolean get() = !isAll && tag.isBlank()
    val hasApp: Boolean get() = packageName != null

    fun displayName(): String = when {
        tag.isNotBlank() && packageName != null -> label ?: packageName
        tag.isNotBlank() -> "Tag: $tag"
        packageName != null -> label ?: packageName
        else -> "All logs"
    }

    fun modeLabel(): String = when {
        tag.isNotBlank() && packageName != null -> "APP+TAG"
        tag.isNotBlank() -> "TAG"
        packageName != null -> "PID"
        else -> "ALL"
    }
}

enum class CapturePhase {
    IDLE,
    STARTING,
    WAITING,
    RUNNING,
    ERROR,
}

data class CaptureState(
    val phase: CapturePhase = CapturePhase.IDLE,
    val target: LogTarget? = null,
    val backend: BackendType? = null,
    val pid: Int? = null,
    val uid: Int? = null,
    val startedAt: Long = 0L,
    val message: String? = null,
) {
    val isActive: Boolean
        get() = phase == CapturePhase.STARTING ||
                phase == CapturePhase.WAITING ||
                phase == CapturePhase.RUNNING

    val isRunning: Boolean get() = phase == CapturePhase.RUNNING
}

data class LogStats(
    val captured: Long = 0L,
    val dropped: Long = 0L,
    val buffered: Int = 0,
    val maxLines: Int = 12_000,
    val lastLineAt: Long = 0L,
)

data class AppEntry(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val versionName: String?,
    val uid: Int,
    val enabled: Boolean,
)

data class AccessSnapshot(
    val rootPath: String? = null,
    val rootVerified: Boolean = false,
    val rootMessage: String? = null,
    val checkingRoot: Boolean = false,
    val shizukuInstalled: Boolean = false,
    val shizukuManagerPackage: String? = null,
    val shizukuManagerVersion: String? = null,
    val shizukuBinder: Boolean = false,
    val shizukuPermission: Boolean = false,
    val shizukuUid: Int = -1,
    val shizukuVersion: Int = -1,
    val isSui: Boolean = false,
    val isShizukuNext: Boolean = false,
    val isShizukuPlus: Boolean = false,
    val error: String? = null,
) {
    val shizukuReady: Boolean get() = shizukuBinder && shizukuPermission

    val rootDetected: Boolean get() = rootPath != null

    val managerLabel: String
        get() = when {
            isShizukuNext -> "Shizuku-Next"
            isShizukuPlus || shizukuManagerPackage == "af.shizuku.plus.api" -> "Shizuku+"
            shizukuInstalled -> "Shizuku"
            else -> "Shizuku"
        }

    /** The service that actually delivered the binder, not just an installed manager. */
    val activeServiceLabel: String
        get() = when {
            isSui -> "Sui"
            isShizukuNext -> "Shizuku-Next"
            isShizukuPlus || shizukuManagerPackage == "af.shizuku.plus.api" -> "Shizuku+"
            shizukuBinder -> "Shizuku"
            shizukuInstalled -> managerLabel
            else -> "Shizuku"
        }

    val activeServiceKind: String
        get() = when {
            isSui -> "ROOT MODULE"
            isShizukuNext -> "SHIZUKU FORK"
            isShizukuPlus -> "SHIZUKU FORK"
            shizukuBinder -> "SHIZUKU API"
            else -> "NOT RUNNING"
        }

    val anyAccessReady: Boolean get() = rootVerified || shizukuReady
}

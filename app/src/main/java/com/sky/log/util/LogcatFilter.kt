package com.sky.log.util

/**
 * Parsing/filtering for `logcat -v threadtime,uid`.
 *
 * The UID modifier inserts a UID field between the timestamp and the PID:
 *   11-22 12:34:02.455  10123 21399 21399 D Tag: message
 * It may also be a short user name such as `shell` or `u0_a1`.
 *
 * Private logcat mode uses this to filter by app UID entirely inside SkyLog,
 * so the target PID/TAG never appears in the root/shell logcat command line.
 * It also keeps system lifecycle lines (process death, ANR, kill) that mention
 * the target package even when they come from system_server.
 */
object LogcatFilter {

    private val UID_THREADTIME = Regex(
        """^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d{3})\s+(\S+)\s+(\d+)\s+(\d+)\s+([VDIWEFAS])\s+(.*?)\s*:\s?(.*)$"""
    )

    private val UID_NAME = Regex("""^u(\d+)_a(\d+)$""")

    private val LIFECYCLE_TAGS = setOf(
        "activitymanager",
        "am_proc_died",
        "am_proc_start",
        "am_kill",
        "am_anr",
        "am_crash",
        "lowmemorykiller",
        "lmkd",
        "zygote",
        "androidruntime",
        "debug",
        "libc",
        "art",
        "systemserver",
        "windowmanager",
        "inputdispatcher",
        "inputmanager",
        "packagemanager",
        "process",
        "crash_dump",
        "installd",
    )

    fun isUidFormat(line: String): Boolean = UID_THREADTIME.containsMatchIn(line)

    fun parseUidToken(token: String): Int? {
        val clean = token.trim().trimEnd(':')
        clean.toIntOrNull()?.let { return it }
        val match = UID_NAME.matchEntire(clean) ?: return null
        val user = match.groupValues[1].toIntOrNull() ?: return null
        val app = match.groupValues[2].toIntOrNull() ?: return null
        return user * 100_000 + 10_000 + app
    }

    fun uidName(uid: Int): String? {
        val userId = uid / 100_000
        val appId = uid % 100_000
        if (appId !in 10_000..19_999) return null
        return "u${userId}_a${appId - 10_000}"
    }

    fun tokenMatches(token: String, uid: Int): Boolean {
        val clean = token.trim().trimEnd(':')
        clean.toIntOrNull()?.let { return it == uid }
        return clean == uidName(uid)
    }

    fun matches(line: String, uid: Int, tag: String): Boolean =
        matches(line, uid, null, tag, null)

    /**
     * UID mode: pass uid and null pid.
     * PID fallback for shared UIDs: pass null uid and the resolved pid.
     * Lifecycle lines from system_server are included when they mention the package.
     */
    fun matches(
        line: String,
        uid: Int?,
        pid: Int?,
        tag: String,
        packageName: String?,
    ): Boolean {
        val match = UID_THREADTIME.matchEntire(line) ?: return false
        val lineTag = match.groupValues[6].trim()
        val linePid = match.groupValues[3].toIntOrNull()
        val lineUid = parseUidToken(match.groupValues[2])

        val isAppLine = (uid != null && lineUid == uid) || (pid != null && linePid == pid)
        if (isAppLine) {
            return tag.isBlank() || lineTag == tag
        }

        if (packageName != null &&
            lineTag.lowercase() in LIFECYCLE_TAGS &&
            containsPackage(line, packageName)
        ) {
            return true
        }
        return false
    }

    private fun containsPackage(text: String, packageName: String): Boolean {
        var index = text.indexOf(packageName)
        while (index >= 0) {
            val before = text.getOrNull(index - 1)
            val after = text.getOrNull(index + packageName.length)
            if (!isPackageChar(before) && !isPackageChar(after)) return true
            index = text.indexOf(packageName, index + 1)
        }
        return false
    }

    private fun isPackageChar(char: Char?): Boolean =
        char != null && (char.isLetterOrDigit() || char == '_' || char == '.')
}

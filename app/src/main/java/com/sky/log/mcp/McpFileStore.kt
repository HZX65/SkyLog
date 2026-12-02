package com.sky.log.mcp

import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

data class McpSharedFile(
    val file: File,
    val name: String,
    val mimeType: String,
    val expiresAt: Long,
)

/**
 * Short-lived downloads produced by MCP tools. Files live in the app cache and
 * are removed after [TTL_MS] or when the next request triggers cleanup.
 */
object McpFileStore {

    const val MAX_FILE_BYTES = 5L * 1024L * 1024L
    private const val TTL_MS = 10L * 60L * 1000L

    private val files = ConcurrentHashMap<String, McpSharedFile>()
    private val tokens = ConcurrentHashMap<String, String>()
    private val random = SecureRandom()

    fun register(file: File, name: String, mimeType: String): Pair<String, String>? {
        cleanup()
        if (!file.exists() || file.length() <= 0L || file.length() > MAX_FILE_BYTES) return null
        val id = token(18)
        val downloadToken = token(32)
        files[id] = McpSharedFile(
            file = file,
            name = name,
            mimeType = mimeType,
            expiresAt = System.currentTimeMillis() + TTL_MS,
        )
        tokens[id] = downloadToken
        return id to downloadToken
    }

    fun get(id: String, token: String): McpSharedFile? {
        cleanup()
        val entry = files[id] ?: return null
        val storedToken = tokens[id] ?: return null
        if (!MessageDigest.isEqual(
                storedToken.toByteArray(Charsets.UTF_8),
                token.toByteArray(Charsets.UTF_8),
            )
        ) {
            return null
        }
        return entry
    }

    fun cleanup() {
        val now = System.currentTimeMillis()
        files.entries.removeIf { entry ->
            if (entry.value.expiresAt < now) {
                tokens.remove(entry.key)
                entry.value.file.delete()
                true
            } else {
                false
            }
        }
    }

    private fun token(bytes: Int): String {
        val buffer = ByteArray(bytes)
        random.nextBytes(buffer)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer)
    }
}

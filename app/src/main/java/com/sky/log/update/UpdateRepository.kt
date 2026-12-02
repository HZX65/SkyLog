package com.sky.log.update

import com.sky.log.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class UpdateInfo(
    val versionName: String,
    val versionCode: Int,
    val title: String,
    val notes: String,
    val releaseUrl: String,
    val apkUrl: String?,
    val publishedAt: String,
)

/**
 * Public GitHub Releases reader. No token is embedded in the app.
 *
 * A release must include an `.apk` asset and preferably a line
 * `VersionCode: N` in the release notes so the app can compare builds reliably.
 */
object UpdateRepository {

    private const val API = "https://api.github.com/repos"
    private val VERSION_CODE = Regex("(?i)versionCode\\s*[:=]?\\s*(\\d+)")

    suspend fun latest(): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL("$API/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases/latest")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 12_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "SkyLog-Android/${BuildConfig.VERSION_NAME}")
            }
            val status = connection.responseCode
            if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext Result.success(null)
            }
            if (status != HttpURLConnection.HTTP_OK) {
                return@withContext Result.failure(
                    IllegalStateException("GitHub HTTP $status")
                )
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name").ifBlank { json.optString("name") }
            val version = tag.removePrefix("v").substringBefore('-').trim()
            if (version.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Release has no version tag."))
            }
            val notes = json.optString("body")
            val assets = json.optJSONArray("assets")
            var apk: String? = null
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apk = asset.optString("browser_download_url")
                        break
                    }
                }
            }
            val code = VERSION_CODE.find(notes)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            Result.success(
                UpdateInfo(
                    versionName = version,
                    versionCode = code,
                    title = json.optString("name").ifBlank { "SkyLog $version" },
                    notes = notes,
                    releaseUrl = json.optString("html_url"),
                    apkUrl = apk?.takeIf { it.isNotBlank() },
                    publishedAt = json.optString("published_at"),
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            connection?.disconnect()
        }
    }

    fun isNewer(info: UpdateInfo): Boolean {
        if (info.versionCode > 0 && BuildConfig.VERSION_CODE > 0) {
            return info.versionCode > BuildConfig.VERSION_CODE
        }
        return compareVersions(info.versionName, BuildConfig.VERSION_NAME) > 0
    }

    private fun compareVersions(remote: String, current: String): Int {
        val a = remote.split('.').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        val count = maxOf(a.size, b.size)
        for (i in 0 until count) {
            val left = a.getOrElse(i) { 0 }
            val right = b.getOrElse(i) { 0 }
            if (left != right) return left.compareTo(right)
        }
        return remote.lowercase(Locale.ROOT).compareTo(current.lowercase(Locale.ROOT))
    }
}

package com.sky.log.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

object AppRepository {

    suspend fun loadInstalledApps(context: Context): List<AppEntry> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val collator = Collator.getInstance(Locale.getDefault())
        val results = ArrayList<AppEntry>(256)

        // One PackageManager call for the whole list; per-package lookups are noticeably
        // slower on devices with several hundred installed packages.
        val packages = try {
            pm.getInstalledPackages(0)
        } catch (_: Throwable) {
            emptyList()
        }

        for (pkg in packages) {
            try {
                val info = pkg.applicationInfo ?: continue
                val label = info.loadLabel(pm)?.toString()?.trim().takeUnless { it.isNullOrEmpty() }
                    ?: info.packageName
                val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                results.add(
                    AppEntry(
                        packageName = info.packageName,
                        label = label,
                        isSystem = isSystem,
                        versionName = pkg.versionName,
                        uid = info.uid,
                        enabled = info.enabled,
                    )
                )
            } catch (_: Throwable) {
                // A single broken package should never take down the list.
            }
        }

        results.sortWith { a, b ->
            val byLabel = collator.compare(a.label, b.label)
            if (byLabel != 0) byLabel else a.packageName.compareTo(b.packageName)
        }
        results
    }

    fun iconFor(context: Context, packageName: String): Bitmap? = try {
        context.packageManager.getApplicationIcon(packageName).toBitmap(128, 128)
    } catch (_: Throwable) {
        null
    }
}

/**
 * Fallback mark used while an application icon is loading or when a package has no icon.
 */
fun Drawable?.safeBitmap(size: Int = 128): Bitmap? = try {
    this?.toBitmap(size, size)
} catch (_: Throwable) {
    null
}

package com.ewwo.ewwonettv.core

import android.content.Context
import com.ewwo.ewwonettv.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

object AssetBootstrap {
    private val lock = Any()
    private const val MIN_NON_EMPTY_JSON_BYTES = 3L

    @Volatile
    private var synced = false

    fun syncIfNeeded(context: Context) {
        if (synced) return
        synchronized(lock) {
            if (synced) return
            val dataDir = File(context.filesDir, "data")
            val assetFiles = runCatching { context.assets.list("data")?.toList().orEmpty() }.getOrDefault(emptyList())
            syncDataFiles(dataDir, BuildConfig.VERSION_NAME, assetFiles) { name ->
                context.assets.open("data/$name")
            }
            synced = true
        }
    }

    internal fun shouldSeedFile(dest: File): Boolean {
        return !dest.exists() || dest.length() < MIN_NON_EMPTY_JSON_BYTES
    }

    internal fun syncDataFiles(
        dataDir: File,
        currentVer: String,
        assetFiles: List<String>,
        openAsset: (String) -> InputStream
    ): Int {
        if (!dataDir.exists()) dataDir.mkdirs()

        val versionFile = File(dataDir, ".seed_version")
        val prevVer = runCatching {
            if (versionFile.exists()) versionFile.readText().trim() else ""
        }.getOrDefault("")
        var written = 0

        for (name in assetFiles) {
            if (!name.endsWith(".json")) continue
            val dest = File(dataDir, name)
            // Preserve discovered runtime pools across TV app upgrades; only seed missing or truncated files.
            if (!shouldSeedFile(dest)) continue
            val tmp = File(dataDir, "$name.tmp")
            try {
                openAsset(name).use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output) }
                }
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
                written++
            } catch (_: Exception) {
                runCatching { tmp.delete() }
            }
        }
        if (prevVer != currentVer) runCatching { versionFile.writeText(currentVer) }
        return written
    }
}

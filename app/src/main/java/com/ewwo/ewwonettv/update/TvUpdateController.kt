package com.ewwo.ewwonettv.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import com.ewwo.ewwonettv.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class TvReleaseInfo(
    val available: Boolean,
    val version: String,
    val url: String,
    val fileName: String,
    val sha256: String,
    val sizeBytes: Long,
    val notes: String
)

data class PendingTvUpdate(
    val version: String,
    val fileName: String,
    val filePath: String,
    val sha256: String,
    val sizeBytes: Long,
    val notes: String
)

/**
 * Self-contained Android TV OTA updater that strictly reads `androidTv` from `/api/latest`
 * (or falls back to the official GitHub Releases API `UpDate0909/EwwoNetTV`), automatically
 * tries direct connection first and then EwwoNet's local HTTP proxy (`proxyAddrProvider`)
 * when an ISP blocks Cloudflare Workers / GitHub, and verifies allowlisted HTTPS origin,
 * exact byte size, ZIP/APK header (`PK\x03\x04`), and SHA-256.
 */
object TvUpdateController {

    const val LATEST_API_URL = "https://ewwonet.ewwo.workers.dev/api/latest"
    const val GITHUB_LATEST_API_URL = "https://api.github.com/repos/UpDate0909/EwwoNetTV/releases/latest"
    private const val SITE_BASE = "https://ewwonet.ewwo.workers.dev"
    private const val PENDING_FILE_NAME = "pending_tv_update.json"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    private val ALLOWED_DOWNLOAD_PREFIXES = listOf(
        "https://ewwonet.ewwo.workers.dev/downloads/EwwoNetTV_",
        "https://github.com/UpDate0909/EwwoNetTV/releases/download/"
    )

    private val ALLOWED_REDIRECT_HOSTS = setOf(
        "ewwonet.ewwo.workers.dev",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    fun compareVersions(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val max = maxOf(pa.size, pb.size)
        for (i in 0 until max) {
            val va = if (i < pa.size) pa[i] else 0
            val vb = if (i < pb.size) pb[i] else 0
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun isAllowedTvDownloadUrl(rawUrl: String): Boolean {
        val clean = rawUrl.trim()
        if (clean.isEmpty() || clean.contains("..")) return false
        val normalized = if (clean.startsWith("/downloads/EwwoNetTV_")) "$SITE_BASE$clean" else clean
        if (!normalized.startsWith("https://")) return false
        if (!normalized.lowercase(Locale.ROOT).endsWith(".apk")) return false
        return ALLOWED_DOWNLOAD_PREFIXES.any { normalized.startsWith(it) }
    }

    fun resolveTvDownloadUrl(rawUrl: String): String {
        val clean = rawUrl.trim()
        return if (clean.startsWith("/downloads/")) "$SITE_BASE$clean" else clean
    }

    fun parseLatestTvRelease(rawJson: String): TvReleaseInfo? {
        val root = JSONObject(rawJson)
        val tv = root.optJSONObject("androidTv") ?: root.optJSONObject("android_tv") ?: return null
        val available = tv.optBoolean("available", false)
        val version = tv.optString("version", "").trim()
        val url = tv.optString("url", "").trim()
        val fileName = tv.optString("fileName", tv.optString("file_name", "")).trim()
        val sha256 = tv.optString("sha256", "").trim().lowercase(Locale.ROOT)
        val sizeBytes = tv.optLong("sizeBytes", tv.optLong("size_bytes", 0L))
        val notes = tv.optString("notes", "").trim()
        if (!available || version.isEmpty() || url.isEmpty() || !isAllowedTvDownloadUrl(url)) {
            return null
        }
        if (fileName.isNotEmpty() && (!fileName.startsWith("EwwoNetTV_") || fileName.contains("/") || fileName.contains("\\") || fileName.contains(".."))) {
            return null
        }
        return TvReleaseInfo(
            available = true,
            version = version,
            url = resolveTvDownloadUrl(url),
            fileName = fileName.ifEmpty { "EwwoNetTV_v$version.apk" },
            sha256 = sha256,
            sizeBytes = sizeBytes,
            notes = notes
        )
    }

    fun parseGitHubLatestTvRelease(rawJson: String): TvReleaseInfo? {
        val root = JSONObject(rawJson)
        val tag = root.optString("tag_name", "").trim().removePrefix("v").removePrefix("V")
        val body = root.optString("body", "").trim()
        val assets = root.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "").trim()
            val url = a.optString("browser_download_url", "").trim()
            val size = a.optLong("size", 0L)
            if (!name.startsWith("EwwoNetTV_") || !name.endsWith(".apk")) continue
            if (!isAllowedTvDownloadUrl(url)) continue
            if (name.contains("/") || name.contains("\\") || name.contains("..")) continue
            val digestRaw = a.optString("digest", "").trim().lowercase(Locale.ROOT)
            val shaFromDigest = if (digestRaw.startsWith("sha256:")) digestRaw.removePrefix("sha256:") else ""
            val shaFromBody = Regex("SHA-256:\\s*`?([0-9a-fA-F]{64})`?").find(body)?.groupValues?.get(1)?.lowercase(Locale.ROOT).orEmpty()
            val sha = shaFromDigest.ifEmpty { shaFromBody }
            if (tag.isEmpty()) return null
            return TvReleaseInfo(
                available = true,
                version = tag,
                url = url,
                fileName = name,
                sha256 = sha,
                sizeBytes = size,
                notes = body.take(240)
            )
        }
        return null
    }

    fun verifyApkFile(file: File, expectedSize: Long, expectedSha256: String): Boolean {
        if (!file.isFile) return false
        val len = file.length()
        if (len < 1024L) return false
        if (expectedSize > 0L && len != expectedSize) return false
        FileInputStream(file).use { fis ->
            val hdr = ByteArray(4)
            if (fis.read(hdr) != 4) return false
            if (hdr[0] != 0x50.toByte() || hdr[1] != 0x4B.toByte() || hdr[2] != 0x03.toByte() || hdr[3] != 0x04.toByte()) {
                return false
            }
        }
        if (expectedSha256.isNotEmpty()) {
            val actual = computeSha256(file)
            if (!actual.equals(expectedSha256, ignoreCase = true)) return false
        }
        return true
    }

    fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun loadPendingUpdate(updatesDir: File, currentVersion: String): PendingTvUpdate? {
        val meta = File(updatesDir, PENDING_FILE_NAME)
        if (!meta.isFile) return null
        return runCatching {
            val obj = JSONObject(meta.readText())
            val ver = obj.optString("version", "").trim()
            val fileName = obj.optString("file_name", "").trim()
            val path = obj.optString("file_path", "").trim()
            val sha = obj.optString("sha256", "").trim().lowercase(Locale.ROOT)
            val size = obj.optLong("size_bytes", 0L)
            val notes = obj.optString("notes", "").trim()
            if (ver.isEmpty() || compareVersions(ver, currentVersion) <= 0) {
                clearPendingUpdate(updatesDir)
                return null
            }
            val apk = File(path)
            val insideUpdates = apk.canonicalPath.startsWith(updatesDir.canonicalPath + File.separator)
            if (!insideUpdates || !verifyApkFile(apk, size, sha)) {
                clearPendingUpdate(updatesDir)
                return null
            }
            PendingTvUpdate(ver, fileName, apk.absolutePath, sha, size, notes)
        }.getOrNull()
    }

    fun savePendingUpdate(updatesDir: File, pending: PendingTvUpdate) {
        if (!updatesDir.exists()) updatesDir.mkdirs()
        val obj = JSONObject()
            .put("version", pending.version)
            .put("file_name", pending.fileName)
            .put("file_path", pending.filePath)
            .put("sha256", pending.sha256)
            .put("size_bytes", pending.sizeBytes)
            .put("notes", pending.notes)
        File(updatesDir, PENDING_FILE_NAME).writeText(obj.toString())
    }

    fun clearPendingUpdate(updatesDir: File) {
        runCatching { File(updatesDir, PENDING_FILE_NAME).delete() }
    }

    private fun parseProxyAddr(raw: String): Proxy? {
        val clean = raw.trim()
        val idx = clean.lastIndexOf(':')
        if (idx <= 0 || idx >= clean.length - 1) return null
        val host = clean.substring(0, idx).trim()
        val port = clean.substring(idx + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
    }

    private fun candidateProxies(proxyAddrProvider: () -> String): List<Proxy?> {
        val local = parseProxyAddr(proxyAddrProvider())
        return if (local != null) listOf(Proxy.NO_PROXY, local) else listOf(Proxy.NO_PROXY)
    }

    /**
     * Checks `/api/latest` and falls back to GitHub Releases API (direct, then through EwwoNet's
     * local HTTP proxy when available) so TV OTA works even if the ISP blocks Cloudflare Workers.
     */
    fun checkAndDownloadIfNewer(context: Context, proxyAddrProvider: () -> String = { "" }): PendingTvUpdate? {
        val updatesDir = File(context.filesDir, "updates")
        if (!updatesDir.exists()) updatesDir.mkdirs()
        loadPendingUpdate(updatesDir, BuildConfig.VERSION_NAME)?.let { return it }

        val proxies = candidateProxies(proxyAddrProvider)
        var rel: TvReleaseInfo? = null
        var lastApiErr: Throwable? = null
        var preferProxy: Proxy? = null

        val endpoints = listOf(
            LATEST_API_URL to ::parseLatestTvRelease,
            GITHUB_LATEST_API_URL to ::parseGitHubLatestTvRelease
        )
        outer@ for (px in proxies) {
            for ((url, parser) in endpoints) {
                try {
                    val json = httpGetText(url, px)
                    val parsed = parser(json)
                    if (parsed != null) {
                        rel = parsed
                        preferProxy = px
                        break@outer
                    }
                } catch (err: Throwable) {
                    lastApiErr = err
                }
            }
        }
        val release = rel ?: if (lastApiErr != null) {
            throw IllegalStateException("[API] ${lastApiErr.javaClass.simpleName}: ${lastApiErr.message ?: "нет ответа"}")
        } else {
            return null
        }

        if (compareVersions(release.version, BuildConfig.VERSION_NAME) <= 0) return null

        val dest = File(updatesDir, release.fileName)
        if (verifyApkFile(dest, release.sizeBytes, release.sha256)) {
            val pending = PendingTvUpdate(release.version, release.fileName, dest.absolutePath, release.sha256, release.sizeBytes, release.notes)
            savePendingUpdate(updatesDir, pending)
            return pending
        }

        val tmp = File(updatesDir, "${release.fileName}.tmp")
        val dlOrder = buildList {
            if (preferProxy != null) add(preferProxy)
            for (px in proxies) if (px != preferProxy) add(px)
        }
        val urlOrder = buildList {
            add(release.url)
            val ghUrl = "https://github.com/UpDate0909/EwwoNetTV/releases/download/v${release.version}/${release.fileName}"
            if (ghUrl != release.url) add(ghUrl)
        }
        var downloaded = false
        var lastDlErr: Throwable? = null
        dlOuter@ for (px in dlOrder) {
            for (dlUrl in urlOrder) {
                try {
                    downloadAllowlisted(dlUrl, tmp, px)
                    downloaded = true
                    break@dlOuter
                } catch (err: Throwable) {
                    lastDlErr = err
                    runCatching { tmp.delete() }
                }
            }
        }
        if (!downloaded) {
            throw IllegalStateException("[DL] ${lastDlErr?.javaClass?.simpleName}: ${lastDlErr?.message ?: "ошибка загрузки"}")
        }
        if (!verifyApkFile(tmp, release.sizeBytes, release.sha256)) {
            runCatching { tmp.delete() }
            throw IllegalStateException("[SHA] Проверка SHA-256 или размера обновления v${release.version} не пройдена")
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
        val pending = PendingTvUpdate(release.version, release.fileName, dest.absolutePath, release.sha256, dest.length(), release.notes)
        savePendingUpdate(updatesDir, pending)
        return pending
    }

    private fun openConn(u: URL, proxy: Proxy?): HttpURLConnection =
        (if (proxy != null && proxy != Proxy.NO_PROXY) u.openConnection(proxy) else u.openConnection()) as HttpURLConnection

    private fun httpGetText(urlStr: String, proxy: Proxy?): String {
        val conn = openConn(URL(urlStr), proxy).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "EwwoNetTV/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadAllowlisted(startUrl: String, destFile: File, proxy: Proxy?) {
        var cur = startUrl
        for (hop in 0 until 6) {
            val u = URL(cur)
            if (u.protocol != "https" || !ALLOWED_REDIRECT_HOSTS.contains(u.host.lowercase(Locale.ROOT))) {
                throw SecurityException("Заблокирован недоверенный URL обновления: $cur")
            }
            val conn = openConn(u, proxy).apply {
                connectTimeout = 18_000
                readTimeout = 90_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "EwwoNetTV/${BuildConfig.VERSION_NAME}")
            }
            try {
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (loc.isEmpty()) throw IllegalStateException("Пустой редирект при загрузке обновления")
                    cur = URL(u, loc).toString()
                    continue
                }
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                conn.inputStream.use { inp ->
                    FileOutputStream(destFile).use { out ->
                        inp.copyTo(out, 64 * 1024)
                    }
                }
                return
            } finally {
                conn.disconnect()
            }
        }
        throw IllegalStateException("Слишком много редиректов при загрузке обновления")
    }

    fun needsUnknownSourcesPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()

    fun launchVerifiedApkInstall(
        activity: ComponentActivity,
        pending: PendingTvUpdate,
        permissionLauncher: ActivityResultLauncher<Intent>,
        onPendingPermission: () -> Unit,
        onError: (String) -> Unit
    ) {
        val file = File(pending.filePath)
        if (!verifyApkFile(file, pending.sizeBytes, pending.sha256)) {
            onError("[SHA] Проверенный APK повреждён или отсутствует. Запустите проверку обновления снова.")
            return
        }
        if (needsUnknownSourcesPermission(activity)) {
            onPendingPermission()
            AlertDialog.Builder(activity)
                .setTitle("Разрешение на установку обновлений")
                .setMessage("Разрешите EwwoNet TV устанавливать проверенные обновления из этого источника в настройках ТВ.")
                .setPositiveButton("Открыть настройки") { _, _ ->
                    val pkgUri = Uri.parse("package:${activity.packageName}")
                    val fallbacks = listOf(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri),
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri),
                        Intent(Settings.ACTION_SECURITY_SETTINGS)
                    )
                    var opened = false
                    var lastErr: Throwable? = null
                    for (it in fallbacks) {
                        val res = runCatching { permissionLauncher.launch(it) }
                        if (res.isSuccess) {
                            opened = true
                            break
                        }
                        lastErr = res.exceptionOrNull()
                    }
                    if (!opened) {
                        onError("[INSTALL_PERM] Прошивка ТВ не открыла настройки установки: ${lastErr?.javaClass?.simpleName}: ${lastErr?.message}")
                    }
                }
                .setNegativeButton("Позже", null)
                .show()
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(activity, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        }.onFailure { err ->
            onError("[INSTALL] Не удалось открыть установщик ТВ: ${err.javaClass.simpleName}: ${err.message}")
        }
    }
}

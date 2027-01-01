package com.pixellive.bridge.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val latestVersion: String,
    val currentVersion: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val releasePageUrl: String,
    val isUpdateAvailable: Boolean
)

object AppUpdateChecker {

    const val REPO_OWNER = "NicolasNo4"
    const val REPO_NAME = "PixelLiveBridge"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val DIRECT_RAW_APK_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/raw/main/PixelLiveBridge.apk"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases"

    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Pure Kotlin semantic version comparator (e.g. "v2.2.1" > "2.2.0", "v2.10.0" > "v2.2.0").
     */
    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = parseVersionParts(remoteTag)
        val currentParts = parseVersionParts(currentVersion)
        if (remoteParts.isEmpty() || currentParts.isEmpty()) return false
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
            .substringBefore("-")
            .substringBefore("+")
        return cleaned.split(".")
            .mapNotNull { it.trim().toIntOrNull() }
    }

    suspend fun checkLatestRelease(currentVersion: String): Result<AppUpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "PixelLiveBridge/$currentVersion")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("GitHub API 返回 HTTP $code")
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = lenientJson.parseToJsonElement(body) as? JsonObject
                    ?: error("无法解析 GitHub Release JSON")

                val tagName = root["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (tagName.isBlank()) error("未获取到最新版本号")

                val releaseTitle = root["name"]?.jsonPrimitive?.contentOrNull?.trim()
                    .orEmpty()
                    .ifBlank { "Pixel Live Bridge $tagName" }
                val releaseNotes = root["body"]?.jsonPrimitive?.contentOrNull?.trim()
                    .orEmpty()
                    .ifBlank { "包含最新功能优化与问题修复。" }
                val htmlUrl = root["html_url"]?.jsonPrimitive?.contentOrNull?.trim()
                    .orEmpty()
                    .ifBlank { RELEASES_PAGE_URL }

                // Prefer attached .apk release asset if present, otherwise use our direct raw/main APK URL
                val assetApkUrl = (root["assets"] as? JsonArray)
                    ?.mapNotNull { it as? JsonObject }
                    ?.firstOrNull { obj ->
                        val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        name.endsWith(".apk", ignoreCase = true)
                    }
                    ?.get("browser_download_url")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.startsWith("https://") }

                val downloadUrl = assetApkUrl ?: DIRECT_RAW_APK_URL
                AppUpdateInfo(
                    latestVersion = tagName,
                    currentVersion = currentVersion,
                    releaseTitle = releaseTitle,
                    releaseNotes = releaseNotes,
                    apkDownloadUrl = downloadUrl,
                    releasePageUrl = htmlUrl,
                    isUpdateAvailable = isNewerVersion(tagName, currentVersion)
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        versionTag: String,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean older cached APKs
            updatesDir.listFiles()?.forEach { runCatching { it.delete() } }

            val safeTag = versionTag.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val targetFile = File(updatesDir, "PixelLiveBridge-$safeTag.apk")

            var currentUrl = apkUrl
            var redirects = 0
            var conn: HttpURLConnection
            while (true) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "PixelLiveBridge-Updater")
                }
                val code = conn.responseCode
                if (code in 300..399 && redirects < 5) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) error("重定向地址为空")
                    currentUrl = location
                    redirects++
                } else if (code in 200..299) {
                    break
                } else {
                    conn.disconnect()
                    error("下载失败 (HTTP $code)")
                }
            }

            try {
                val totalBytes = conn.contentLengthLong
                var downloaded = 0L
                var lastPct = -1
                conn.inputStream.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }
                if (targetFile.length() < 100_000L) {
                    error("下载文件异常（体积过小），请改用浏览器下载")
                }
                onProgress(100)
                targetFile
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Launches Android's native APK installer.
     * Returns false if the user still needs to grant "Install unknown apps" permission first
     * (in which case it opens the system permission screen directly).
     */
    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return false
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
        return true
    }

    fun openInBrowser(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}

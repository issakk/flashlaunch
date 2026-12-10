package com.flashlaunch.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.flashlaunch.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** One published build, as described by the project's GitHub releases. */
data class Release(
    val versionCode: Int,
    val title: String,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
)

sealed interface UpdateCheck {
    data object UpToDate : UpdateCheck
    data class Available(val release: Release) : UpdateCheck
    data class Failed(val reason: String) : UpdateCheck
}

/**
 * Update check against the project's GitHub releases.
 *
 * The release tag is the Android versionCode (`v17`), so "newer" means exactly
 * "the system would accept this as an upgrade". The check only runs when the
 * user asks for it; nothing but ordinary HTTP headers leaves the device and
 * there is no telemetry.
 */
object Updater {

    private const val REPO = "issakk/flashlaunch"
    private const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private const val WEB_LATEST = "https://github.com/$REPO/releases/latest"

    /** Asset name is fixed, so `/releases/latest/download/<name>` always works. */
    private const val APK_NAME = "app-release.apk"

    suspend fun check(): UpdateCheck = withContext(Dispatchers.IO) { fetchLatest() }

    private fun fetchLatest(): UpdateCheck = try {
        apiLatest()
    } catch (t: Throwable) {
        // Only a rate-limited API (403/429) is worth the second try; a dead
        // network would fail the same way again, just later.
        val limited = t.message.orEmpty().let {
            it.startsWith("HTTP 403") || it.startsWith("HTTP 429")
        }
        if (!limited) {
            UpdateCheck.Failed(describe(t))
        } else {
            try {
                redirectLatest()
            } catch (ignored: Throwable) {
                UpdateCheck.Failed(describe(t))
            }
        }
    }

    private fun apiLatest(): UpdateCheck {
        val json = JSONObject(httpGet(API_LATEST, "application/vnd.github+json"))
        val tag = json.optString("tag_name").trim()
        val remote = tag.trimStart('v', 'V').toIntOrNull()
            ?: return UpdateCheck.Failed("认不出发布版本号：$tag")
        if (remote <= BuildConfig.VERSION_CODE) return UpdateCheck.UpToDate
        val apk = apkAsset(json) ?: return UpdateCheck.Failed("这个版本没有附带安装包")
        return UpdateCheck.Available(
            Release(
                versionCode = remote,
                title = json.optString("name").ifBlank { tag },
                notes = json.optString("body").trim(),
                apkUrl = apk.optString("browser_download_url"),
                sizeBytes = apk.optLong("size"),
            )
        )
    }

    /** Fallback check: read the tag out of `/releases/latest`'s Location header. */
    private fun redirectLatest(): UpdateCheck {
        val conn = open(WEB_LATEST, "text/html").apply { instanceFollowRedirects = false }
        try {
            val code = conn.responseCode
            if (code !in 300..399) throw IOException("HTTP $code")
            val location = conn.getHeaderField("Location").orEmpty()
            val tag = location.substringAfterLast("/releases/tag/", "")
            if (tag.isEmpty()) return UpdateCheck.Failed("还没有发布过版本")
            val remote = tag.trimStart('v', 'V').toIntOrNull()
                ?: return UpdateCheck.Failed("认不出发布版本号：$tag")
            if (remote <= BuildConfig.VERSION_CODE) return UpdateCheck.UpToDate
            return UpdateCheck.Available(
                Release(
                    versionCode = remote,
                    title = tag,
                    notes = "",
                    apkUrl = "$WEB_LATEST/download/$APK_NAME",
                    sizeBytes = 0,
                )
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun apkAsset(json: JSONObject): JSONObject? {
        val assets = json.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name").endsWith(".apk", ignoreCase = true)) return asset
        }
        return null
    }

    /**
     * Streams the APK into the cache directory. Progress is reported 0..100.
     * A leftover `.part` file is never installed, so an interrupted download
     * cannot hand the installer a half APK.
     */
    suspend fun download(
        context: Context,
        release: Release,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "flashlaunch-${release.versionCode}.apk")
        // A previous attempt may have finished while the installer still needed
        // permission: reuse that file instead of downloading it again.
        if (apk.isFile && (release.sizeBytes <= 0 || apk.length() == release.sizeBytes)) {
            onProgress(100)
            return@withContext apk
        }
        val part = File(dir, "flashlaunch-${release.versionCode}.part")
        val conn = open(release.apkUrl, "application/octet-stream")
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.sizeBytes
            var copied = 0L
            var reported = -1
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (total > 0) {
                            val percent = ((copied * 100) / total).toInt().coerceIn(0, 100)
                            if (percent != reported) {
                                reported = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            if (apk.exists()) apk.delete()
            if (!part.renameTo(apk)) {
                part.copyTo(apk, overwrite = true)
                part.delete()
            }
            onProgress(100)
            apk
        } catch (t: Throwable) {
            throw IOException(describe(t), t)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Hands the APK to the system's package-installer intent. Whatever handles
     * that intent wins: the stock installer, a locked third-party installer
     * (InstallerX / InstallerX Revived), or the user's pick from the chooser.
     *
     * Deliberately no `canRequestPackageInstalls()` gate: a privileged
     * installer does its own install and never needs this app to hold that
     * permission. The stock installer asks for it itself when it is the one
     * receiving the file.
     */
    fun install(context: Context, apk: File): Boolean {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val installed = runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
        if (!installed) {
            // Nothing on the device can take an APK: at least surface the switch.
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                        .setData(Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        return installed
    }

    private fun httpGet(url: String, accept: String): String {
        val conn = open(url, accept)
        try {
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "FlashLaunch/${BuildConfig.VERSION_NAME}")
        }

    private fun describe(t: Throwable): String {
        val message = t.message.orEmpty()
        return when {
            t is UnknownHostException -> "网络不可用，检查网络后重试"
            t is SocketTimeoutException -> "连接 GitHub 超时，稍后再试"
            message.startsWith("HTTP 403") -> "GitHub 接口限流了，过一会儿再试"
            message.startsWith("HTTP 404") -> "还没有发布过版本"
            message.startsWith("HTTP ") -> "GitHub 返回 $message"
            message.isNotEmpty() -> message
            else -> "网络请求失败"
        }
    }
}

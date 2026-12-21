package com.padlink.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A newer release on GitHub with a phone download. */
data class Release(val version: String, val apkUrl: String, val sha256: String?, val size: Long)

/** Pure helpers (unit-tested). */
object Releases {
    const val REPO = "amirulaimanazlin/PadLink"
    const val ASSET = "PadLink.apk"

    /** "v1.2.3" → [1, 2, 3]; null if it isn't a version. */
    fun parseVersion(tag: String): List<Int>? {
        val core = tag.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        val parts = core.split('.')
        if (parts.isEmpty() || parts.size > 4) return null
        return parts.map { it.toIntOrNull() ?: return null }.let { it + List(3 - minOf(3, it.size)) { 0 } }
    }

    fun isNewer(tag: String, current: String): Boolean {
        val a = parseVersion(tag) ?: return false
        val b = parseVersion(current) ?: return true
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** The SHA-256 for [name] in a release's SHA256SUMS.txt (lines of "hash  name" or "hash *name"). */
    fun shaFor(sums: String, name: String): String? = sums.lineSequence()
        .map { it.trim().split(Regex("\\s+")) }
        .firstOrNull { it.size == 2 && it[1].removePrefix("*").equals(name, ignoreCase = true) }
        ?.get(0)?.takeIf { it.length == 64 && it.all { c -> c.isDigit() || c.lowercaseChar() in 'a'..'f' } }

    /** The release in GitHub's "latest release" JSON, if it's newer than [current] and has the APK. */
    fun newerRelease(json: JSONObject, current: String): Release? {
        val tag = json.optString("tag_name")
        if (json.optBoolean("draft") || json.optBoolean("prerelease") || !isNewer(tag, current)) return null
        val assets = json.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (!a.optString("name").equals(ASSET, ignoreCase = true)) continue
            val url = a.optString("browser_download_url")
            if (!url.startsWith("https://github.com/$REPO/releases/download/")) return null
            val digest = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
            return Release(tag.removePrefix("v"), url, digest, a.optLong("size"))
        }
        return null
    }
}

/**
 * Checks GitHub for a newer PadLink and installs it: downloads the APK, checks its SHA-256 against
 * what GitHub reports, and opens Android's installer (sideloaded apps can't update silently, so
 * it's one tap on "Install").
 */
class AppUpdater(private val context: Context) {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data object CheckFailed : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release) : State
        data class Failed(val release: Release, val message: String) : State
    }

    @Volatile private var lastCheck = 0L
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    val currentVersion: String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    /**
     * Looks for a newer release. [manual] (the Check for updates button) also reports "up to date"
     * and failures; the automatic check stays quiet unless there's an update.
     */
    suspend fun check(manual: Boolean = false, maxAgeMs: Long = 0) {
        if (_state.value is State.Downloading || _state.value is State.Checking) return
        val now = System.currentTimeMillis()
        if (!manual && maxAgeMs > 0 && now - lastCheck < maxAgeMs) return
        lastCheck = now
        val before = _state.value
        if (manual) _state.value = State.Checking
        val result = withContext(Dispatchers.IO) {
            runCatching {
                try {
                    val json = JSONObject(httpGet("https://api.github.com/repos/${Releases.REPO}/releases/latest").decodeToString())
                    Releases.newerRelease(json, currentVersion)
                } catch (e: IOException) {
                    // GitHub allows 60 API calls an hour per home connection, shared by every PadLink on it.
                    if (e.message != "HTTP 403" && e.message != "HTTP 429") throw e
                    latestFromPage()
                }
            }
        }
        val release = result.getOrNull()
        _state.value = when {
            release != null -> State.Available(release)
            !manual -> before
            result.isSuccess -> State.UpToDate
            else -> State.CheckFailed
        }
    }

    /** Hides the banner until the next check finds it again. */
    fun dismiss() {
        if (_state.value !is State.Downloading) _state.value = State.Idle
    }

    /** Downloads [release] and opens the installer. */
    suspend fun install(release: Release) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            // First time only: Android asks the user to allow PadLink to install updates.
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            _state.value = State.Available(release)
            return
        }
        _state.value = State.Downloading(release)
        try {
            val file = withContext(Dispatchers.IO) {
                val bytes = httpGet(release.apkUrl)
                if (release.size > 0 && bytes.size.toLong() != release.size) throw IOException("The download was incomplete.")
                release.sha256?.let { expected ->
                    val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expected, ignoreCase = true)) throw IOException("The download didn't match the release.")
                }
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                File(dir, "PadLink-${release.version}.apk").apply { writeBytes(bytes) }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            _state.value = State.Available(release)
        } catch (e: Exception) {
            _state.value = State.Failed(release, e.message ?: "Download failed.")
        }
    }

    /**
     * The latest release without GitHub's API: the version from where the releases page redirects,
     * the checksum from the release's SHA256SUMS.txt. Never offers an update it can't check.
     */
    private fun latestFromPage(): Release? {
        val conn = URL("https://github.com/${Releases.REPO}/releases/latest").openConnection() as HttpURLConnection
        val location = try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "PadLink-updater")
            conn.responseCode
            conn.getHeaderField("Location") ?: throw IOException("no latest release")
        } finally {
            conn.disconnect()
        }
        val tag = location.substringAfterLast("/tag/", "")
        if (!Regex("v?\\d+(\\.\\d+){1,3}").matches(tag)) throw IOException("odd release tag")
        if (!Releases.isNewer(tag, currentVersion)) return null
        val base = "https://github.com/${Releases.REPO}/releases/download/$tag"
        val sha = Releases.shaFor(httpGet("$base/SHA256SUMS.txt").decodeToString(), Releases.ASSET) ?: return null
        return Release(tag.removePrefix("v"), "$base/${Releases.ASSET}", sha, -1)
    }

    private fun httpGet(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "PadLink-updater")
            conn.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}

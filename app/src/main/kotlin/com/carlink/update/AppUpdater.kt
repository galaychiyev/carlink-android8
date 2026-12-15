package com.carlink.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.carlink.logging.logInfo
import com.carlink.logging.logWarn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** A published release that is newer than the installed app. */
data class UpdateInfo(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val sizeBytes: Long,
    /** Lowercase hex SHA-256 published by GitHub, or null when the API did not return one. */
    val sha256: String?,
)

enum class UpdateError { NETWORK, BAD_FILE, NO_INSTALLER }

sealed interface UpdateState {
    data object Idle : UpdateState

    data object Checking : UpdateState

    data object UpToDate : UpdateState

    /** [info] is kept when a download/install failed, so the user can simply retry. */
    data class Failed(
        val error: UpdateError,
        val info: UpdateInfo?,
    ) : UpdateState

    data class Available(
        val info: UpdateInfo,
    ) : UpdateState

    data class Downloading(
        val info: UpdateInfo,
        val bytes: Long,
    ) : UpdateState

    data class Ready(
        val info: UpdateInfo,
        val file: File,
    ) : UpdateState
}

/** The newer release this state knows about, if any. */
val UpdateState.update: UpdateInfo?
    get() =
        when (this) {
            is UpdateState.Available -> info
            is UpdateState.Downloading -> info
            is UpdateState.Ready -> info
            is UpdateState.Failed -> info
            UpdateState.Idle, UpdateState.Checking, UpdateState.UpToDate -> null
        }

/** Compares dotted versions numerically ("v1.10.0" is newer than "1.9"). */
internal fun isNewerVersion(
    candidate: String,
    current: String,
): Boolean {
    fun parts(v: String) = v.trim().removePrefix("v").split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
    val a = parts(candidate)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
        if (diff != 0) return diff > 0
    }
    return false
}

/** Release notes as plain text: no Markdown marks, and without the "Install" section. */
internal fun cleanReleaseNotes(markdown: String): String {
    val out = StringBuilder()
    var skipping = false
    for (raw in markdown.lines()) {
        val line = raw.trimEnd()
        if (line.startsWith("#")) {
            val title = line.trimStart('#').trim()
            skipping = title.equals("Install", ignoreCase = true)
            if (!skipping) out.append(title).append('\n')
        } else if (!skipping && line.isNotBlank()) {
            val text = line.replace("**", "").replace("`", "")
            out.append(if (text.startsWith("- ")) "• " + text.drop(2) else text).append('\n')
        }
    }
    return out.toString().trim()
}

/**
 * Updates from the project's public GitHub releases: check, download, hand over to the system
 * installer (which always asks the user, and rejects an APK signed with another key).
 *
 * Process-wide, with its own scope, so a download survives closing the dialog. The only
 * requests made are the release lookup and the APK download; nothing about the user is sent.
 */
object AppUpdater {
    private const val LATEST_URL = "https://api.github.com/repos/galaychiyev/carlink-android8/releases/latest"
    private const val DOWNLOAD_PREFIX = "https://github.com/galaychiyev/carlink-android8/releases/download/"
    private const val PREFS_NAME = "carlink_update"
    private const val KEY_LAST_CHECK = "last_check"
    private const val KEY_FOUND = "found_release"
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val TIMEOUT_MS = 15_000
    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    private const val TAG = "UPDATE"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var downloadJob: Job? = null

    /**
     * Silent check, at most once a day. A failed one (no internet) is not counted, so the next
     * call tries again. An update found earlier is restored without using the network.
     */
    fun autoCheck(context: Context) {
        val app = context.applicationContext
        if (_state.value != UpdateState.Idle && _state.value != UpdateState.UpToDate) return
        val prefs = prefs(app)
        val saved = prefs.getString(KEY_FOUND, null)?.let { runCatching { parseRelease(it) }.getOrNull() }
        if (saved != null && isNewerVersion(saved.version, installedVersion(app))) {
            _state.value = UpdateState.Available(saved)
        }
        val last = prefs.getLong(KEY_LAST_CHECK, 0L)
        // A "last check" in the future means the head unit clock was reset: check again.
        if (System.currentTimeMillis() - last in 0 until DAY_MS) return
        scope.launch { check(app, silent = true) }
    }

    /** Check requested by the user: shows progress and errors. */
    fun checkNow(context: Context) {
        val app = context.applicationContext
        val now = _state.value
        if (now is UpdateState.Checking || now is UpdateState.Downloading || now is UpdateState.Ready) return
        _state.value = UpdateState.Checking
        scope.launch { check(app, silent = false) }
    }

    private fun check(
        app: Context,
        silent: Boolean,
    ) {
        val before = _state.value
        val result =
            try {
                val body = open(LATEST_URL).useConnection { it.inputStream.bufferedReader().readText() }
                val info = parseRelease(body)
                val newer = isNewerVersion(info.version, installedVersion(app))
                prefs(app)
                    .edit()
                    .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
                    .putString(KEY_FOUND, if (newer) body else null)
                    .apply()
                logInfo("[UPDATE] Latest release ${info.version}, newer=$newer", tag = TAG)
                if (newer) UpdateState.Available(info) else UpdateState.UpToDate
            } catch (e: Exception) {
                logWarn("[UPDATE] Check failed: ${e.message}", tag = TAG)
                if (silent) return
                UpdateState.Failed(UpdateError.NETWORK, null)
            }
        // A silent check must not overwrite something the user started in the meantime.
        _state.compareAndSet(before, result)
    }

    fun download(context: Context) {
        val app = context.applicationContext
        val info = _state.value.update ?: return
        if (_state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Downloading(info, 0)
        downloadJob =
            scope.launch {
                try {
                    val file = fetchApk(app, info) { bytes ->
                        ensureActive()
                        _state.value = UpdateState.Downloading(info, bytes)
                    }
                    ensureActive()
                    logInfo("[UPDATE] Downloaded ${info.version} (${file.length()} bytes)", tag = TAG)
                    _state.value = UpdateState.Ready(info, file)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ensureActive()
                    logWarn("[UPDATE] Download failed: ${e.message}", tag = TAG)
                    val error = if (e is BadFileException) UpdateError.BAD_FILE else UpdateError.NETWORK
                    _state.value = UpdateState.Failed(error, info)
                }
            }
    }

    fun cancelDownload() {
        val info = (_state.value as? UpdateState.Downloading)?.info ?: return
        downloadJob?.cancel()
        _state.value = UpdateState.Available(info)
    }

    /** Opens the system installer for the downloaded APK. */
    fun install(context: Context) {
        val ready = _state.value as? UpdateState.Ready ?: return
        // Android may clear the cache folder while the app is open.
        if (!ready.file.exists()) {
            _state.value = UpdateState.Available(ready.info)
            return
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.albumart", ready.file)
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            logInfo("[UPDATE] Installer opened for ${ready.info.version}", tag = TAG)
        } catch (e: ActivityNotFoundException) {
            logWarn("[UPDATE] No package installer: ${e.message}", tag = TAG)
            _state.value = UpdateState.Failed(UpdateError.NO_INSTALLER, ready.info)
        }
    }

    private class BadFileException(
        message: String,
    ) : IOException(message)

    private fun fetchApk(
        app: Context,
        info: UpdateInfo,
        onProgress: (Long) -> Unit,
    ): File {
        val dir = File(app.cacheDir, "updates")
        dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("cannot create ${dir.name}")
        val file = File(dir, "carlink-${info.version}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        open(info.apkUrl).useConnection { connection ->
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        total += n
                        if (total > MAX_APK_BYTES) throw BadFileException("file too large")
                        onProgress(total)
                    }
                }
            }
        }
        // A dropped connection can end the stream early without an exception.
        if (info.sizeBytes > 0 && total < info.sizeBytes) throw IOException("incomplete: $total of ${info.sizeBytes}")
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (info.sha256 != null && info.sha256 != actual) throw BadFileException("SHA-256 mismatch")
        val archive =
            app.packageManager.getPackageArchiveInfo(file.path, 0)
                ?: throw BadFileException("not a readable APK")
        val installed = app.packageManager.getPackageInfo(app.packageName, 0)
        if (archive.packageName != app.packageName) throw BadFileException("wrong package ${archive.packageName}")
        if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) {
            throw BadFileException("versionCode is not newer")
        }
        return file
    }

    internal fun parseRelease(json: String): UpdateInfo {
        val release = JSONObject(json)
        val assets = release.getJSONArray("assets")
        val apk =
            (0 until assets.length())
                .map { assets.getJSONObject(it) }
                .firstOrNull { it.getString("name").endsWith(".apk") }
                ?: throw IOException("release has no APK")
        val url = apk.getString("browser_download_url")
        if (!url.startsWith(DOWNLOAD_PREFIX)) throw IOException("unexpected download address")
        return UpdateInfo(
            version = release.getString("tag_name").removePrefix("v"),
            notes = cleanReleaseNotes(release.optString("body")),
            apkUrl = url,
            sizeBytes = apk.optLong("size"),
            sha256 = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
        )
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            // GitHub rejects requests without a User-Agent.
            setRequestProperty("User-Agent", "Android")
        }

    private inline fun <T> HttpURLConnection.useConnection(block: (HttpURLConnection) -> T): T =
        try {
            if (responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP $responseCode")
            block(this)
        } finally {
            disconnect()
        }

    private fun prefs(app: Context) = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun installedVersion(app: Context): String =
        app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "0"
}

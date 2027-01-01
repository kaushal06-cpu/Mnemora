package app.mnemora.capture

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppUpdateInfo
import app.mnemora.domain.AppUpdateRules
import app.mnemora.domain.GitHubReleaseAsset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

enum class UpdateStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    FAILED,
}

enum class InstallLaunchResult {
    LAUNCHED,
    NEEDS_PERMISSION,
    MISSING_FILE,
    FAILED,
}

data class AppUpdateUiState(
    val status: UpdateStatus = UpdateStatus.IDLE,
    val currentBuildNumber: Int = 1,
    val availableUpdate: AppUpdateInfo? = null,
    val downloadProgressPct: Int = 0,
    val readyApkPath: String? = null,
    val verifiedSha256: Boolean = false,
    val lastCheckedMs: Long? = null,
    val statusMessage: String? = null,
)

/**
 * Checks GitHub Releases (kaushal06-cpu/Mnemora) for newer builds, downloads the APK over HTTPS
 * only from allowlisted GitHub hosts into cacheDir/updates/, verifies the SHA-256 digest and
 * archive package name/versionCode, and launches Android's standard one-tap package installer.
 */
object AppUpdateManager {
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_JSON_BYTES = 512 * 1024
    private const val MAX_SHA_BYTES = 4 * 1024
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L
    private const val AUTO_CHECK_THROTTLE_MS = 15 * 60_000L
    private const val READY_APK_FILENAME = "mnemora-update.apk"

    private val busy = AtomicBoolean(false)
    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    fun currentBuildNumber(context: Context): Int = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
    }.getOrDefault(1)

    fun updatesDir(context: Context): File = File(context.cacheDir, "updates").apply { mkdirs() }

    /**
     * Deletes any cached update APK whose version is already installed or older.
     */
    fun cleanupOldUpdates(context: Context) {
        val currentBuild = currentBuildNumber(context)
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) return
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (file.name.endsWith(".part")) {
                file.delete()
                continue
            }
            if (file.name == READY_APK_FILENAME) {
                val archive = runCatching {
                    context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                }.getOrNull()
                if (archive == null || archive.packageName != context.packageName || archive.longVersionCode <= currentBuild) {
                    file.delete()
                }
            }
        }
        val curr = _state.value
        if (curr.currentBuildNumber != currentBuild) {
            _state.value = curr.copy(currentBuildNumber = currentBuild)
        }
    }

    fun checkForUpdateAsync(
        context: Context,
        force: Boolean = false,
        autoDownloadOnWifi: Boolean = false,
    ) {
        val appCtx = context.applicationContext
        Thread {
            checkForUpdateSync(appCtx, force = force, autoDownloadOnWifi = autoDownloadOnWifi)
        }.apply {
            isDaemon = true
            name = "mnemora-update-check"
        }.start()
    }

    fun checkForUpdateSync(
        context: Context,
        force: Boolean = false,
        autoDownloadOnWifi: Boolean = false,
    ): AppUpdateInfo? {
        val appCtx = context.applicationContext
        val installed = currentBuildNumber(appCtx)
        val store = AppSwitchStore.get(appCtx)
        val nowMs = System.currentTimeMillis()
        val prev = _state.value

        if (!force && prev.lastCheckedMs != null && (nowMs - prev.lastCheckedMs) < AUTO_CHECK_THROTTLE_MS) {
            return prev.availableUpdate
        }
        if (!force && !store.isAutoUpdateEnabled()) {
            return null
        }
        if (!busy.compareAndSet(false, true)) {
            return prev.availableUpdate
        }

        _state.value = prev.copy(
            status = UpdateStatus.CHECKING,
            currentBuildNumber = installed,
            statusMessage = "Checking GitHub for new builds…",
        )

        var foundUpdate: AppUpdateInfo? = null
        try {
            val jsonBytes = fetchAllowedBytes(
                startUrl = AppUpdateRules.LATEST_RELEASE_API_URL,
                accept = "application/vnd.github+json",
                maxBytes = MAX_JSON_BYTES,
            )
            val info = parseLatestReleaseJson(String(jsonBytes, Charsets.UTF_8))
                ?: run {
                    _state.value = _state.value.copy(
                        status = UpdateStatus.UP_TO_DATE,
                        currentBuildNumber = installed,
                        lastCheckedMs = nowMs,
                        statusMessage = "Build #$installed is up to date (no newer GitHub release found).",
                    )
                    return null
                }

            if (!AppUpdateRules.isUpdateAvailable(installed, info.buildNumber)) {
                _state.value = _state.value.copy(
                    status = UpdateStatus.UP_TO_DATE,
                    currentBuildNumber = installed,
                    availableUpdate = null,
                    readyApkPath = null,
                    lastCheckedMs = nowMs,
                    statusMessage = "Up to date (Build #$installed).",
                )
                return null
            }

            foundUpdate = info
            val existingReady = File(updatesDir(appCtx), READY_APK_FILENAME)
            val alreadyDownloaded = existingReady.exists() && isValidNewerApk(appCtx, existingReady, installed) &&
                readArchiveBuildNumber(appCtx, existingReady) == info.buildNumber

            if (alreadyDownloaded) {
                _state.value = _state.value.copy(
                    status = UpdateStatus.READY_TO_INSTALL,
                    currentBuildNumber = installed,
                    availableUpdate = info,
                    readyApkPath = existingReady.absolutePath,
                    downloadProgressPct = 100,
                    lastCheckedMs = nowMs,
                    statusMessage = "Build #${info.buildNumber} is downloaded and ready to install.",
                )
            } else {
                _state.value = _state.value.copy(
                    status = UpdateStatus.AVAILABLE,
                    currentBuildNumber = installed,
                    availableUpdate = info,
                    readyApkPath = null,
                    downloadProgressPct = 0,
                    lastCheckedMs = nowMs,
                    statusMessage = "New Build #${info.buildNumber} available on GitHub.",
                )
                if (autoDownloadOnWifi && isOnUnmeteredWifi(appCtx)) {
                    downloadUpdateInternal(appCtx, info, installed)
                }
            }
        } catch (e: Throwable) {
            _state.value = _state.value.copy(
                status = UpdateStatus.FAILED,
                currentBuildNumber = installed,
                lastCheckedMs = nowMs,
                statusMessage = "Update check failed: ${e.message ?: "network error"}",
            )
        } finally {
            busy.set(false)
        }
        return foundUpdate
    }

    fun downloadUpdateAsync(context: Context, info: AppUpdateInfo) {
        val appCtx = context.applicationContext
        Thread {
            if (!busy.compareAndSet(false, true)) return@Thread
            try {
                downloadUpdateInternal(appCtx, info, currentBuildNumber(appCtx))
            } finally {
                busy.set(false)
            }
        }.apply {
            isDaemon = true
            name = "mnemora-update-download"
        }.start()
    }

    private fun downloadUpdateInternal(
        context: Context,
        info: AppUpdateInfo,
        installedBuild: Int,
    ) {
        if (!AppUpdateRules.isAllowedUpdateUrl(info.apkUrl)) {
            _state.value = _state.value.copy(
                status = UpdateStatus.FAILED,
                statusMessage = "Blocked untrusted update URL.",
            )
            return
        }

        _state.value = _state.value.copy(
            status = UpdateStatus.DOWNLOADING,
            availableUpdate = info,
            downloadProgressPct = 0,
            verifiedSha256 = false,
            statusMessage = "Downloading Build #${info.buildNumber}…",
        )

        val dir = updatesDir(context)
        val canonicalDirPrefix = dir.canonicalPath + File.separator
        val partFile = File(dir, "$READY_APK_FILENAME.part")
        val finalFile = File(dir, READY_APK_FILENAME)
        if (!partFile.canonicalPath.startsWith(canonicalDirPrefix) || !finalFile.canonicalPath.startsWith(canonicalDirPrefix)) {
            _state.value = _state.value.copy(
                status = UpdateStatus.FAILED,
                statusMessage = "Invalid update cache path.",
            )
            return
        }

        try {
            // Fetch published SHA-256 sidecar first when available.
            val expectedSha = info.sha256Url?.takeIf { AppUpdateRules.isAllowedUpdateUrl(it) }?.let { shaUrl ->
                runCatching {
                    val rawSha = fetchAllowedBytes(shaUrl, "text/plain", MAX_SHA_BYTES)
                    AppUpdateRules.parseSha256FromAsset(String(rawSha, Charsets.UTF_8))
                }.getOrNull()
            }

            if (partFile.exists()) partFile.delete()
            val conn = openAllowedConnection(info.apkUrl, "application/octet-stream")
            try {
                val contentLen = conn.contentLengthLong.takeIf { it > 0L } ?: info.apkSizeBytes.takeIf { it > 0L } ?: -1L
                val digest = MessageDigest.getInstance("SHA-256")
                var totalRead = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read < 0) break
                            totalRead += read
                            if (totalRead > MAX_APK_BYTES) {
                                error("Downloaded APK exceeded safety size limit.")
                            }
                            digest.update(buf, 0, read)
                            output.write(buf, 0, read)
                            if (contentLen > 0L) {
                                val pct = ((totalRead * 100L) / contentLen).toInt().coerceIn(0, 99)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    _state.value = _state.value.copy(downloadProgressPct = pct)
                                }
                            }
                        }
                    }
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (expectedSha != null && !AppUpdateRules.verifySha256Hex(actualSha, expectedSha)) {
                    partFile.delete()
                    _state.value = _state.value.copy(
                        status = UpdateStatus.FAILED,
                        downloadProgressPct = 0,
                        statusMessage = "Checksum mismatch — downloaded APK was discarded for safety.",
                    )
                    return
                }

                // Verify APK integrity, exact package name (app.mnemora), and strictly newer versionCode.
                if (!isValidNewerApk(context, partFile, installedBuild)) {
                    partFile.delete()
                    _state.value = _state.value.copy(
                        status = UpdateStatus.FAILED,
                        downloadProgressPct = 0,
                        statusMessage = "Downloaded package did not match app.mnemora or is not newer than Build #$installedBuild.",
                    )
                    return
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                val verified = expectedSha != null
                _state.value = _state.value.copy(
                    status = UpdateStatus.READY_TO_INSTALL,
                    availableUpdate = info,
                    readyApkPath = finalFile.absolutePath,
                    downloadProgressPct = 100,
                    verifiedSha256 = verified,
                    statusMessage = if (verified) {
                        "Build #${info.buildNumber} verified (SHA-256) and ready to install."
                    } else {
                        "Build #${info.buildNumber} downloaded and ready to install."
                    },
                )
            } finally {
                conn.disconnect()
            }
        } catch (e: Throwable) {
            partFile.delete()
            _state.value = _state.value.copy(
                status = UpdateStatus.FAILED,
                downloadProgressPct = 0,
                statusMessage = "Download failed: ${e.message ?: "network error"}",
            )
        }
    }

    fun installReadyApk(context: Context): InstallLaunchResult {
        val path = _state.value.readyApkPath ?: File(updatesDir(context), READY_APK_FILENAME).absolutePath
        val apkFile = File(path)
        val dir = updatesDir(context)
        if (!apkFile.exists() || !apkFile.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            return InstallLaunchResult.MISSING_FILE
        }

        if (!context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(permIntent) }
            return InstallLaunchResult.NEEDS_PERMISSION
        }

        return try {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            InstallLaunchResult.LAUNCHED
        } catch (_: Throwable) {
            InstallLaunchResult.FAILED
        }
    }

    private fun isValidNewerApk(context: Context, apkFile: File, currentBuild: Int): Boolean {
        val archive = runCatching {
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }.getOrNull() ?: return false
        return archive.packageName == context.packageName && archive.longVersionCode > currentBuild
    }

    private fun readArchiveBuildNumber(context: Context, apkFile: File): Int? = runCatching {
        context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)?.longVersionCode?.toInt()
    }.getOrNull()

    private fun isOnUnmeteredWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun fetchAllowedBytes(startUrl: String, accept: String, maxBytes: Int): ByteArray {
        val conn = openAllowedConnection(startUrl, accept)
        try {
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) error("Update response exceeded allowed size.")
                    out.write(buf, 0, read)
                }
            }
            return out.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    private fun openAllowedConnection(startUrl: String, accept: String): HttpURLConnection {
        var currentUrl = startUrl
        repeat(MAX_REDIRECTS + 1) {
            if (!AppUpdateRules.isAllowedUpdateUrl(currentUrl)) {
                error("Redirected to a non-GitHub or insecure URL.")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "Mnemora-Android-Updater")
            }
            val code = conn.responseCode
            if (code in 301..303 || code == 307 || code == 308) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) error("Empty redirect target.")
                currentUrl = URI(currentUrl).resolve(location).toString()
                return@repeat
            }
            if (code !in 200..299) {
                conn.disconnect()
                error("GitHub returned HTTP $code.")
            }
            return conn
        }
        error("Too many redirects while checking for updates.")
    }

    private fun parseLatestReleaseJson(rawJson: String): AppUpdateInfo? {
        val obj = JSONObject(rawJson)
        if (obj.optBoolean("draft", false)) return null
        val tagName = obj.optString("tag_name").trim()
        val buildNum = AppUpdateRules.parseBuildNumberFromTag(tagName) ?: return null
        val assetsArr = obj.optJSONArray("assets") ?: return null
        val assets = buildList {
            for (i in 0 until assetsArr.length()) {
                val a = assetsArr.optJSONObject(i) ?: continue
                add(
                    GitHubReleaseAsset(
                        name = a.optString("name"),
                        downloadUrl = a.optString("browser_download_url"),
                        sizeBytes = a.optLong("size", 0L),
                    )
                )
            }
        }
        val apkAsset = AppUpdateRules.selectApkAsset(assets) ?: return null
        val shaAsset = AppUpdateRules.selectSha256Asset(assets, apkAsset.name)
        val htmlUrl = obj.optString("html_url").takeIf { AppUpdateRules.isAllowedUpdateUrl(it) }
            ?: "https://github.com/${AppUpdateRules.GITHUB_OWNER}/${AppUpdateRules.GITHUB_REPO}/releases"
        return AppUpdateInfo(
            buildNumber = buildNum,
            tagName = tagName,
            title = obj.optString("name").ifBlank { "Build $buildNum" },
            releaseNotes = obj.optString("body").trim().take(600),
            releasePageUrl = htmlUrl,
            apkUrl = apkAsset.downloadUrl,
            apkSizeBytes = apkAsset.sizeBytes,
            sha256Url = shaAsset?.downloadUrl,
            publishedAtIso = obj.optString("published_at").takeIf { it.isNotBlank() },
        )
    }
}

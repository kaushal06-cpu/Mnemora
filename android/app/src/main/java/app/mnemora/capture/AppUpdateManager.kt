package app.mnemora.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import app.mnemora.MainActivity
import app.mnemora.R
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppUpdateInfo
import app.mnemora.domain.AppUpdateRules
import app.mnemora.domain.GitHubReleaseAsset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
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
    INSTALLING,
    FAILED,
}

enum class InstallLaunchResult {
    INSTALLING,
    LAUNCHED,
    NEEDS_PERMISSION,
    SIGNATURE_MISMATCH,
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
    val isSelfUpdateOwner: Boolean = false,
)

/**
 * Checks GitHub Releases (kaushal06-cpu/Mnemora) for newer builds, downloads the APK over HTTPS
 * only from allowlisted GitHub hosts into cacheDir/updates/, verifies the SHA-256 digest,
 * package identity, versionCode, and signing certificate, and installs via Android's
 * PackageInstaller API (with silent self-update on Android 12+ once Mnemora is its own
 * installer of record) with legacy FileProvider fallback.
 */
object AppUpdateManager {
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000
    private const val MAX_JSON_BYTES = 512 * 1024
    private const val MAX_SHA_BYTES = 4 * 1024
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L
    private const val AUTO_CHECK_THROTTLE_MS = 5 * 60_000L
    private const val READY_APK_FILENAME = "mnemora-update.apk"
    const val UPDATE_CHANNEL_ID = "mnemora_app_updates"
    const val UPDATE_NOTIFICATION_ID = 1003

    @Volatile
    var isAppInForeground: Boolean = false

    private val busy = AtomicBoolean(false)
    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    fun currentBuildNumber(context: Context): Int = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
    }.getOrDefault(1)

    /**
     * True once Mnemora has installed at least one update to itself via PackageInstaller,
     * allowing Android 12+ to honour USER_ACTION_NOT_REQUIRED on subsequent verified updates.
     */
    fun isSelfUpdateOwner(context: Context): Boolean = runCatching {
        context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName == context.packageName
    }.getOrDefault(false)

    fun canSilentSelfUpdate(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            isSelfUpdateOwner(context) &&
            context.packageManager.canRequestPackageInstalls()

    fun updatesDir(context: Context): File = File(context.cacheDir, "updates").apply { mkdirs() }

    /**
     * Deletes any cached update APK whose version is already installed or older.
     */
    fun cleanupOldUpdates(context: Context) {
        val currentBuild = currentBuildNumber(context)
        val selfOwner = isSelfUpdateOwner(context)
        val dir = File(context.cacheDir, "updates")
        if (dir.exists()) {
            val files = dir.listFiles().orEmpty()
            for (file in files) {
                if (file.name.endsWith(".part")) {
                    file.delete()
                    continue
                }
                if (file.name == READY_APK_FILENAME) {
                    val archive = readArchiveInfo(context, file, includeSignatures = false)
                    if (archive == null || archive.packageName != context.packageName || archive.longVersionCode <= currentBuild) {
                        file.delete()
                    }
                }
            }
        }
        val curr = _state.value
        if (curr.currentBuildNumber != currentBuild || curr.isSelfUpdateOwner != selfOwner) {
            _state.value = curr.copy(
                currentBuildNumber = currentBuild,
                isSelfUpdateOwner = selfOwner,
            )
        }
    }

    fun checkForUpdateAsync(
        context: Context,
        force: Boolean = false,
        autoDownloadOnWifi: Boolean = false,
        autoDownloadOnAnyNetwork: Boolean = false,
        autoInstallWhenReady: Boolean = false,
    ) {
        val appCtx = context.applicationContext
        Thread {
            checkForUpdateSync(
                context = appCtx,
                force = force,
                autoDownloadOnWifi = autoDownloadOnWifi,
                autoDownloadOnAnyNetwork = autoDownloadOnAnyNetwork,
                autoInstallWhenReady = autoInstallWhenReady,
            )
        }.apply {
            isDaemon = true
            name = "mnemora-update-check"
        }.start()
    }

    fun clearUpdateCacheAndCheckAsync(context: Context) {
        val appCtx = context.applicationContext
        Thread {
            runCatching {
                val dir = File(appCtx.cacheDir, "updates")
                dir.listFiles().orEmpty().forEach { it.delete() }
            }
            _state.value = _state.value.copy(
                readyApkPath = null,
                verifiedSha256 = false,
                downloadProgressPct = 0,
                statusMessage = "Cleared cached update — checking GitHub again…",
            )
            checkForUpdateSync(
                context = appCtx,
                force = true,
                autoDownloadOnWifi = true,
                autoDownloadOnAnyNetwork = true,
                autoInstallWhenReady = true,
            )
        }.apply {
            isDaemon = true
            name = "mnemora-update-retry"
        }.start()
    }

    fun checkForUpdateSync(
        context: Context,
        force: Boolean = false,
        autoDownloadOnWifi: Boolean = false,
        autoDownloadOnAnyNetwork: Boolean = false,
        autoInstallWhenReady: Boolean = false,
    ): AppUpdateInfo? {
        val appCtx = context.applicationContext
        val installed = currentBuildNumber(appCtx)
        val selfOwner = isSelfUpdateOwner(appCtx)
        val store = AppSwitchStore.get(appCtx)
        val nowMs = System.currentTimeMillis()
        val prev = _state.value

        if (!force && prev.lastCheckedMs != null && (nowMs - prev.lastCheckedMs) < AUTO_CHECK_THROTTLE_MS) {
            if (autoInstallWhenReady && prev.status == UpdateStatus.READY_TO_INSTALL && isAppInForeground &&
                appCtx.packageManager.canRequestPackageInstalls()
            ) {
                if (canSilentSelfUpdate(appCtx)) {
                    installReadyApk(appCtx, silentAttempt = true)
                } else {
                    installReadyApk(appCtx, silentAttempt = false)
                }
            } else if (prev.status == UpdateStatus.AVAILABLE && prev.availableUpdate != null &&
                (autoDownloadOnAnyNetwork || (autoDownloadOnWifi && isOnUnmeteredWifi(appCtx)))
            ) {
                downloadUpdateAsync(appCtx, prev.availableUpdate, autoInstallAfterDownload = autoInstallWhenReady)
            }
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
            isSelfUpdateOwner = selfOwner,
            readyApkPath = if (force && prev.status == UpdateStatus.FAILED) null else prev.readyApkPath,
            statusMessage = "Checking GitHub for new builds…",
        )

        var foundUpdate: AppUpdateInfo? = null
        try {
            val info = fetchLatestReleaseWithFallback()
                ?: run {
                    _state.value = _state.value.copy(
                        status = UpdateStatus.UP_TO_DATE,
                        currentBuildNumber = installed,
                        isSelfUpdateOwner = selfOwner,
                        lastCheckedMs = nowMs,
                        statusMessage = "Build #$installed is up to date (no newer GitHub release found).",
                    )
                    return null
                }

            if (!AppUpdateRules.isUpdateAvailable(installed, info.buildNumber)) {
                _state.value = _state.value.copy(
                    status = UpdateStatus.UP_TO_DATE,
                    currentBuildNumber = installed,
                    isSelfUpdateOwner = selfOwner,
                    availableUpdate = null,
                    readyApkPath = null,
                    lastCheckedMs = nowMs,
                    statusMessage = "Up to date (Build #$installed).",
                )
                return null
            }

            foundUpdate = info
            val existingReady = File(updatesDir(appCtx), READY_APK_FILENAME)
            val alreadyDownloaded = existingReady.exists() &&
                isValidNewerApk(appCtx, existingReady, installed) &&
                readArchiveBuildNumber(appCtx, existingReady) == info.buildNumber

            if (alreadyDownloaded) {
                val signatureOk = isApkSignatureCompatible(appCtx, existingReady)
                _state.value = _state.value.copy(
                    status = if (signatureOk) UpdateStatus.READY_TO_INSTALL else UpdateStatus.FAILED,
                    currentBuildNumber = installed,
                    isSelfUpdateOwner = selfOwner,
                    availableUpdate = info,
                    readyApkPath = if (signatureOk) existingReady.absolutePath else null,
                    downloadProgressPct = 100,
                    lastCheckedMs = nowMs,
                    statusMessage = if (signatureOk) {
                        "Build #${info.buildNumber} is downloaded and ready to install."
                    } else {
                        signatureMismatchMessage(appCtx, info.buildNumber, existingReady)
                    },
                )
                if (signatureOk && autoInstallWhenReady) {
                    if (canSilentSelfUpdate(appCtx)) {
                        installReadyApk(appCtx, silentAttempt = true)
                    } else if (isAppInForeground) {
                        installReadyApk(appCtx, silentAttempt = false)
                    }
                }
            } else {
                _state.value = _state.value.copy(
                    status = UpdateStatus.AVAILABLE,
                    currentBuildNumber = installed,
                    isSelfUpdateOwner = selfOwner,
                    availableUpdate = info,
                    readyApkPath = null,
                    downloadProgressPct = 0,
                    lastCheckedMs = nowMs,
                    statusMessage = "New Build #${info.buildNumber} available on GitHub.",
                )
                val shouldDownloadNow = autoDownloadOnAnyNetwork || (autoDownloadOnWifi && isOnUnmeteredWifi(appCtx))
                if (shouldDownloadNow) {
                    downloadUpdateInternal(
                        context = appCtx,
                        info = info,
                        installedBuild = installed,
                        autoInstallAfterDownload = autoInstallWhenReady,
                    )
                }
            }
        } catch (e: Throwable) {
            _state.value = _state.value.copy(
                status = UpdateStatus.FAILED,
                currentBuildNumber = installed,
                isSelfUpdateOwner = selfOwner,
                lastCheckedMs = nowMs,
                statusMessage = "Update check failed: ${e.message ?: "network error"}",
            )
        } finally {
            busy.set(false)
        }
        return foundUpdate
    }

    fun downloadUpdateAsync(
        context: Context,
        info: AppUpdateInfo,
        autoInstallAfterDownload: Boolean = true,
    ) {
        val appCtx = context.applicationContext
        Thread {
            if (!busy.compareAndSet(false, true)) return@Thread
            try {
                downloadUpdateInternal(
                    context = appCtx,
                    info = info,
                    installedBuild = currentBuildNumber(appCtx),
                    autoInstallAfterDownload = autoInstallAfterDownload,
                )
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
        autoInstallAfterDownload: Boolean,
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

                if (!isValidNewerApk(context, partFile, installedBuild)) {
                    partFile.delete()
                    _state.value = _state.value.copy(
                        status = UpdateStatus.FAILED,
                        downloadProgressPct = 0,
                        statusMessage = "Downloaded package did not match app.mnemora or is not newer than Build #$installedBuild.",
                    )
                    return
                }

                if (!isApkSignatureCompatible(context, partFile)) {
                    val mismatchMsg = signatureMismatchMessage(context, info.buildNumber, partFile)
                    partFile.delete()
                    _state.value = _state.value.copy(
                        status = UpdateStatus.FAILED,
                        downloadProgressPct = 0,
                        statusMessage = mismatchMsg,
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

                if (autoInstallAfterDownload) {
                    if (context.packageManager.canRequestPackageInstalls()) {
                        if (canSilentSelfUpdate(context)) {
                            installReadyApk(context, silentAttempt = true)
                        } else if (isAppInForeground) {
                            installReadyApk(context, silentAttempt = false)
                        }
                    } else {
                        _state.value = _state.value.copy(
                            statusMessage = "Build #${info.buildNumber} ready — allow 'Install unknown apps' to finish updating automatically.",
                        )
                        postInstallActionNotification(
                            context,
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${context.packageName}"),
                            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
                        )
                    }
                }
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

    /**
     * Commits the verified APK through Android's PackageInstaller API so Mnemora can become its
     * own installer of record on Android 12+ and self-update cleanly on future GitHub releases.
     */
    fun installReadyApk(context: Context, silentAttempt: Boolean = false): InstallLaunchResult {
        val path = _state.value.readyApkPath ?: File(updatesDir(context), READY_APK_FILENAME).absolutePath
        val apkFile = File(path)
        val dir = updatesDir(context)
        if (!apkFile.exists() || !apkFile.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            return InstallLaunchResult.MISSING_FILE
        }

        if (!isApkSignatureCompatible(context, apkFile)) {
            val buildNum = readArchiveBuildNumber(context, apkFile) ?: _state.value.availableUpdate?.buildNumber ?: 0
            _state.value = _state.value.copy(
                status = UpdateStatus.FAILED,
                statusMessage = signatureMismatchMessage(context, buildNum, apkFile),
            )
            return InstallLaunchResult.SIGNATURE_MISMATCH
        }

        if (!context.packageManager.canRequestPackageInstalls()) {
            if (!silentAttempt) {
                openUnknownSourcesSettings(context)
            }
            return InstallLaunchResult.NEEDS_PERMISSION
        }

        val sessionResult = commitPackageInstallerSession(context, apkFile)
        if (sessionResult) {
            _state.value = _state.value.copy(
                status = UpdateStatus.INSTALLING,
                statusMessage = if (canSilentSelfUpdate(context)) {
                    "Installing update automatically…"
                } else {
                    "Opening Android installer (one-time approval enables automatic future updates)…"
                },
            )
            return InstallLaunchResult.INSTALLING
        }

        if (silentAttempt) return InstallLaunchResult.FAILED

        // Fallback to standard FileProvider ACTION_VIEW if PackageInstaller threw on an OEM ROM.
        return launchLegacyInstaller(context, apkFile)
    }

    private fun commitPackageInstallerSession(context: Context, apkFile: File): Boolean {
        val packageInstaller = context.packageManager.packageInstaller
        var sessionId = -1
        return try {
            val params = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL,
            ).apply {
                setAppPackageName(context.packageName)
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
                }
            }

            sessionId = packageInstaller.createSession(params)
            val session = packageInstaller.openSession(sessionId)
            session.use { s ->
                s.openWrite("mnemora_update.apk", 0, apkFile.length()).use { out ->
                    FileInputStream(apkFile).use { input ->
                        input.copyTo(out, bufferSize = 32 * 1024)
                    }
                    s.fsync(out)
                }

                val callbackIntent = Intent(context, UpdateInstallReceiver::class.java).apply {
                    action = UpdateInstallReceiver.ACTION_INSTALL_RESULT
                    setPackage(context.packageName)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    flags,
                )
                s.commit(pendingIntent.intentSender)
            }
            true
        } catch (_: Throwable) {
            if (sessionId != -1) {
                runCatching { packageInstaller.abandonSession(sessionId) }
            }
            false
        }
    }

    private fun launchLegacyInstaller(context: Context, apkFile: File): InstallLaunchResult {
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

    fun onPackageInstallerResult(
        context: Context,
        status: Int,
        rawMessage: String?,
        confirmIntent: Intent?,
    ) {
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val launched = if (isAppInForeground) {
                        runCatching { context.startActivity(confirmIntent) }.isSuccess
                    } else {
                        false
                    }
                    if (!launched) {
                        postInstallActionNotification(context, confirmIntent)
                    }
                }
                _state.value = _state.value.copy(
                    status = UpdateStatus.READY_TO_INSTALL,
                    statusMessage = "Tap Install to approve the update (future updates can then apply automatically).",
                )
            }
            PackageInstaller.STATUS_SUCCESS -> {
                cleanupOldUpdates(context)
                _state.value = _state.value.copy(
                    status = UpdateStatus.UP_TO_DATE,
                    availableUpdate = null,
                    readyApkPath = null,
                    downloadProgressPct = 100,
                    isSelfUpdateOwner = isSelfUpdateOwner(context),
                    statusMessage = "Update installed successfully.",
                )
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                _state.value = _state.value.copy(
                    status = UpdateStatus.READY_TO_INSTALL,
                    statusMessage = "Update cancelled — tap Install update whenever you're ready.",
                )
            }
            PackageInstaller.STATUS_FAILURE_CONFLICT -> {
                _state.value = _state.value.copy(
                    status = UpdateStatus.FAILED,
                    statusMessage = "Signing key conflict: add a persistent signing keystore secret in GitHub Actions so future updates install automatically over this app.",
                )
            }
            PackageInstaller.STATUS_FAILURE_STORAGE -> {
                _state.value = _state.value.copy(
                    status = UpdateStatus.FAILED,
                    statusMessage = "Not enough storage space to install the update.",
                )
            }
            else -> {
                val detail = rawMessage?.takeIf { it.isNotBlank() } ?: "status $status"
                _state.value = _state.value.copy(
                    status = UpdateStatus.FAILED,
                    statusMessage = "Auto-install failed ($detail). Tap Install update to retry.",
                )
            }
        }
    }

    private fun postInstallActionNotification(context: Context, confirmIntent: Intent) {
        if (!PermissionHelpers.areNotificationsGranted(context)) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            UPDATE_CHANNEL_ID,
            "App updates",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Notifies when a newer Mnemora build is downloaded and ready to install."
        }
        nm.createNotificationChannel(channel)

        val pending = PendingIntent.getActivity(
            context,
            4,
            confirmIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val buildNum = _state.value.availableUpdate?.buildNumber
        val body = if (buildNum != null) {
            "Build #$buildNum is verified and ready. Tap to finish installing."
        } else {
            "A verified Mnemora update is ready. Tap to finish installing."
        }
        val notification = Notification.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_remembrance_string_mono)
            .setContentTitle("Mnemora update ready")
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        nm.notify(UPDATE_NOTIFICATION_ID, notification)
    }

    private fun isValidNewerApk(context: Context, apkFile: File, currentBuild: Int): Boolean {
        val archive = readArchiveInfo(context, apkFile, includeSignatures = false) ?: return false
        return archive.packageName == context.packageName && archive.longVersionCode > currentBuild
    }

    private fun readArchiveBuildNumber(context: Context, apkFile: File): Int? =
        readArchiveInfo(context, apkFile, includeSignatures = false)?.longVersionCode?.toInt()

    private fun readArchiveInfo(
        context: Context,
        apkFile: File,
        includeSignatures: Boolean,
    ) = runCatching {
        val flags = if (includeSignatures) PackageManager.GET_SIGNING_CERTIFICATES else 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(flags.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
        }
    }.getOrNull()

    private fun readInstalledSignerDigests(context: Context): Set<String> = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        }
        extractSignerDigests(info.signingInfo)
    }.getOrDefault(emptySet())

    private fun isApkSignatureCompatible(context: Context, apkFile: File): Boolean {
        val installedDigests = readInstalledSignerDigests(context)
        val archiveDigests = extractSignerDigests(readArchiveInfo(context, apkFile, includeSignatures = true)?.signingInfo)

        // Only reject when both signer sets are readable and genuinely disjoint.
        if (installedDigests.isEmpty() || archiveDigests.isEmpty()) return true
        return installedDigests.intersect(archiveDigests).isNotEmpty()
    }

    private fun signatureMismatchMessage(context: Context, buildNumber: Int, apkFile: File): String {
        val installedKey = readInstalledSignerDigests(context).firstOrNull()?.take(12)?.uppercase() ?: "unknown"
        val incomingKey = extractSignerDigests(
            readArchiveInfo(context, apkFile, includeSignatures = true)?.signingInfo,
        ).firstOrNull()?.take(12)?.uppercase() ?: "unknown"
        val targetLabel = if (buildNumber > 0) "Build #$buildNumber" else "This update"
        return "$targetLabel uses a different signing key ($incomingKey vs installed $installedKey). " +
            "To switch onto the fixed key without losing history: save an Encrypted backup in Settings, uninstall once, install the signed $targetLabel build, then restore your backup. " +
            "For permanent automatic updates, keep the 4 ANDROID_KEYSTORE_* secrets configured in CI."
    }

    private fun extractSignerDigests(signingInfo: android.content.pm.SigningInfo?): Set<String> {
        if (signingInfo == null) return emptySet()
        val sigs = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return sigs.map { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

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

    fun openUnknownSourcesSettings(context: Context) {
        val permIntent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(permIntent) }
    }

    private fun fetchLatestReleaseWithFallback(): AppUpdateInfo? {
        val latest = runCatching {
            val jsonBytes = fetchAllowedBytes(
                startUrl = AppUpdateRules.LATEST_RELEASE_API_URL,
                accept = "application/vnd.github+json",
                maxBytes = MAX_JSON_BYTES,
            )
            parseLatestReleaseJson(String(jsonBytes, Charsets.UTF_8))
        }.getOrNull()
        if (latest != null) return latest

        // Fallback to /releases list when /releases/latest returns 404 or lacks a usable APK asset.
        val listBytes = fetchAllowedBytes(
            startUrl = AppUpdateRules.RELEASES_LIST_API_URL,
            accept = "application/vnd.github+json",
            maxBytes = MAX_JSON_BYTES,
        )
        return parseReleasesListJson(String(listBytes, Charsets.UTF_8))
    }

    private fun parseLatestReleaseJson(rawJson: String): AppUpdateInfo? =
        parseReleaseObject(JSONObject(rawJson))

    private fun parseReleasesListJson(rawJson: String): AppUpdateInfo? {
        val arr = JSONArray(rawJson)
        var best: AppUpdateInfo? = null
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val candidate = parseReleaseObject(obj) ?: continue
            if (best == null || candidate.buildNumber > best.buildNumber) {
                best = candidate
            }
        }
        return best
    }

    private fun parseReleaseObject(obj: JSONObject): AppUpdateInfo? {
        if (obj.optBoolean("draft", false)) return null
        val tagName = obj.optString("tag_name").trim()
        val title = obj.optString("name").trim()
        val buildNum = AppUpdateRules.parseBuildNumberFromTag(tagName)
            ?: AppUpdateRules.parseBuildNumberFromTitle(title)
            ?: return null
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
            ?: AppUpdateRules.RELEASES_PAGE_URL
        return AppUpdateInfo(
            buildNumber = buildNum,
            tagName = tagName,
            title = title.ifBlank { "Build $buildNum" },
            releaseNotes = obj.optString("body").trim().take(600),
            releasePageUrl = htmlUrl,
            apkUrl = apkAsset.downloadUrl,
            apkSizeBytes = apkAsset.sizeBytes,
            sha256Url = shaAsset?.downloadUrl,
            publishedAtIso = obj.optString("published_at").takeIf { it.isNotBlank() },
        )
    }
}

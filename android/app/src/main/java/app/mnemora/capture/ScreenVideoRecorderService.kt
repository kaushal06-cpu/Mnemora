package app.mnemora.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import app.mnemora.MainActivity
import app.mnemora.R
import app.mnemora.data.ScreenRecordingStore
import app.mnemora.domain.RecordingQuality
import app.mnemora.domain.RecordingRuntimeState
import app.mnemora.domain.RecordingStatus
import app.mnemora.domain.ScreenRecordingRules
import java.io.File
import java.util.UUID

/**
 * Mnemora Protected foreground MediaProjection screen video recorder.
 *
 * - Uses official Android MediaProjection APIs and preserves all OS privacy indicators and
 *   system stop controls.
 * - Prevents duplicate sessions, registers MediaProjection.Callback before createVirtualDisplay
 *   (required on Android 14+), handles rotation via VirtualDisplay.resize(), monitors available
 *   storage live, adapts FPS/bitrate with safe encoder fallback, and never silently restarts a
 *   terminated projection session.
 */
class ScreenVideoRecorderService : Service() {

    private lateinit var store: ScreenRecordingStore
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null

    private var activeFile: File? = null
    private var activeClipId: String = ""
    private var activeStartMs: Long = 0L
    private var segmentIndex: Int = 0
    private var videoW: Int = 720
    private var videoH: Int = 1280
    private var videoDpi: Int = 320
    private var activeQuality: RecordingQuality = RecordingQuality.BALANCED_720P
    private var activeFps: Int = 30
    private var activeBitrateBps: Int = 3_500_000
    private var isPaused: Boolean = false
    private var pausedAtMs: Long = 0L
    private var totalPausedMs: Long = 0L
    private var sessionStartedMs: Long = 0L
    private var isStopping: Boolean = false
    private var lastOrientation: Int = Configuration.ORIENTATION_UNDEFINED

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopAndRelease("Recording stopped by Android.")
        }
    }

    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (isStopping || mediaProjection == null) return
            val now = System.currentTimeMillis()
            val availBytes = store.availableStorageBytes()
            if (!ScreenRecordingRules.hasEnoughStorage(availBytes)) {
                stopAndRelease("Low storage — stopped and saved current clip.")
                return
            }
            val pausedAccum = if (isPaused && pausedAtMs > 0L) now - pausedAtMs else 0L
            val elapsed = (now - sessionStartedMs - totalPausedMs - pausedAccum).coerceAtLeast(0L)
            val activeSize = activeFile?.takeIf { it.exists() }?.length() ?: 0L
            store.updateRuntimeState {
                it.copy(
                    isRecording = true,
                    isPaused = isPaused,
                    status = if (isPaused) RecordingStatus.PAUSED else RecordingStatus.RECORDING,
                    elapsedMs = elapsed,
                    segmentIndex = segmentIndex,
                    resolutionLabel = activeQuality.id,
                    fps = activeFps,
                    storageUsedBytes = store.totalStorageBytes() + activeSize,
                    availableStorageBytes = availBytes,
                    activeClipPath = activeFile?.absolutePath,
                )
            }
            updateNotification(elapsed)

            // Auto-split long sessions into safe MP4 segments.
            val segLimitMs = store.segmentMinutes.value.toLong() * 60L * 1000L
            if (!isPaused && activeStartMs > 0L && (now - activeStartMs) >= segLimitMs) {
                rotateSegment()
            }
            mainHandler.postDelayed(this, TICK_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = ScreenRecordingStore.get(this)
        lastOrientation = resources.configuration.orientation
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                if (sessionActive && mediaProjection != null && !isStopping) {
                    updateNotification(store.runtimeState.value.elapsedMs)
                    return START_NOT_STICKY
                }
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_DATA_INTENT)
                }
                if (resultCode != Activity.RESULT_OK || dataIntent == null) {
                    store.updateRuntimeState {
                        RecordingRuntimeState(
                            status = RecordingStatus.ERROR,
                            lastError = "Screen recording permission was not granted.",
                            fileStatus = "Permission required",
                            availableStorageBytes = store.availableStorageBytes(),
                        )
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!ScreenRecordingRules.hasEnoughStorage(store.availableStorageBytes())) {
                    store.updateRuntimeState {
                        RecordingRuntimeState(
                            status = RecordingStatus.ERROR,
                            lastError = "Not enough free storage (need at least 80 MB free).",
                            fileStatus = "Low storage",
                            availableStorageBytes = store.availableStorageBytes(),
                        )
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (!startForegroundSafe(buildNotification(0L, paused = false, saving = false))) {
                    return START_NOT_STICKY
                }
                beginProjection(resultCode, dataIntent)
            }
            ACTION_PAUSE -> {
                if (mediaRecorder != null && !isPaused && !isStopping) {
                    runCatching {
                        mediaRecorder?.pause()
                        isPaused = true
                        pausedAtMs = System.currentTimeMillis()
                        store.updateRuntimeState {
                            it.copy(
                                isPaused = true,
                                status = RecordingStatus.PAUSED,
                                fileStatus = "Paused",
                            )
                        }
                        updateNotification(store.runtimeState.value.elapsedMs)
                    }.onFailure { err ->
                        store.updateRuntimeState { it.copy(lastError = "Could not pause: ${err.message}") }
                    }
                }
            }
            ACTION_RESUME -> {
                if (mediaRecorder != null && isPaused && !isStopping) {
                    runCatching {
                        mediaRecorder?.resume()
                        isPaused = false
                        if (pausedAtMs > 0L) {
                            totalPausedMs += (System.currentTimeMillis() - pausedAtMs).coerceAtLeast(0L)
                        }
                        pausedAtMs = 0L
                        store.updateRuntimeState {
                            it.copy(
                                isPaused = false,
                                status = RecordingStatus.RECORDING,
                                fileStatus = if (store.encryptionEnabled.value) "Recording (will encrypt on save)" else "Recording locally",
                            )
                        }
                        updateNotification(store.runtimeState.value.elapsedMs)
                    }.onFailure { err ->
                        store.updateRuntimeState { it.copy(lastError = "Could not resume: ${err.message}") }
                    }
                }
            }
            ACTION_STOP -> {
                stopAndRelease(null)
            }
            else -> {
                if (!sessionActive) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation != lastOrientation && virtualDisplay != null && mediaProjection != null && !isStopping) {
            lastOrientation = newConfig.orientation
            val (rawW, rawH, dpi) = readDisplayMetrics()
            videoDpi = dpi
            val (scaledW, scaledH) = ScreenRecordingRules.computeScaledSize(rawW, rawH, activeQuality)
            runCatching {
                virtualDisplay?.resize(scaledW, scaledH, dpi)
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(tickerRunnable)
        if (!isStopping && sessionActive) {
            stopAndRelease(null)
        }
        sessionActive = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafe(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Throwable) {
            sessionActive = false
            store.updateRuntimeState {
                RecordingRuntimeState(
                    status = RecordingStatus.ERROR,
                    lastError = "Could not start recording service: ${e.message}",
                    fileStatus = "Service blocked",
                    availableStorageBytes = store.availableStorageBytes(),
                )
            }
            stopSelf()
            false
        }
    }

    private fun readDisplayMetrics(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        @Suppress("DEPRECATION")
        wm?.defaultDisplay?.getRealMetrics(dm)
        val rawW = if (dm.widthPixels > 0) dm.widthPixels else resources.displayMetrics.widthPixels
        val rawH = if (dm.heightPixels > 0) dm.heightPixels else resources.displayMetrics.heightPixels
        val dpi = if (dm.densityDpi > 0) dm.densityDpi else resources.displayMetrics.densityDpi
        return Triple(rawW, rawH, dpi)
    }

    private fun beginProjection(resultCode: Int, dataIntent: Intent) {
        isStopping = false
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: run {
            stopWithError("MediaProjection unavailable on this phone.")
            return
        }
        val projection = runCatching { mgr.getMediaProjection(resultCode, dataIntent) }.getOrNull() ?: run {
            stopWithError("Android declined screen capture session.")
            return
        }
        // Mandatory on Android 14+: register callback BEFORE calling createVirtualDisplay.
        projection.registerCallback(projectionCallback, mainHandler)
        mediaProjection = projection
        sessionActive = true

        val (rawW, rawH, dpi) = readDisplayMetrics()
        videoDpi = dpi
        activeQuality = store.quality.value
        val maxFps = store.deviceMaxFps()
        activeFps = ScreenRecordingRules.resolveEffectiveFps(store.fpsOption.value.fps, maxFps)
        activeBitrateBps = ScreenRecordingRules.resolveAdaptiveBitrateBps(activeQuality, activeFps)
        val (scaledW, scaledH) = ScreenRecordingRules.computeScaledSize(rawW, rawH, activeQuality)
        videoW = scaledW
        videoH = scaledH

        sessionStartedMs = System.currentTimeMillis()
        totalPausedMs = 0L
        pausedAtMs = 0L
        isPaused = false
        segmentIndex = 0

        if (!startNewSegment()) {
            // Safe fallback: retry once with 30 FPS and conservative bitrate for older codecs.
            if (activeFps > 30 || activeQuality == RecordingQuality.SHARP_1080P) {
                activeQuality = RecordingQuality.BALANCED_720P
                activeFps = 30
                activeBitrateBps = ScreenRecordingRules.resolveAdaptiveBitrateBps(activeQuality, 30)
                val (fbW, fbH) = ScreenRecordingRules.computeScaledSize(rawW, rawH, activeQuality)
                videoW = fbW
                videoH = fbH
                if (!startNewSegment()) {
                    stopAndRelease("Could not initialize screen video encoder.")
                    return
                }
            } else {
                stopAndRelease("Could not initialize screen video encoder.")
                return
            }
        }
        mainHandler.removeCallbacks(tickerRunnable)
        mainHandler.postDelayed(tickerRunnable, TICK_INTERVAL_MS)
    }

    private fun stopWithError(message: String) {
        sessionActive = false
        store.updateRuntimeState {
            RecordingRuntimeState(
                status = RecordingStatus.ERROR,
                lastError = message,
                fileStatus = "Error",
                availableStorageBytes = store.availableStorageBytes(),
                isEncryptedMode = store.encryptionEnabled.value,
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startNewSegment(): Boolean {
        val projection = mediaProjection ?: return false
        segmentIndex++
        val now = System.currentTimeMillis()
        val clipId = "rec-${now}-${UUID.randomUUID().toString().take(6)}"
        val file = store.createNewClipFile(segmentIndex, now)
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        return runCatching {
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setOutputFile(file.absolutePath)
            recorder.setVideoSize(videoW, videoH)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            recorder.setVideoEncodingBitRate(activeBitrateBps)
            recorder.setVideoFrameRate(activeFps)
            recorder.prepare()

            val display = projection.createVirtualDisplay(
                "MnemoraProtectedCapture",
                videoW,
                videoH,
                videoDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface,
                null,
                null,
            )
            recorder.start()

            mediaRecorder = recorder
            virtualDisplay = display
            activeFile = file
            activeClipId = clipId
            activeStartMs = now
            store.markSessionStarted(now, segmentIndex, file.absolutePath, activeQuality.id, activeFps)
            true
        }.getOrElse { err ->
            runCatching { recorder.reset() }
            runCatching { recorder.release() }
            runCatching { file.delete() }
            store.updateRuntimeState { it.copy(lastError = "Encoder error: ${err.message}") }
            false
        }
    }

    private fun rotateSegment() {
        val oldFile = activeFile
        val oldId = activeClipId
        val oldStart = activeStartMs
        val oldIndex = segmentIndex
        val now = System.currentTimeMillis()

        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null

        if (oldFile != null && oldStart > 0L) {
            store.finalizeClip(
                id = oldId,
                file = oldFile,
                startTimeMs = oldStart,
                endTimeMs = now,
                width = videoW,
                height = videoH,
                fps = activeFps,
                qualityId = activeQuality.id,
                segmentIndex = oldIndex,
                finalStop = false,
            )
        }
        if (!startNewSegment()) {
            stopAndRelease("Stopped after finishing segment $oldIndex.")
        }
    }

    private fun stopAndRelease(errorMsg: String?) {
        if (isStopping) return
        isStopping = true
        sessionActive = false
        mainHandler.removeCallbacks(tickerRunnable)

        val finishedFile = activeFile
        val finishedId = activeClipId
        val finishedStart = activeStartMs
        val finishedIndex = segmentIndex
        val endMs = System.currentTimeMillis()

        updateNotification(store.runtimeState.value.elapsedMs, saving = true)

        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.reset() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null

        val proj = mediaProjection
        mediaProjection = null
        runCatching { proj?.unregisterCallback(projectionCallback) }
        runCatching { proj?.stop() }

        activeFile = null
        activeStartMs = 0L
        isPaused = false

        if (finishedFile != null && finishedStart > 0L) {
            store.finalizeClip(
                id = finishedId,
                file = finishedFile,
                startTimeMs = finishedStart,
                endTimeMs = endMs,
                width = videoW,
                height = videoH,
                fps = activeFps,
                qualityId = activeQuality.id,
                segmentIndex = finishedIndex,
                finalStop = true,
                errorOverride = errorMsg,
            )
        } else {
            store.updateRuntimeState {
                RecordingRuntimeState(
                    status = if (errorMsg != null) RecordingStatus.ERROR else RecordingStatus.STOPPED,
                    lastError = errorMsg,
                    fileStatus = if (errorMsg != null) "Error" else "Stopped",
                    resolutionLabel = store.quality.value.id,
                    fps = store.fpsOption.value.fps,
                    storageUsedBytes = store.totalStorageBytes(),
                    availableStorageBytes = store.availableStorageBytes(),
                    isEncryptedMode = store.encryptionEnabled.value,
                )
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.protected_recorder_channel_name),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = getString(R.string.protected_recorder_channel_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(channel)
    }

    private fun updateNotification(elapsedMs: Long, saving: Boolean = false) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(elapsedMs, isPaused, saving))
    }

    private fun buildNotification(elapsedMs: Long, paused: Boolean, saving: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            20,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pauseResumeIntent = PendingIntent.getService(
            this,
            21,
            Intent(this, ScreenVideoRecorderService::class.java).apply {
                action = if (paused) ACTION_RESUME else ACTION_PAUSE
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            22,
            Intent(this, ScreenVideoRecorderService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = when {
            saving -> "Mnemora Protected · Saving…"
            paused -> "Mnemora Protected · Paused"
            else -> "Mnemora Protected · ${ScreenRecordingRules.formatOffsetClock(elapsedMs)}"
        }
        val encTag = if (store.encryptionEnabled.value) "AES-256-GCM" else "Private"
        val body = when {
            saving -> "Finalizing & encrypting clip safely on-device…"
            else -> "${activeQuality.id} · ${activeFps}fps · Seg $segmentIndex · $encTag"
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mnemora_protected_mono)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColor(getColor(R.color.mnemora_protected_emerald))
            .setVisibility(Notification.VISIBILITY_PRIVATE)

        if (!saving) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(
                        this,
                        if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                    ),
                    if (paused) "Resume" else "Pause",
                    pauseResumeIntent,
                ).build(),
            )
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "Stop",
                    stopIntent,
                ).build(),
            )
        }
        return builder.build()
    }

    companion object {
        const val CHANNEL_ID = "mnemora_screen_video_min"
        const val NOTIFICATION_ID = 1042
        const val ACTION_START = "app.mnemora.action.START_SCREEN_VIDEO"
        const val ACTION_PAUSE = "app.mnemora.action.PAUSE_SCREEN_VIDEO"
        const val ACTION_RESUME = "app.mnemora.action.RESUME_SCREEN_VIDEO"
        const val ACTION_STOP = "app.mnemora.action.STOP_SCREEN_VIDEO"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA_INTENT = "data_intent"
        private const val TICK_INTERVAL_MS = 1_000L

        @Volatile
        var sessionActive: Boolean = false
            private set

        fun start(context: Context, resultCode: Int, dataIntent: Intent) {
            val intent = Intent(context, ScreenVideoRecorderService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA_INTENT, dataIntent)
            }
            context.startForegroundService(intent)
        }

        fun togglePause(context: Context, pause: Boolean) {
            val intent = Intent(context, ScreenVideoRecorderService::class.java).apply {
                action = if (pause) ACTION_PAUSE else ACTION_RESUME
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ScreenVideoRecorderService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}

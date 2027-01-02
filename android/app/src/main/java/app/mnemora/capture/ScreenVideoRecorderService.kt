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
import app.mnemora.domain.ScreenRecordingRules
import java.io.File
import java.util.UUID

/**
 * Foreground MediaProjection screen video recorder.
 *
 * Android OS requires explicit user consent via the system screen-capture dialog before any
 * non-root app can record the screen across other apps. Once granted, this service records
 * continuous MP4 segments with automatic rotation, Pause/Resume (API 24+), Stop notification
 * controls, and app-switch timeline markers stored strictly on-device.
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
    private var isPaused: Boolean = false
    private var pausedAtMs: Long = 0L
    private var totalPausedMs: Long = 0L
    private var sessionStartedMs: Long = 0L
    private var isStopping: Boolean = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopAndRelease("Screen recording stopped by Android.")
        }
    }

    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (isStopping || mediaProjection == null) return
            val now = System.currentTimeMillis()
            val pausedAccum = if (isPaused && pausedAtMs > 0L) now - pausedAtMs else 0L
            val elapsed = (now - sessionStartedMs - totalPausedMs - pausedAccum).coerceAtLeast(0L)
            store.updateRuntimeState {
                it.copy(
                    isRecording = true,
                    isPaused = isPaused,
                    elapsedMs = elapsed,
                    segmentIndex = segmentIndex,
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
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_DATA_INTENT)
                }
                if (resultCode != Activity.RESULT_OK || dataIntent == null) {
                    store.updateRuntimeState {
                        RecordingRuntimeState(lastError = "Screen recording permission was not granted.")
                    }
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundSafe(buildNotification(0L, paused = false))
                beginProjection(resultCode, dataIntent)
            }
            ACTION_PAUSE -> {
                if (mediaRecorder != null && !isPaused) {
                    runCatching {
                        mediaRecorder?.pause()
                        isPaused = true
                        pausedAtMs = System.currentTimeMillis()
                        store.updateRuntimeState { it.copy(isPaused = true) }
                        updateNotification(store.runtimeState.value.elapsedMs)
                    }
                }
            }
            ACTION_RESUME -> {
                if (mediaRecorder != null && isPaused) {
                    runCatching {
                        mediaRecorder?.resume()
                        isPaused = false
                        if (pausedAtMs > 0L) {
                            totalPausedMs += (System.currentTimeMillis() - pausedAtMs).coerceAtLeast(0L)
                        }
                        pausedAtMs = 0L
                        store.updateRuntimeState { it.copy(isPaused = false) }
                        updateNotification(store.runtimeState.value.elapsedMs)
                    }
                }
            }
            ACTION_STOP -> {
                stopAndRelease(null)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(tickerRunnable)
        if (!isStopping) {
            stopAndRelease(null)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafe(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Throwable) {
            store.updateRuntimeState {
                RecordingRuntimeState(lastError = "Could not start recording service: ${e.message}")
            }
            stopSelf()
        }
    }

    private fun beginProjection(resultCode: Int, dataIntent: Intent) {
        isStopping = false
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: run {
            store.updateRuntimeState { RecordingRuntimeState(lastError = "MediaProjection unavailable on this phone.") }
            stopSelf()
            return
        }
        val projection = runCatching { mgr.getMediaProjection(resultCode, dataIntent) }.getOrNull() ?: run {
            store.updateRuntimeState { RecordingRuntimeState(lastError = "Android declined screen capture session.") }
            stopSelf()
            return
        }
        projection.registerCallback(projectionCallback, mainHandler)
        mediaProjection = projection

        val dm = DisplayMetrics()
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        @Suppress("DEPRECATION")
        wm?.defaultDisplay?.getRealMetrics(dm)
        val rawW = if (dm.widthPixels > 0) dm.widthPixels else resources.displayMetrics.widthPixels
        val rawH = if (dm.heightPixels > 0) dm.heightPixels else resources.displayMetrics.heightPixels
        videoDpi = if (dm.densityDpi > 0) dm.densityDpi else resources.displayMetrics.densityDpi
        activeQuality = store.quality.value
        val (scaledW, scaledH) = ScreenRecordingRules.computeScaledSize(rawW, rawH, activeQuality)
        videoW = scaledW
        videoH = scaledH

        sessionStartedMs = System.currentTimeMillis()
        totalPausedMs = 0L
        pausedAtMs = 0L
        isPaused = false
        segmentIndex = 0

        if (!startNewSegment()) {
            stopAndRelease("Could not initialize screen video encoder.")
            return
        }
        mainHandler.removeCallbacks(tickerRunnable)
        mainHandler.postDelayed(tickerRunnable, TICK_INTERVAL_MS)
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
            recorder.setVideoEncodingBitRate(activeQuality.videoBitrateBps)
            recorder.setVideoFrameRate(activeQuality.fps)
            recorder.prepare()

            val display = projection.createVirtualDisplay(
                "MnemoraScreenCapture",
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
            store.markSessionStarted(now, segmentIndex, file.absolutePath)
            true
        }.getOrElse { err ->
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
                fps = activeQuality.fps,
                qualityId = activeQuality.id,
                segmentIndex = oldIndex,
            )
        }
        if (!startNewSegment()) {
            stopAndRelease("Stopped after finishing segment $oldIndex.")
        }
    }

    private fun stopAndRelease(errorMsg: String?) {
        if (isStopping) return
        isStopping = true
        mainHandler.removeCallbacks(tickerRunnable)

        val finishedFile = activeFile
        val finishedId = activeClipId
        val finishedStart = activeStartMs
        val finishedIndex = segmentIndex
        val endMs = System.currentTimeMillis()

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
                fps = activeQuality.fps,
                qualityId = activeQuality.id,
                segmentIndex = finishedIndex,
            )
        }
        store.updateRuntimeState {
            RecordingRuntimeState(
                isRecording = false,
                isPaused = false,
                lastError = errorMsg,
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Screen Video Recording (Minimized)",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "Minimized local recording indicator. Android SystemUI controls the OS screen-cast status icon."
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(channel)
    }

    private fun updateNotification(elapsedMs: Long) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(elapsedMs, isPaused))
    }

    private fun buildNotification(elapsedMs: Long, paused: Boolean): Notification {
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
        val title = if (paused) "Screen recording paused" else "Recording phone screen · ${ScreenRecordingRules.formatOffsetClock(elapsedMs)}"
        val body = "Saved locally inside Mnemora (segment $segmentIndex). Tap Stop to save clip."
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_remembrance_string_mono)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(
                        this,
                        if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                    ),
                    if (paused) "Resume" else "Pause",
                    pauseResumeIntent,
                ).build(),
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "Stop",
                    stopIntent,
                ).build(),
            )
            .build()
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

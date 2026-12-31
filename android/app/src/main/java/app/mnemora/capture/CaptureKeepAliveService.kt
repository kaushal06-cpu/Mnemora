package app.mnemora.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.mnemora.MainActivity
import app.mnemora.R
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppSwitchFormatter

/**
 * Persistent foreground notification showing automatic capture status and one-tap Pause / Resume.
 * Never hidden: the user always knows when Mnemora is recording.
 */
class CaptureKeepAliveService : Service() {

    private lateinit var store: AppSwitchStore

    override fun onCreate() {
        super.onCreate()
        store = AppSwitchStore.get(this)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> store.setPaused(true)
            ACTION_RESUME -> {
                store.setPaused(false)
                UsageAndMediaImporter(this).syncRecentUsageSwitches(store, hoursBack = 24)
            }
            ACTION_REFRESH -> Unit
            ACTION_START -> Unit
        }

        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Throwable) {
            store.recordError("Notification service could not start: ${e.message}")
            stopSelf()
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.capture_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.capture_channel_desc)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val health = store.health.value
        val title = if (health.isPaused) {
            "Mnemora is paused"
        } else {
            "Mnemora is recording app switches"
        }
        val body = when {
            health.isPaused -> "Tap Resume to continue automatic recording."
            health.lastAppLabel != null && health.lastSwitchMs != null ->
                "Last: ${health.lastAppLabel} at ${AppSwitchFormatter.formatFullTimestamp(health.lastSwitchMs)}"
            else -> "Waiting for your first app switch after permissions are granted."
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val toggleActionIntent = Intent(this, CaptureKeepAliveService::class.java).apply {
            action = if (health.isPaused) ACTION_RESUME else ACTION_PAUSE
        }
        val togglePending = PendingIntent.getService(
            this,
            1,
            toggleActionIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val actionLabel = if (health.isPaused) "Resume" else "Pause"
        val actionIcon = if (health.isPaused) {
            android.R.drawable.ic_media_play
        } else {
            android.R.drawable.ic_media_pause
        }

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_remembrance_string_mono)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, actionIcon),
                    actionLabel,
                    togglePending,
                ).build()
            )
            .build()
    }

    companion object {
        const val CHANNEL_ID = "mnemora_capture"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "app.mnemora.action.START_CAPTURE"
        const val ACTION_REFRESH = "app.mnemora.action.REFRESH_CAPTURE"
        const val ACTION_PAUSE = "app.mnemora.action.PAUSE_CAPTURE"
        const val ACTION_RESUME = "app.mnemora.action.RESUME_CAPTURE"

        fun ensureRunning(context: Context) {
            if (!PermissionHelpers.areNotificationsGranted(context)) return
            val intent = Intent(context, CaptureKeepAliveService::class.java).apply {
                action = ACTION_START
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun refresh(context: Context) {
            if (!PermissionHelpers.areNotificationsGranted(context)) return
            val intent = Intent(context, CaptureKeepAliveService::class.java).apply {
                action = ACTION_REFRESH
            }
            runCatching { context.startForegroundService(intent) }
        }

        fun setPaused(context: Context, paused: Boolean) {
            val store = AppSwitchStore.get(context)
            store.setPaused(paused)
            if (PermissionHelpers.areNotificationsGranted(context)) {
                val intent = Intent(context, CaptureKeepAliveService::class.java).apply {
                    action = if (paused) ACTION_PAUSE else ACTION_RESUME
                }
                runCatching { context.startForegroundService(intent) }
            }
        }
    }
}

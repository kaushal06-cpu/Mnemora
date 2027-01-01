package app.mnemora.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.mnemora.MainActivity
import app.mnemora.R
import app.mnemora.data.AppSwitchStore
import java.util.concurrent.TimeUnit

/**
 * Periodically checks GitHub Releases every 6 hours when connected to the network.
 * When a newer build is available, downloads it on Wi-Fi (if enabled) and posts a clean
 * notification that opens Mnemora straight to the one-tap install button.
 */
class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val store = AppSwitchStore.get(applicationContext)
        if (!store.isAutoUpdateEnabled()) return Result.success()

        val update = AppUpdateManager.checkForUpdateSync(
            context = applicationContext,
            force = true,
            autoDownloadOnWifi = store.isAutoDownloadUpdatesEnabled(),
        ) ?: return Result.success()

        val lastNotified = store.getLastNotifiedUpdateBuild()
        if (update.buildNumber > lastNotified) {
            if (postUpdateNotification(applicationContext, update.buildNumber, update.title)) {
                store.setLastNotifiedUpdateBuild(update.buildNumber)
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "mnemora_github_update_check"
        private const val CHANNEL_ID = "mnemora_app_updates"
        private const val NOTIFICATION_ID = 1003

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            runCatching {
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
            }
        }

        private fun postUpdateNotification(
            context: Context,
            buildNumber: Int,
            title: String,
        ): Boolean {
            if (!PermissionHelpers.areNotificationsGranted(context)) return false
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            val channel = NotificationChannel(
                CHANNEL_ID,
                "App updates",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Notifies when a newer Mnemora build is published on GitHub."
            }
            nm.createNotificationChannel(channel)

            val openIntent = PendingIntent.getActivity(
                context,
                3,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            val body = "Mnemora Build #$buildNumber ($title) is ready. Tap to install."
            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_remembrance_string_mono)
                .setContentTitle("Mnemora update available")
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()

            nm.notify(NOTIFICATION_ID, notification)
            return true
        }
    }
}

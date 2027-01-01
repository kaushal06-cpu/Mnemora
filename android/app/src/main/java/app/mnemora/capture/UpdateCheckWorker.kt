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
 * Periodically checks GitHub Releases every hour when connected to the network.
 * When a newer build is available, downloads and SHA-256-verifies it automatically on Wi-Fi,
 * attempts a silent PackageInstaller self-update when Mnemora is already the installer of record
 * on Android 12+, or posts a one-tap update notification otherwise.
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
            autoInstallWhenReady = store.isAutoDownloadUpdatesEnabled(),
        ) ?: return Result.success()

        val lastNotified = store.getLastNotifiedUpdateBuild()
        val currentStatus = AppUpdateManager.state.value.status
        if (update.buildNumber > lastNotified && currentStatus != UpdateStatus.INSTALLING) {
            if (postUpdateNotification(applicationContext, update.buildNumber, update.title, currentStatus == UpdateStatus.READY_TO_INSTALL)) {
                store.setLastNotifiedUpdateBuild(update.buildNumber)
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "mnemora_github_update_check"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(1, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            runCatching {
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    request,
                )
            }
        }

        private fun postUpdateNotification(
            context: Context,
            buildNumber: Int,
            title: String,
            readyToInstall: Boolean,
        ): Boolean {
            if (!PermissionHelpers.areNotificationsGranted(context)) return false
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            val channel = NotificationChannel(
                AppUpdateManager.UPDATE_CHANNEL_ID,
                "App updates",
                NotificationManager.IMPORTANCE_DEFAULT,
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

            val body = if (readyToInstall) {
                "Mnemora Build #$buildNumber ($title) is verified and ready. Tap to finish installing."
            } else {
                "Mnemora Build #$buildNumber ($title) is available on GitHub. Tap to update."
            }
            val notification = Notification.Builder(context, AppUpdateManager.UPDATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_remembrance_string_mono)
                .setContentTitle(if (readyToInstall) "Mnemora update ready" else "Mnemora update available")
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()

            nm.notify(AppUpdateManager.UPDATE_NOTIFICATION_ID, notification)
            return true
        }
    }
}

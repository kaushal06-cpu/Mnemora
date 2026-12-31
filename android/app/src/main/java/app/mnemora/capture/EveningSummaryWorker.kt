package app.mnemora.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.mnemora.MainActivity
import app.mnemora.R
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.Phase6Insights
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Posts one daily evening summary notification summarizing today's tracked apps and unfinished items.
 */
class EveningSummaryWorker(
    appContext: Context,
    params: WorkerParameters,
) : Worker(appContext, params) {

    override fun doWork(): Result {
        postSummaryNow(applicationContext)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "mnemora_evening_summary"
        private const val CHANNEL_ID = "mnemora_evening_summary"
        private const val NOTIFICATION_ID = 1002

        fun scheduleDaily(context: Context) {
            val now = LocalDateTime.now()
            val targetToday = LocalDateTime.of(now.toLocalDate(), LocalTime.of(21, 0))
            val firstRun = if (now.isBefore(targetToday)) targetToday else targetToday.plusDays(1)
            val delayMinutes = Duration.between(now, firstRun).toMinutes().coerceAtLeast(1L)

            val request = PeriodicWorkRequestBuilder<EveningSummaryWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                .build()

            runCatching {
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request,
                )
            }
        }

        fun postSummaryNow(context: Context): Boolean {
            if (!PermissionHelpers.areNotificationsGranted(context)) return false
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Evening summary",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "One daily summary of tracked apps and unfinished items."
            }
            nm.createNotificationChannel(channel)

            val store = AppSwitchStore.get(context)
            val summary = Phase6Insights.buildEveningSummary(
                date = LocalDate.now(),
                switches = store.switches.value,
                items = store.screenItems.value,
                zoneId = ZoneId.systemDefault(),
            )

            val openIntent = PendingIntent.getActivity(
                context,
                2,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

            val notification = Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_remembrance_string_mono)
                .setContentTitle(summary.title)
                .setContentText(summary.body)
                .setStyle(Notification.BigTextStyle().bigText(summary.body))
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build()

            nm.notify(NOTIFICATION_ID, notification)
            return true
        }
    }
}

package app.mnemora.capture

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.mnemora.data.AppSwitchStore

/**
 * WorkManager job constrained to run while the phone is charging.
 * Classifies unanalyzed encrypted screenshots on-device without uploading anything.
 */
class RecognitionWorker(
    appContext: Context,
    params: WorkerParameters,
) : Worker(appContext, params) {

    override fun doWork(): Result {
        val store = AppSwitchStore.get(applicationContext)
        store.runPendingImageAnalysisSync()
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "mnemora_charging_recognition"

        fun scheduleWhileCharging(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiresCharging(true)
                .build()
            val request = OneTimeWorkRequestBuilder<RecognitionWorker>()
                .setConstraints(constraints)
                .build()
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    request,
                )
            }
        }
    }
}

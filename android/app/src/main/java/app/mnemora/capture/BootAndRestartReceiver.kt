package app.mnemora.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.mnemora.data.AppSwitchStore

/**
 * Restarts capture notification status and logs any gap after phone reboot or app update.
 */
class BootAndRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val store = AppSwitchStore.get(context)
        val lastSwitchMs = store.health.value.lastSwitchMs
        val nowMs = System.currentTimeMillis()
        if (lastSwitchMs != null && nowMs > lastSwitchMs + 5_000L && !store.isPaused()) {
            store.recordGap(
                startTimeMs = lastSwitchMs,
                endTimeMs = nowMs,
                reason = if (action == Intent.ACTION_BOOT_COMPLETED) "system_restarted" else "service_stopped",
            )
        }
        UsageAndMediaImporter(context).syncRecentUsageSwitches(store, hoursBack = 24)
        AppUpdateManager.cleanupOldUpdates(context)
        UpdateCheckWorker.schedule(context)
        CaptureKeepAliveService.ensureRunning(context)
    }
}

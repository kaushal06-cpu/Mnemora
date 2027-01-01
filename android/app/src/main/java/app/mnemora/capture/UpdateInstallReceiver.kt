package app.mnemora.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Receives Android PackageInstaller session results for Mnemora's verified GitHub Release updates.
 * On Android 12+, once Mnemora becomes its own installer of record, subsequent SHA-256-verified
 * updates can complete silently; if Android requires confirmation, this receiver opens the system
 * prompt when visible or posts a clickable notification when running in the background.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_INSTALL_RESULT) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }

        AppUpdateManager.onPackageInstallerResult(
            context = context.applicationContext,
            status = status,
            rawMessage = statusMessage,
            confirmIntent = confirmIntent,
        )
    }

    companion object {
        const val ACTION_INSTALL_RESULT = "app.mnemora.action.UPDATE_INSTALL_RESULT"
    }
}

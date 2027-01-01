package app.mnemora

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.mnemora.capture.AppUpdateManager
import app.mnemora.capture.CaptureKeepAliveService
import app.mnemora.capture.EveningSummaryWorker
import app.mnemora.capture.RecognitionWorker
import app.mnemora.capture.UpdateCheckWorker
import app.mnemora.capture.UsageAndMediaImporter
import app.mnemora.data.AppSwitchStore
import app.mnemora.ui.FingerKnotLogo
import app.mnemora.ui.LoomTheme
import app.mnemora.ui.MnemoraApp
import app.mnemora.widget.MnemoraWidgetProvider

class MainActivity : FragmentActivity() {
    private var unlocked by mutableStateOf(false)
    private var lockStatus by mutableStateOf<String?>(null)
    private var initialLockResolved by mutableStateOf(false)
    private var promptActive: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val store = AppSwitchStore.get(this)

        UsageAndMediaImporter(this).syncRecentUsageSwitches(store, hoursBack = 24)
        RecognitionWorker.scheduleWhileCharging(this)
        EveningSummaryWorker.scheduleDaily(this)
        CaptureKeepAliveService.ensureRunning(this)
        AppUpdateManager.cleanupOldUpdates(this)
        UpdateCheckWorker.schedule(this)
        Thread {
            store.enforceRetentionPolicySync()
            MnemoraWidgetProvider.requestUpdate(this)
        }.apply { isDaemon = true }.start()

        setContent {
            val themeMode by store.themeMode.collectAsState()
            val vaultReady by store.vaultReady.collectAsState()
            val biometricEnabled by store.biometricLockEnabledState.collectAsState()
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val resolvedDark = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> systemDark
            }

            androidx.compose.runtime.LaunchedEffect(vaultReady, biometricEnabled) {
                if (vaultReady && !initialLockResolved) {
                    initialLockResolved = true
                    AppUpdateManager.checkForUpdateAsync(
                        context = this@MainActivity,
                        force = false,
                        autoDownloadOnWifi = store.isAutoDownloadUpdatesEnabled(),
                    )
                    if (biometricEnabled) {
                        unlocked = false
                        promptBiometricUnlock()
                    } else {
                        unlocked = true
                    }
                }
            }

            androidx.compose.runtime.SideEffect {
                val barStyle = if (resolvedDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = !resolvedDark
                controller.isAppearanceLightNavigationBars = !resolvedDark
            }
            LoomTheme(mode = themeMode) {
                when {
                    !vaultReady -> {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .safeDrawingPadding(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                FingerKnotLogo(size = 52.dp)
                            }
                        }
                    }
                    unlocked || !biometricEnabled -> {
                        MnemoraApp()
                    }
                    else -> {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            SelectionContainer {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .safeDrawingPadding()
                                        .padding(32.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    FingerKnotLogo(size = 56.dp)
                                    Text(
                                        text = "Mnemora is locked",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = MaterialTheme.colorScheme.onBackground,
                                    )
                                    Text(
                                        text = lockStatus ?: "Unlock with your fingerprint, face, or device PIN to open your Day Book.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                                    )
                                    DisableSelection {
                                        Button(onClick = { promptBiometricUnlock() }) {
                                            Text("Unlock")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        val store = AppSwitchStore.get(this)
        if (!isChangingConfigurations && !promptActive && store.isBiometricLockEnabled()) {
            unlocked = false
        }
    }

    override fun onResume() {
        super.onResume()
        MnemoraWidgetProvider.requestUpdate(this)
        val store = AppSwitchStore.get(this)
        if (initialLockResolved && !unlocked && !promptActive && store.isBiometricLockEnabled()) {
            promptBiometricUnlock()
        }
    }

    private fun promptBiometricUnlock() {
        if (promptActive) return
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val manager = BiometricManager.from(this)
        when (manager.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> {
                promptActive = true
                val executor = ContextCompat.getMainExecutor(this)
                val prompt = BiometricPrompt(
                    this,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            promptActive = false
                            unlocked = true
                            lockStatus = null
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            promptActive = false
                            lockStatus = errString.toString()
                        }

                        override fun onAuthenticationFailed() {
                            lockStatus = "Not recognised — try again."
                        }
                    },
                )
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock Mnemora")
                    .setSubtitle("Verify your identity to view your local memory vault")
                    .setAllowedAuthenticators(authenticators)
                    .build()
                prompt.authenticate(info)
            }
            else -> {
                // Never lock the user out permanently if the phone has no screen lock configured.
                lockStatus = "No device screen lock or biometric enrolled; opening vault."
                unlocked = true
            }
        }
    }
}

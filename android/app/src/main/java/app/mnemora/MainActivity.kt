package app.mnemora

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import app.mnemora.capture.IntruderCameraCapture
import app.mnemora.capture.RecognitionWorker
import app.mnemora.capture.UpdateCheckWorker
import app.mnemora.capture.UsageAndMediaImporter
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.IntruderAlertRules
import app.mnemora.ui.CancelableSelectionHost
import app.mnemora.ui.FingerKnotLogo
import app.mnemora.ui.LoomTheme
import app.mnemora.ui.MnemoraApp
import app.mnemora.ui.MnemoraSelectionContainer
import app.mnemora.widget.MnemoraWidgetProvider

class MainActivity : FragmentActivity() {
    private var unlocked by mutableStateOf(false)
    private var lockStatus by mutableStateOf<String?>(null)
    private var initialLockResolved by mutableStateOf(false)
    private var promptActive: Boolean = false
    private var consecutiveAuthFailures: Int = 0
    private var lastIntruderCaptureMs: Long? = null
    private var pendingCredentialCallback: ((ok: Boolean, message: String) -> Unit)? = null

    private val deviceCredentialFallbackLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        promptActive = false
        val cb = pendingCredentialCallback
        pendingCredentialCallback = null
        if (result.resultCode == RESULT_OK) {
            consecutiveAuthFailures = 0
            if (cb != null) {
                cb(true, "Screen lock / PIN test passed — unlock works properly.")
            } else {
                unlocked = true
                lockStatus = null
            }
        } else {
            consecutiveAuthFailures += 1
            if (cb != null) {
                cb(false, "Screen lock / PIN test cancelled or failed.")
            } else {
                lockStatus = "Unlock cancelled — tap Unlock to try again."
                maybeCaptureIntruderAlert(reason = "failed_auth")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val store = AppSwitchStore.get(this)

        RecognitionWorker.scheduleWhileCharging(this)
        EveningSummaryWorker.scheduleDaily(this)
        CaptureKeepAliveService.ensureRunning(this)
        AppUpdateManager.cleanupOldUpdates(this)
        UpdateCheckWorker.schedule(this)
        // Run initial UsageStats sync & retention strictly off the main thread so startup stays instant.
        Thread {
            runCatching { UsageAndMediaImporter(this).syncRecentUsageSwitches(store, hoursBack = 24) }
            runCatching { store.enforceRetentionPolicySync() }
            runCatching { MnemoraWidgetProvider.requestUpdate(this) }
        }.apply { isDaemon = true; name = "mnemora-startup-sync" }.start()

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
                        autoInstallWhenReady = store.isAutoDownloadUpdatesEnabled(),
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
                CancelableSelectionHost {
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
                                MnemoraSelectionContainer {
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
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Button(onClick = { promptBiometricUnlock() }) {
                                                    Text("Unlock with face / fingerprint")
                                                }
                                                androidx.compose.material3.OutlinedButton(
                                                    onClick = {
                                                        if (!launchDeviceCredentialFallback("Unlock Mnemora", "Confirm your device PIN, pattern, or password", null)) {
                                                            lockStatus = getBiometricReadinessLabel()
                                                        }
                                                    },
                                                ) {
                                                    Text("Use device PIN / pattern")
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
        }
    }

    override fun onStop() {
        super.onStop()
        AppUpdateManager.isAppInForeground = false
        val store = AppSwitchStore.get(this)
        if (!isChangingConfigurations && !promptActive && store.isBiometricLockEnabled()) {
            unlocked = false
        }
    }

    override fun onResume() {
        super.onResume()
        AppUpdateManager.isAppInForeground = true
        MnemoraWidgetProvider.requestUpdate(this)
        val store = AppSwitchStore.get(this)
        if (initialLockResolved) {
            AppUpdateManager.checkForUpdateAsync(
                context = this,
                force = false,
                autoDownloadOnWifi = store.isAutoDownloadUpdatesEnabled(),
                autoInstallWhenReady = store.isAutoDownloadUpdatesEnabled(),
            )
        }
        if (initialLockResolved && !unlocked && !promptActive && store.isBiometricLockEnabled()) {
            promptBiometricUnlock()
        }
    }

    private fun resolveBestAuthenticators(): Pair<Int, Int> {
        val manager = BiometricManager.from(this)
        // Check BIOMETRIC_WEAK first so Class 2 Face Unlock (common on Vivo/Xiaomi/OnePlus/Samsung)
        // is actually offered instead of being bypassed when only fingerprint is Class 3.
        val candidates = listOf(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            BiometricManager.Authenticators.BIOMETRIC_WEAK,
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
            BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        )
        for (mask in candidates) {
            if (manager.canAuthenticate(mask) == BiometricManager.BIOMETRIC_SUCCESS) {
                return mask to BiometricManager.BIOMETRIC_SUCCESS
            }
        }
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard?.isDeviceSecure == true) {
            return BiometricManager.Authenticators.DEVICE_CREDENTIAL to BiometricManager.BIOMETRIC_SUCCESS
        }
        return candidates.first() to manager.canAuthenticate(candidates.first())
    }

    private fun buildPromptInfo(title: String, subtitle: String, mask: Int): BiometricPrompt.PromptInfo {
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(mask)
        if ((mask and BiometricManager.Authenticators.DEVICE_CREDENTIAL) == 0) {
            builder.setNegativeButtonText("Cancel")
        }
        return builder.build()
    }

    private fun launchDeviceCredentialFallback(
        title: String,
        subtitle: String,
        callback: ((ok: Boolean, message: String) -> Unit)?,
    ): Boolean {
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        if (!keyguard.isDeviceSecure) return false
        @Suppress("DEPRECATION")
        val intent = runCatching { keyguard.createConfirmDeviceCredentialIntent(title, subtitle) }.getOrNull()
            ?: return false
        pendingCredentialCallback = callback
        promptActive = true
        return runCatching {
            deviceCredentialFallbackLauncher.launch(intent)
        }.onFailure {
            pendingCredentialCallback = null
            promptActive = false
        }.isSuccess
    }

    fun getBiometricReadinessLabel(): String {
        val (_, status) = resolveBestAuthenticators()
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (status == BiometricManager.BIOMETRIC_SUCCESS) {
            return if (keyguard?.isDeviceSecure == true) {
                "Ready (biometric / device PIN available)"
            } else {
                "Ready (biometric sensor available)"
            }
        }
        return when (status) {
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "No fingerprint, face, or screen lock enrolled in Android Settings."
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "No biometric sensor found (set a device PIN/pattern lock in Settings)."
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "Biometric sensor temporarily unavailable."
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> "Security update required for biometric unlock."
            else -> "Biometric status unavailable (code $status)."
        }
    }

    fun runBiometricTest(onResult: (ok: Boolean, message: String) -> Unit) {
        if (promptActive) {
            // Clear stale flag if the previous system prompt died without invoking callbacks.
            promptActive = false
        }
        val (mask, status) = resolveBestAuthenticators()
        if (status != BiometricManager.BIOMETRIC_SUCCESS) {
            if (!launchDeviceCredentialFallback("Test Mnemora Lock", "Confirm your device PIN, pattern, or password", onResult)) {
                onResult(false, getBiometricReadinessLabel())
            }
            return
        }
        promptActive = true
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    promptActive = false
                    consecutiveAuthFailures = 0
                    onResult(true, "Biometric test passed — unlock works properly.")
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    promptActive = false
                    // Fix: this is a deliberate self-test the user asked to run, not a real
                    // unlock attempt by someone else, so it must never feed the intruder-alert
                    // counter or take a photo of the person testing their own lock.
                    onResult(false, "Biometric test ended: $errString")
                }

                override fun onAuthenticationFailed() {
                    // Fix: this previously gave no feedback at all on a single misread scan
                    // (very common) - the Settings screen looked like the button had done
                    // nothing. Now it reports the attempt immediately; the system dialog stays
                    // open underneath for another try. Not counted as an intruder-alert failure.
                    onResult(false, "Not recognised — try again, or dismiss the prompt to stop testing.")
                }
            },
        )
        try {
            val info = buildPromptInfo(
                title = "Test Mnemora Lock",
                subtitle = "Verify your fingerprint, face, or device PIN",
                mask = mask,
            )
            prompt.authenticate(info)
        } catch (err: Throwable) {
            promptActive = false
            if (!launchDeviceCredentialFallback("Test Mnemora Lock", "Confirm your device PIN, pattern, or password", onResult)) {
                onResult(false, "Could not open biometric prompt: ${err.message ?: "unsupported device sensor"}")
            }
        }
    }

    private fun maybeCaptureIntruderAlert(reason: String) {
        val store = AppSwitchStore.get(this)
        val nowMs = System.currentTimeMillis()
        // Capture immediately on every failed unlock attempt when intruder selfie is explicitly enabled.
        val shouldCapture = IntruderAlertRules.shouldCaptureAlert(
            featureEnabled = store.isIntruderSelfieEnabled(),
            hasCameraPermission = IntruderCameraCapture.hasCameraPermission(this),
            consecutiveFailures = consecutiveAuthFailures.coerceAtLeast(1),
            lastCaptureMs = lastIntruderCaptureMs,
            nowMs = nowMs,
            threshold = 1,
        )
        if (!shouldCapture) return
        lastIntruderCaptureMs = nowMs
        val attempts = consecutiveAuthFailures.coerceAtLeast(1)
        IntruderCameraCapture.captureEncryptedSelfieAsync(this) { encryptedPath, error ->
            store.recordIntruderAlert(
                reason = reason,
                failedAttempts = attempts,
                encryptedPhotoPath = encryptedPath,
                nowMs = nowMs,
            )
            if (!error.isNullOrBlank()) {
                runOnUiThread {
                    lockStatus = "Not recognised · selfie alert failed: $error"
                }
            }
        }
    }

    private fun promptBiometricUnlock() {
        if (promptActive) return
        val (mask, status) = resolveBestAuthenticators()
        when (status) {
            BiometricManager.BIOMETRIC_SUCCESS -> {
                promptActive = true
                val executor = ContextCompat.getMainExecutor(this)
                val prompt = BiometricPrompt(
                    this,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            promptActive = false
                            consecutiveAuthFailures = 0
                            unlocked = true
                            lockStatus = null
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            promptActive = false
                            unlocked = false
                            lockStatus = "Locked — $errString"
                            if (errorCode == BiometricPrompt.ERROR_LOCKOUT || errorCode == BiometricPrompt.ERROR_LOCKOUT_PERMANENT) {
                                maybeCaptureIntruderAlert(reason = "lockout")
                            }
                        }

                        override fun onAuthenticationFailed() {
                            unlocked = false
                            consecutiveAuthFailures += 1
                            lockStatus = "Face / fingerprint not recognised — try again."
                            maybeCaptureIntruderAlert(reason = "failed_auth")
                        }
                    },
                )
                try {
                    val info = buildPromptInfo(
                        title = "Unlock Mnemora",
                        subtitle = "Verify your face, fingerprint, or device PIN to open your vault",
                        mask = mask,
                    )
                    prompt.authenticate(info)
                } catch (err: Throwable) {
                    promptActive = false
                    unlocked = false
                    if (!launchDeviceCredentialFallback("Unlock Mnemora", "Confirm your device PIN, pattern, or password", null)) {
                        lockStatus = "Locked — could not open prompt: ${err.message ?: "unsupported sensor"}. Tap Use device PIN."
                    }
                }
            }
            else -> {
                // Keep locked if biometric/device lock is turned on; never silently open without verification.
                val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                if (keyguard?.isDeviceSecure == true && launchDeviceCredentialFallback("Unlock Mnemora", "Confirm your device PIN, pattern, or password", null)) {
                    return
                }
                unlocked = false
                lockStatus = getBiometricReadinessLabel() + " Set a screen lock in Android Settings or turn off lock in Mnemora Settings."
            }
        }
    }
}

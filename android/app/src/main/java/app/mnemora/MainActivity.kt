package app.mnemora

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.mnemora.capture.AppUpdateManager
import app.mnemora.capture.CaptureKeepAliveService
import app.mnemora.capture.EveningSummaryWorker
import app.mnemora.capture.IntruderCameraCapture
import app.mnemora.capture.RecognitionWorker
import app.mnemora.capture.ScreenVideoRecorderService
import app.mnemora.capture.UpdateCheckWorker
import app.mnemora.capture.UsageAndMediaImporter
import app.mnemora.data.AppSwitchStore
import app.mnemora.data.ScreenRecordingStore
import app.mnemora.domain.AppPinRules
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
    private var awaitingCredentialActivity: Boolean = false
    private var awaitingScreenConsent: Boolean = false
    private var activeBiometricPrompt: BiometricPrompt? = null
    private var consecutiveAuthFailures: Int = 0
    private var lastIntruderCaptureMs: Long? = null
    private var pendingCredentialCallback: ((ok: Boolean, message: String) -> Unit)? = null

    private val deviceCredentialFallbackLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        promptActive = false
        awaitingCredentialActivity = false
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
                lockStatus = "Unlock cancelled — try again."
                maybeCaptureIntruderAlert(reason = "failed_auth")
            }
        }
    }

    private val screenCaptureConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        awaitingScreenConsent = false
        if (result.resultCode == RESULT_OK && result.data != null) {
            ScreenVideoRecorderService.start(this, result.resultCode, result.data!!)
        } else {
            ScreenRecordingStore.get(this).updateRuntimeState {
                it.copy(
                    status = app.mnemora.domain.RecordingStatus.READY,
                    lastError = "Screen recording cancelled — grant the Android prompt to record.",
                    fileStatus = "Cancelled",
                )
            }
        }
    }

    fun requestStartScreenRecording() {
        val recStore = ScreenRecordingStore.get(this)
        if (ScreenVideoRecorderService.sessionActive || recStore.runtimeState.value.isRecording) {
            return
        }
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: run {
            recStore.updateRuntimeState {
                it.copy(
                    status = app.mnemora.domain.RecordingStatus.ERROR,
                    lastError = "Screen recording is not supported on this device.",
                )
            }
            return
        }
        awaitingScreenConsent = true
        runCatching {
            screenCaptureConsentLauncher.launch(mgr.createScreenCaptureIntent())
        }.onFailure { err ->
            awaitingScreenConsent = false
            recStore.updateRuntimeState {
                it.copy(
                    status = app.mnemora.domain.RecordingStatus.ERROR,
                    lastError = "Could not open screen capture prompt: ${err.message}",
                )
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
        // Run initial UsageStats sync strictly off the main thread so startup stays instant.
        Thread {
            runCatching { UsageAndMediaImporter(this).syncRecentUsageSwitches(store, hoursBack = 24) }
            runCatching { MnemoraWidgetProvider.requestUpdate(this) }
        }.apply { isDaemon = true; name = "mnemora-startup-sync" }.start()

        setContent {
            val themeMode by store.themeMode.collectAsState()
            val vaultReady by store.vaultReady.collectAsState()
            val biometricEnabled by store.biometricLockEnabledState.collectAsState()
            val hasAppPin by store.hasAppPin.collectAsState()
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val resolvedDark = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> systemDark
            }

            val lockRequired = biometricEnabled || hasAppPin

            androidx.compose.runtime.LaunchedEffect(vaultReady, lockRequired) {
                if (vaultReady && !initialLockResolved) {
                    initialLockResolved = true
                    AppUpdateManager.checkForUpdateAsync(
                        context = this@MainActivity,
                        force = false,
                        autoDownloadOnWifi = store.isAutoDownloadUpdatesEnabled(),
                        autoDownloadOnAnyNetwork = store.isAutoDownloadUpdatesEnabled(),
                        autoInstallWhenReady = store.isAutoDownloadUpdatesEnabled(),
                    )
                    if (lockRequired) {
                        unlocked = false
                        if (hasAnyAndroidLock()) {
                            promptBiometricUnlock()
                        } else if (!hasAppPin) {
                            lockStatus = noLockEnrolledExplanation()
                        }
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
                        unlocked || !lockRequired -> {
                            MnemoraApp()
                        }
                        else -> {
                            val androidLockReady = hasAnyAndroidLock()
                            val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                            val deviceSecure = keyguard?.isDeviceSecure == true
                            var pinEntry by remember { mutableStateOf("") }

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
                                        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        FingerKnotLogo(size = 56.dp)
                                        Text(
                                            text = "Mnemora is locked",
                                            style = MaterialTheme.typography.headlineSmall,
                                            color = MaterialTheme.colorScheme.onBackground,
                                        )
                                        Text(
                                            text = lockStatus ?: when {
                                                androidLockReady && hasAppPin ->
                                                    "Unlock with your fingerprint, face, device PIN, or your Mnemora PIN."
                                                androidLockReady ->
                                                    "Unlock with your fingerprint, face, or device PIN to open your Day Book."
                                                hasAppPin ->
                                                    "Enter your Mnemora PIN to open your Day Book."
                                                else ->
                                                    noLockEnrolledExplanation()
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                                            textAlign = TextAlign.Center,
                                        )
                                        DisableSelection {
                                            Column(
                                                modifier = Modifier.widthIn(max = 320.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                if (hasAppPin) {
                                                    OutlinedTextField(
                                                        value = pinEntry,
                                                        onValueChange = { raw ->
                                                            pinEntry = raw.filter { it in '0'..'9' }.take(AppPinRules.MAX_LENGTH)
                                                        },
                                                        label = { Text("Mnemora PIN") },
                                                        singleLine = true,
                                                        visualTransformation = PasswordVisualTransformation(),
                                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                                        modifier = Modifier.fillMaxWidth(),
                                                    )
                                                    Button(
                                                        onClick = {
                                                            if (store.verifyAppPin(pinEntry)) {
                                                                consecutiveAuthFailures = 0
                                                                pinEntry = ""
                                                                lockStatus = null
                                                                unlocked = true
                                                            } else {
                                                                consecutiveAuthFailures += 1
                                                                pinEntry = ""
                                                                lockStatus = "Wrong Mnemora PIN — try again."
                                                                maybeCaptureIntruderAlert(reason = "failed_auth")
                                                            }
                                                        },
                                                        enabled = pinEntry.length >= AppPinRules.MIN_LENGTH,
                                                        modifier = Modifier.fillMaxWidth(),
                                                    ) {
                                                        Text("Unlock with Mnemora PIN")
                                                    }
                                                }
                                                if (androidLockReady) {
                                                    Button(
                                                        onClick = { promptBiometricUnlock() },
                                                        modifier = Modifier.fillMaxWidth(),
                                                    ) {
                                                        Text("Unlock with face / fingerprint")
                                                    }
                                                }
                                                if (deviceSecure) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            if (!launchDeviceCredentialFallback("Unlock Mnemora", "Confirm your device PIN, pattern, or password", null)) {
                                                                lockStatus = getBiometricReadinessLabel()
                                                            }
                                                        },
                                                        modifier = Modifier.fillMaxWidth(),
                                                    ) {
                                                        Text("Use device PIN / pattern")
                                                    }
                                                }
                                                if (!androidLockReady && !hasAppPin) {
                                                    Button(
                                                        onClick = { openAndroidSecuritySettings() },
                                                        modifier = Modifier.fillMaxWidth(),
                                                    ) {
                                                        Text("Open Android Security Settings")
                                                    }
                                                    OutlinedButton(
                                                        onClick = {
                                                            store.setBiometricLockEnabled(false)
                                                            consecutiveAuthFailures = 0
                                                            lockStatus = null
                                                            unlocked = true
                                                        },
                                                        modifier = Modifier.fillMaxWidth(),
                                                    ) {
                                                        Text("Turn off lock & open Mnemora")
                                                    }
                                                } else if (!androidLockReady) {
                                                    TextButton(onClick = { openAndroidSecuritySettings() }) {
                                                        Text("Open Android Security Settings")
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
    }

    fun lockNow() {
        unlocked = false
        lockStatus = "Locked — verify your face, fingerprint, or PIN to unlock."
        if (hasAnyAndroidLock() && !promptActive) {
            promptBiometricUnlock()
        }
    }

    override fun onStop() {
        super.onStop()
        AppUpdateManager.isAppInForeground = false
        val store = AppSwitchStore.get(this)
        if (!isChangingConfigurations && !awaitingCredentialActivity && !awaitingScreenConsent &&
            (store.isBiometricLockEnabled() || store.hasAppPinConfigured())
        ) {
            runCatching { activeBiometricPrompt?.cancelAuthentication() }
            activeBiometricPrompt = null
            promptActive = false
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
                autoDownloadOnAnyNetwork = store.isAutoDownloadUpdatesEnabled(),
                autoInstallWhenReady = store.isAutoDownloadUpdatesEnabled(),
            )
        }
        val lockRequired = store.isBiometricLockEnabled() || store.hasAppPinConfigured()
        if (initialLockResolved && !unlocked && !promptActive && lockRequired && hasAnyAndroidLock()) {
            promptBiometricUnlock()
        }
    }

    fun hasAnyAndroidLock(): Boolean {
        val (_, status) = resolveBestAuthenticators()
        if (status == BiometricManager.BIOMETRIC_SUCCESS) return true
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return keyguard?.isDeviceSecure == true
    }

    fun openAndroidSecuritySettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_SECURITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
    }

    private fun noLockEnrolledExplanation(): String =
        "Android reports no Class 2/3 fingerprint, face, or screen lock available to apps. " +
            "2D front-camera face unlock on many phones isn't exposed to Mnemora by Android. " +
            "Set a screen lock (PIN/fingerprint) in Android Settings, or turn off lock below and add a Mnemora PIN in Settings."

    private fun resolveBestAuthenticators(): Pair<Int, Int> {
        val manager = BiometricManager.from(this)
        // Prioritize biometric-only (BIOMETRIC_WEAK includes Class 2 Face Unlock when OEM exposes it)
        // so Android invokes the face/fingerprint scanner directly instead of skipping straight to PIN.
        val candidates = listOf(
            BiometricManager.Authenticators.BIOMETRIC_WEAK,
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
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
            .setConfirmationRequired(false)
        if ((mask and BiometricManager.Authenticators.DEVICE_CREDENTIAL) == 0) {
            val hasPinFallback = AppSwitchStore.get(this).hasAppPinConfigured() ||
                (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true
            builder.setNegativeButtonText(if (hasPinFallback) "Use PIN instead" else "Cancel")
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
        awaitingCredentialActivity = true
        return runCatching {
            deviceCredentialFallbackLauncher.launch(intent)
        }.onFailure {
            pendingCredentialCallback = null
            promptActive = false
            awaitingCredentialActivity = false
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
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                "No Class 2/3 fingerprint, face, or screen lock exposed to apps. Set a screen lock or use a Mnemora PIN."
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                "No biometric sensor exposed to apps (set a device PIN/pattern or Mnemora PIN)."
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                "Biometric sensor temporarily unavailable."
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
                "Security update required for biometric unlock."
            else -> "Biometric status unavailable (code $status)."
        }
    }

    fun authenticateOwner(
        title: String,
        subtitle: String,
        onRequireAppPin: (() -> Unit)? = null,
        onResult: (ok: Boolean, message: String) -> Unit,
    ) {
        val store = AppSwitchStore.get(this)
        val (mask, status) = resolveBestAuthenticators()
        if (status != BiometricManager.BIOMETRIC_SUCCESS) {
            if (launchDeviceCredentialFallback(title, subtitle, onResult)) {
                return
            }
            if (store.hasAppPinConfigured() && onRequireAppPin != null) {
                onRequireAppPin()
                return
            }
            // No Android lock and no Mnemora PIN configured on this device.
            onResult(true, "No device lock enrolled.")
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
                    onResult(true, "Verified.")
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    promptActive = false
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON && store.hasAppPinConfigured() && onRequireAppPin != null) {
                        onRequireAppPin()
                    } else if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                        launchDeviceCredentialFallback(title, subtitle, onResult)
                    } else {
                        onResult(false, "Authentication cancelled: $errString")
                    }
                }

                override fun onAuthenticationFailed() {
                    consecutiveAuthFailures += 1
                }
            },
        )
        try {
            prompt.authenticate(buildPromptInfo(title, subtitle, mask))
        } catch (err: Throwable) {
            promptActive = false
            if (!launchDeviceCredentialFallback(title, subtitle, onResult)) {
                if (store.hasAppPinConfigured() && onRequireAppPin != null) {
                    onRequireAppPin()
                } else {
                    onResult(false, "Authentication error: ${err.message ?: "unavailable"}")
                }
            }
        }
    }

    fun runBiometricTest(onResult: (ok: Boolean, message: String) -> Unit) {
        if (promptActive) {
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
                    onResult(false, "Biometric test ended: $errString")
                }

                override fun onAuthenticationFailed() {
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
        if (!hasAnyAndroidLock() && !store.hasAppPinConfigured()) return
        val nowMs = System.currentTimeMillis()
        val shouldCapture = IntruderAlertRules.shouldCaptureAlert(
            featureEnabled = store.isIntruderSelfieEnabled(),
            hasCameraPermission = IntruderCameraCapture.hasCameraPermission(this),
            consecutiveFailures = consecutiveAuthFailures,
            lastCaptureMs = lastIntruderCaptureMs,
            nowMs = nowMs,
            threshold = 2,
        )
        if (!shouldCapture) return
        lastIntruderCaptureMs = nowMs
        val attempts = consecutiveAuthFailures.coerceAtLeast(2)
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
        val store = AppSwitchStore.get(this)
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
                            activeBiometricPrompt = null
                            consecutiveAuthFailures = 0
                            unlocked = true
                            lockStatus = null
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            promptActive = false
                            activeBiometricPrompt = null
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
                activeBiometricPrompt = prompt
                try {
                    val info = buildPromptInfo(
                        title = "Unlock Mnemora",
                        subtitle = "Verify your face, fingerprint, or device PIN to open your vault",
                        mask = mask,
                    )
                    prompt.authenticate(info)
                } catch (err: Throwable) {
                    promptActive = false
                    activeBiometricPrompt = null
                    unlocked = false
                    if (!launchDeviceCredentialFallback("Unlock Mnemora", "Confirm your device PIN, pattern, or password", null)) {
                        lockStatus = "Locked — could not open prompt: ${err.message ?: "unsupported sensor"}."
                    }
                }
            }
            else -> {
                val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                if (keyguard?.isDeviceSecure == true && launchDeviceCredentialFallback("Unlock Mnemora", "Confirm your device PIN, pattern, or password", null)) {
                    return
                }
                unlocked = false
                lockStatus = if (store.hasAppPinConfigured()) {
                    "Enter your Mnemora PIN to unlock."
                } else {
                    noLockEnrolledExplanation()
                }
            }
        }
    }
}

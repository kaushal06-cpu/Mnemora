package app.mnemora.domain

/**
 * Pure JVM rules for optional intruder-selfie security alerts triggered on failed Mnemora unlocks.
 * Never claims silent OS-lockscreen background capture; runs only when explicitly opted in.
 */
data class IntruderAlertRecord(
    val id: String,
    val timestampMs: Long,
    val timezoneId: String,
    val reason: String,
    val failedAttempts: Int,
    val encryptedPhotoPath: String?,
)

object IntruderAlertRules {
    const val DEFAULT_FAILURE_THRESHOLD = 2
    const val CAPTURE_COOLDOWN_MS = 20_000L
    const val MAX_ALERTS_RETAINED = 30

    fun shouldCaptureAlert(
        featureEnabled: Boolean,
        hasCameraPermission: Boolean,
        consecutiveFailures: Int,
        lastCaptureMs: Long?,
        nowMs: Long,
        threshold: Int = DEFAULT_FAILURE_THRESHOLD,
        cooldownMs: Long = CAPTURE_COOLDOWN_MS,
    ): Boolean {
        if (!featureEnabled || !hasCameraPermission) return false
        if (consecutiveFailures < threshold.coerceAtLeast(1)) return false
        if (lastCaptureMs != null && (nowMs - lastCaptureMs) < cooldownMs) return false
        return true
    }

    fun pruneAlerts(
        alerts: List<IntruderAlertRecord>,
        maxCount: Int = MAX_ALERTS_RETAINED,
    ): List<IntruderAlertRecord> =
        alerts.sortedByDescending { it.timestampMs }.take(maxCount.coerceAtLeast(1))

    fun formatReasonLabel(reason: String, failedAttempts: Int): String = when (reason) {
        "lockout" -> "Biometric locked out ($failedAttempts failed)"
        "test" -> "Manual security test"
        "failed_auth" -> "Unrecognized unlock ($failedAttempts failed)"
        else -> "Unlock alert ($failedAttempts failed)"
    }
}

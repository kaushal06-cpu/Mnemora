package app.mnemora.domain

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Pure-JVM salted PBKDF2-SHA256 PIN hashing & constant-time verification for Mnemora's
 * optional local app lock fallback (ensures unlock works reliably even on phones whose
 * 2D front-camera face unlock is hidden from Android's BiometricPrompt API).
 */
object AppPinRules {
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 6

    data class PinCredential(
        val saltBase64: String,
        val hashBase64: String,
    )

    fun isValidPin(pin: String): Boolean =
        pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

    fun createCredential(pin: String): PinCredential {
        require(isValidPin(pin)) { "PIN must be $MIN_LENGTH–$MAX_LENGTH digits." }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = derive(pin, salt)
        return PinCredential(
            saltBase64 = Base64.getEncoder().encodeToString(salt),
            hashBase64 = Base64.getEncoder().encodeToString(hash),
        )
    }

    fun verifyPin(pin: String, saltBase64: String?, hashBase64: String?): Boolean {
        if (!isValidPin(pin) || saltBase64.isNullOrBlank() || hashBase64.isNullOrBlank()) return false
        return runCatching {
            val salt = Base64.getDecoder().decode(saltBase64)
            val expected = Base64.getDecoder().decode(hashBase64)
            val actual = derive(pin, salt)
            MessageDigest.isEqual(expected, actual)
        }.getOrDefault(false)
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

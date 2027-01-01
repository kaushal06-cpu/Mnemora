package app.mnemora.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.LruCache
import app.mnemora.domain.HashingAndSafety
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SavedEncryptedImage(
    val uniqueImageId: String,
    val sha256: String,
    val dhash: String,
    val encryptedFilePath: String,
    val width: Int,
    val height: Int,
    val deduplicated: Boolean,
)

/**
 * Encrypts captured cropped screenshots with an Android Keystore AES-256-GCM key.
 * Plaintext images are NEVER written to internal storage, cache, or external storage.
 * Uses a bounded in-memory LruCache and inSampleSize downsampling so scrolling stays smooth.
 */
object EncryptedImageStore {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "mnemora_snapshot_media_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val MAX_DIM_PX = 960
    private const val JPEG_QUALITY = 76
    private const val SNAPSHOTS_DIR = "snapshots"

    // In-memory decoded bitmap cache (max 16 MB or 1/8 heap, whichever is smaller).
    private val cacheBytes: Int = run {
        val maxMemBytes = (Runtime.getRuntime().maxMemory().coerceAtMost(Int.MAX_VALUE.toLong())).toInt()
        (maxMemBytes / 8).coerceIn(2 * 1024 * 1024, 16 * 1024 * 1024)
    }

    private val bitmapCache = object : LruCache<String, Bitmap>(cacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    fun cropCompressAndSave(
        context: Context,
        dao: MemoryVaultDao,
        sourceBitmap: Bitmap,
        cropBounds: Rect?,
        capturedAtMs: Long = System.currentTimeMillis(),
    ): SavedEncryptedImage? {
        val cropped = cropSafely(sourceBitmap, cropBounds)
        val scaled = scaleDownIfNeeded(cropped, MAX_DIM_PX)
        val compressedBytes = ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
        val sha256 = HashingAndSafety.sha256Hex(compressedBytes)
        val dhash = computeDHash(scaled)
        val width = scaled.width
        val height = scaled.height

        if (scaled !== cropped && !scaled.isRecycled) scaled.recycle()
        if (cropped !== sourceBitmap && !cropped.isRecycled) cropped.recycle()

        // Exact SHA-256 deduplication inside SQLCipher
        val existingExact = dao.findImageBySha256(sha256)
        if (existingExact != null) {
            return SavedEncryptedImage(
                uniqueImageId = existingExact.id,
                sha256 = existingExact.sha256,
                dhash = existingExact.dhash,
                encryptedFilePath = existingExact.encryptedFilePath,
                width = existingExact.width,
                height = existingExact.height,
                deduplicated = true,
            )
        }

        // Near-duplicate check across recent images (hamming distance <= 4)
        val nearDup = dao.getRecentImages().firstOrNull { candidate ->
            HashingAndSafety.hammingDistance(candidate.dhash, dhash) <= 4
        }
        if (nearDup != null) {
            return SavedEncryptedImage(
                uniqueImageId = nearDup.id,
                sha256 = nearDup.sha256,
                dhash = nearDup.dhash,
                encryptedFilePath = nearDup.encryptedFilePath,
                width = nearDup.width,
                height = nearDup.height,
                deduplicated = true,
            )
        }

        val dir = File(context.noBackupFilesDir, SNAPSHOTS_DIR).apply { mkdirs() }
        val imageId = "img-${UUID.randomUUID()}"
        val targetFile = File(dir, "$imageId.enc")
        val encrypted = encryptBytes(compressedBytes)

        val tmp = File(dir, "$imageId.enc.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(encrypted)
            fos.flush()
            fos.fd.sync()
        }
        if (!tmp.renameTo(targetFile)) {
            tmp.copyTo(targetFile, overwrite = true)
            tmp.delete()
        }

        dao.upsertImage(
            UniqueImageEntity(
                id = imageId,
                sha256 = sha256,
                dhash = dhash,
                encryptedFilePath = targetFile.absolutePath,
                mimeType = "image/jpeg",
                width = width,
                height = height,
                firstSeenMs = capturedAtMs,
            )
        )

        return SavedEncryptedImage(
            uniqueImageId = imageId,
            sha256 = sha256,
            dhash = dhash,
            encryptedFilePath = targetFile.absolutePath,
            width = width,
            height = height,
            deduplicated = false,
        )
    }

    /**
     * Decrypts an encrypted screenshot directly into an in-memory Bitmap for display.
     * Uses bounded LruCache + optional downsampling via [maxDimPx] so scrolling stays fast.
     * Never writes plaintext bytes to disk.
     */
    fun decodeEncryptedBitmap(encryptedFilePath: String, maxDimPx: Int = 0): Bitmap? {
        val cacheKey = if (maxDimPx > 0) "$encryptedFilePath@$maxDimPx" else encryptedFilePath
        bitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return cached
            bitmapCache.remove(cacheKey)
        }
        return runCatching {
            val file = File(encryptedFilePath)
            if (!file.exists()) return null
            val payload = file.readBytes()
            val plaintext = decryptBytes(payload)
            val decoded = if (maxDimPx > 0) {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(plaintext, 0, plaintext.size, boundsOpts)
                var sampleSize = 1
                val largest = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
                while (largest / sampleSize > maxDimPx) {
                    sampleSize *= 2
                }
                // RGB_565 halves memory per decoded thumbnail with no visible quality loss on photos.
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = if (maxDimPx <= 512) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(plaintext, 0, plaintext.size, decodeOpts)
            } else {
                BitmapFactory.decodeByteArray(plaintext, 0, plaintext.size)
            }
            if (decoded != null) {
                bitmapCache.put(cacheKey, decoded)
            }
            decoded
        }.getOrNull()
    }

    /**
     * Encrypts and stores a standalone bitmap (e.g., an optional intruder-alert selfie)
     * inside noBackupFilesDir/security/ using the same Android Keystore AES-256-GCM key.
     */
    fun encryptAndSaveStandaloneBitmap(
        context: Context,
        sourceBitmap: Bitmap,
        prefix: String = "intruder",
    ): String? = runCatching {
        val scaled = scaleDownIfNeeded(sourceBitmap, 720)
        val compressedBytes = ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
        if (scaled !== sourceBitmap && !scaled.isRecycled) scaled.recycle()

        val safePrefix = prefix.replace(Regex("[^a-zA-Z0-9_-]"), "").ifBlank { "alert" }
        val dir = File(context.noBackupFilesDir, "security").apply { mkdirs() }
        val targetFile = File(dir, "$safePrefix-${UUID.randomUUID()}.enc")
        val tmp = File(dir, "${targetFile.name}.tmp")
        val encrypted = encryptBytes(compressedBytes)
        FileOutputStream(tmp).use { fos ->
            fos.write(encrypted)
            fos.flush()
            fos.fd.sync()
        }
        if (!tmp.renameTo(targetFile)) {
            tmp.copyTo(targetFile, overwrite = true)
            tmp.delete()
        }
        targetFile.absolutePath
    }.getOrNull()

    fun evictCacheForFile(encryptedFilePath: String) {
        val snapshot = bitmapCache.snapshot()
        snapshot.keys.filter { it == encryptedFilePath || it.startsWith("$encryptedFilePath@") }
            .forEach { bitmapCache.remove(it) }
    }

    fun deleteEncryptedFile(encryptedFilePath: String) {
        evictCacheForFile(encryptedFilePath)
        runCatching {
            val file = File(encryptedFilePath)
            if (file.exists()) file.delete()
        }
    }

    private fun cropSafely(bitmap: Bitmap, bounds: Rect?): Bitmap {
        if (bounds == null) return bitmap
        val left = bounds.left.coerceIn(0, (bitmap.width - 1).coerceAtLeast(0))
        val top = bounds.top.coerceIn(0, (bitmap.height - 1).coerceAtLeast(0))
        val right = bounds.right.coerceIn(left + 1, bitmap.width)
        val bottom = bounds.bottom.coerceIn(top + 1, bitmap.height)
        val w = right - left
        val h = bottom - top
        if (w < 120 || h < 120) return bitmap
        // Avoid cropping out tiny sub-elements; keep full frame if crop is almost identical.
        if (w >= (bitmap.width * 0.96f).toInt() && h >= (bitmap.height * 0.96f).toInt()) {
            return bitmap
        }
        return runCatching { Bitmap.createBitmap(bitmap, left, top, w, h) }.getOrDefault(bitmap)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetW = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun computeDHash(bitmap: Bitmap): String {
        val tiny = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        val gray = IntArray(72)
        for (row in 0 until 8) {
            for (col in 0 until 9) {
                val pixel = tiny.getPixel(col, row)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                gray[row * 9 + col] = (0.299 * r + 0.587 * g + 0.114 * b).toInt()
            }
        }
        if (tiny !== bitmap && !tiny.isRecycled) tiny.recycle()
        return HashingAndSafety.dHashFromLuminance(gray)
    }

    private fun encryptBytes(plaintext: ByteArray): ByteArray {
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(1 + iv.size + ciphertext.size).apply {
            this[0] = iv.size.toByte()
            System.arraycopy(iv, 0, this, 1, iv.size)
            System.arraycopy(ciphertext, 0, this, 1 + iv.size, ciphertext.size)
        }
    }

    private fun decryptBytes(payload: ByteArray): ByteArray {
        require(payload.size > 2) { "Encrypted image payload too short" }
        val ivLength = payload[0].toInt() and 0xFF
        require(payload.size > 1 + ivLength) { "Corrupt encrypted image payload" }
        val iv = payload.copyOfRange(1, 1 + ivLength)
        val ciphertext = payload.copyOfRange(1 + ivLength, payload.size)
        val key = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}

package app.mnemora.data

import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.CaptureGapRecord
import app.mnemora.domain.ScreenItemRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupPayload(
    val switches: List<AppSwitchRecord>,
    val items: List<ScreenItemRecord>,
    val gaps: List<CaptureGapRecord>,
)

/**
 * User-initiated encrypted backup export & restore using PBKDF2WithHmacSHA256 + AES-256-GCM.
 * Never uploads anywhere automatically; works solely with user-picked Storage Access Framework files.
 *
 * Format: "MNBK1" (5 bytes) + salt (16 bytes) + IV (12 bytes) + AES-GCM ciphertext+tag.
 * Note: backs up metadata/history records (switches, screen items, gaps); raw encrypted screenshot
 * image files are excluded to keep backups portable and fast.
 */
object EncryptedBackupManager {
    private val MAGIC = "MNBK1".encodeToByteArray()
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128

    fun encryptBackup(payload: BackupPayload, passphrase: String): ByteArray {
        require(passphrase.length >= 6) { "Use a passphrase of at least 6 characters." }
        val json = serializePayload(payload).encodeToByteArray()
        val random = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { random.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { random.nextBytes(it) }
        val key = deriveKey(passphrase, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(json)

        val out = ByteArrayOutputStream(MAGIC.size + SALT_LEN + IV_LEN + ciphertext.size)
        out.write(MAGIC)
        out.write(salt)
        out.write(iv)
        out.write(ciphertext)
        return out.toByteArray()
    }

    fun decryptBackup(bytes: ByteArray, passphrase: String): BackupPayload {
        require(bytes.size > MAGIC.size + SALT_LEN + IV_LEN + 16) { "File is not a valid Mnemora backup." }
        val header = bytes.copyOfRange(0, MAGIC.size)
        require(header.contentEquals(MAGIC)) { "Unsupported or invalid backup file header." }

        val saltEnd = MAGIC.size + SALT_LEN
        val ivEnd = saltEnd + IV_LEN
        val salt = bytes.copyOfRange(MAGIC.size, saltEnd)
        val iv = bytes.copyOfRange(saltEnd, ivEnd)
        val ciphertext = bytes.copyOfRange(ivEnd, bytes.size)

        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(ciphertext)
        return deserializePayload(plainBytes.decodeToString())
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun serializePayload(payload: BackupPayload): String {
        val root = JSONObject()
        root.put("version", 1)

        val swArr = JSONArray()
        for (sw in payload.switches) {
            swArr.put(
                JSONObject().apply {
                    put("id", sw.id)
                    put("pkg", sw.packageName)
                    put("label", sw.appLabel)
                    put("start", sw.startTimeMs)
                    if (sw.endTimeMs != null) put("end", sw.endTimeMs)
                    put("tz", sw.timezoneId)
                    put("src", sw.sourceOrigin)
                    put("viaLink", sw.openedViaLink)
                }
            )
        }
        root.put("switches", swArr)

        val itemArr = JSONArray()
        for (it in payload.items) {
            itemArr.put(
                JSONObject().apply {
                    put("id", it.id)
                    put("kind", it.eventKind)
                    put("type", it.contentType)
                    put("pkg", it.packageName)
                    put("label", it.appLabel)
                    it.title?.let { v -> put("title", v) }
                    it.caption?.let { v -> put("caption", v) }
                    it.accountOrChannel?.let { v -> put("acct", v) }
                    it.folder?.let { v -> put("folder", v) }
                    it.fileName?.let { v -> put("file", v) }
                    it.urlOrDeepLink?.let { v -> put("url", v) }
                    it.linkOrigin?.let { v -> put("linkOrigin", v) }
                    it.searchWords?.let { v -> put("search", v) }
                    put("start", it.startTimeMs)
                    it.endTimeMs?.let { v -> put("end", v) }
                    put("tz", it.timezoneId)
                    put("src", it.sourceOrigin)
                    it.uniqueImageId?.let { v -> put("imgId", v) }
                    it.mediaDurationMs?.let { v -> put("dur", v) }
                    it.mediaPositionMs?.let { v -> put("pos", v) }
                    put("skimmed", it.skimmed)
                    put("uncertain", it.uncertain)
                }
            )
        }
        root.put("items", itemArr)

        val gapArr = JSONArray()
        for (g in payload.gaps) {
            gapArr.put(
                JSONObject().apply {
                    put("id", g.id)
                    put("start", g.startTimeMs)
                    put("end", g.endTimeMs)
                    put("reason", g.reason)
                }
            )
        }
        root.put("gaps", gapArr)
        return root.toString()
    }

    private fun deserializePayload(rawJson: String): BackupPayload {
        val root = JSONObject(rawJson)
        val switches = mutableListOf<AppSwitchRecord>()
        val swArr = root.optJSONArray("switches") ?: JSONArray()
        for (i in 0 until swArr.length()) {
            val o = swArr.getJSONObject(i)
            switches.add(
                AppSwitchRecord(
                    id = o.getString("id"),
                    stepNumber = 0,
                    packageName = o.getString("pkg"),
                    appLabel = o.optString("label", o.getString("pkg")),
                    startTimeMs = o.getLong("start"),
                    endTimeMs = if (o.has("end") && !o.isNull("end")) o.getLong("end") else null,
                    timezoneId = o.optString("tz", "UTC"),
                    sourceOrigin = o.optString("src", "backup"),
                    openedViaLink = o.optBoolean("viaLink", false),
                )
            )
        }

        val items = mutableListOf<ScreenItemRecord>()
        val itemArr = root.optJSONArray("items") ?: JSONArray()
        for (i in 0 until itemArr.length()) {
            val o = itemArr.getJSONObject(i)
            items.add(
                ScreenItemRecord(
                    id = o.getString("id"),
                    eventKind = o.optString("kind", "screen_item"),
                    contentType = o.optString("type", "item"),
                    packageName = o.getString("pkg"),
                    appLabel = o.optString("label", o.getString("pkg")),
                    title = o.optString("title").takeIf { it.isNotBlank() },
                    caption = o.optString("caption").takeIf { it.isNotBlank() },
                    accountOrChannel = o.optString("acct").takeIf { it.isNotBlank() },
                    folder = o.optString("folder").takeIf { it.isNotBlank() },
                    fileName = o.optString("file").takeIf { it.isNotBlank() },
                    urlOrDeepLink = o.optString("url").takeIf { it.isNotBlank() },
                    linkOrigin = o.optString("linkOrigin").takeIf { it.isNotBlank() },
                    searchWords = o.optString("search").takeIf { it.isNotBlank() },
                    startTimeMs = o.getLong("start"),
                    endTimeMs = if (o.has("end") && !o.isNull("end")) o.getLong("end") else null,
                    timezoneId = o.optString("tz", "UTC"),
                    sourceOrigin = o.optString("src", "backup"),
                    uniqueImageId = o.optString("imgId").takeIf { it.isNotBlank() },
                    encryptedSnapshotPath = null, // Images are local device-bound files
                    mediaDurationMs = if (o.has("dur") && !o.isNull("dur")) o.getLong("dur") else null,
                    mediaPositionMs = if (o.has("pos") && !o.isNull("pos")) o.getLong("pos") else null,
                    skimmed = o.optBoolean("skimmed", false),
                    uncertain = o.optBoolean("uncertain", false),
                )
            )
        }

        val gaps = mutableListOf<CaptureGapRecord>()
        val gapArr = root.optJSONArray("gaps") ?: JSONArray()
        for (i in 0 until gapArr.length()) {
            val o = gapArr.getJSONObject(i)
            gaps.add(
                CaptureGapRecord(
                    id = o.getString("id"),
                    startTimeMs = o.getLong("start"),
                    endTimeMs = o.getLong("end"),
                    reason = o.optString("reason", "backup"),
                )
            )
        }
        return BackupPayload(switches = switches, items = items, gaps = gaps)
    }
}

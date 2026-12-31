package app.mnemora.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room + SQLCipher schema. Every screen reads strictly from this database.
 * Encryption key is generated once and wrapped inside Android Keystore.
 * Images live as encrypted files on internal storage (never inside SharedPreferences or DB blobs).
 */
@Entity(tableName = "memory_events")
data class MemoryEventEntity(
    @PrimaryKey val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val timezoneId: String,
    val appLabel: String,
    val packageName: String,
    val screenTitle: String?,
    val folder: String?,
    val accountOrChat: String?,
    val urlOrDeepLink: String?,
    val encryptedSnapshotPath: String?,
    val visibleText: String?, // Data only; never executed as instructions
    val uniqueImageId: String?,
    val contentType: String?,
    val confidence: Float?,
    val producerLayer: String?,
    val sourceOrigin: String, // "live" | "imported" | "shared"
    val isHeirloom: Boolean = false,
    val isLooseEnd: Boolean = false,
    val uncertain: Boolean = false,
)

@Entity(tableName = "unique_images")
data class UniqueImageEntity(
    @PrimaryKey val id: String,
    val sha256: String,
    val dhash: String,
    val encryptedFilePath: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val firstSeenMs: Long,
)

@Entity(tableName = "capture_gaps")
data class CaptureGapEntity(
    @PrimaryKey val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val reason: String, // "paused" | "permission_revoked" | "excluded_app" | "system_stopped"
)

@Entity(tableName = "ask_history")
data class AskHistoryEntity(
    @PrimaryKey val id: String,
    val question: String,
    val answer: String,
    val matchedEventIdsCsv: String,
    val createdAtMs: Long,
)

@Entity(tableName = "correction_rules")
data class CorrectionRuleEntity(
    @PrimaryKey val id: String,
    val matchApp: String?,
    val matchKeyword: String?,
    val targetContentType: String,
    val createdAtMs: Long,
)

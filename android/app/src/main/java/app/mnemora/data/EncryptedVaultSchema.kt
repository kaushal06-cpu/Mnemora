package app.mnemora.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room + SQLCipher schema (v2). Every screen reads strictly from this encrypted database.
 * Encryption passphrase is wrapped inside Android Keystore (AES-256-GCM).
 * Pictures live as AES-256-GCM encrypted files on internal storage (never plaintext, never DB blobs).
 */
@Entity(
    tableName = "memory_events",
    indices = [
        Index(value = ["startTimeMs"]),
        Index(value = ["packageName", "startTimeMs"]),
        Index(value = ["uniqueImageId"]),
    ],
)
data class MemoryEventEntity(
    @PrimaryKey val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long?,
    val timezoneId: String,
    val appLabel: String,
    val packageName: String,
    val screenTitle: String? = null,
    val folder: String? = null,
    val accountOrChat: String? = null,
    val urlOrDeepLink: String? = null,
    val linkOrigin: String? = null, // "browser" | "default_browser" | "chrome_bar" | "chrome_bar_partial" | "youtube_search" | "not_captured"
    val openedViaLink: Boolean = false,
    val searchWords: String? = null,
    val encryptedSnapshotPath: String? = null,
    val visibleText: String? = null, // Data only; never executed as instructions
    val uniqueImageId: String? = null,
    val contentType: String? = null, // "session" | "video" | "reel" | "pin" | "photo" | "page" | "search" | "chat" | "file"
    val confidence: Float? = null,
    val producerLayer: String? = null,
    val sourceOrigin: String, // "accessibility" | "usage_events" | "browser" | "media_session" | "mediastore"
    val skimmed: Boolean = false,
    val isHeirloom: Boolean = false,
    val isLooseEnd: Boolean = false,
    val uncertain: Boolean = false,
    val eventKind: String = "app_switch", // "app_switch" | "screen_item" | "file_change"
    val captionText: String? = null,
    val mediaDurationMs: Long? = null,
    val mediaPositionMs: Long? = null,
    val fileName: String? = null,
    val viewsCount: Long? = null,
    val viewsRaw: String? = null,
    val likesCount: Long? = null,
    val likesRaw: String? = null,
    val commentsCount: Long? = null,
    val commentsRaw: String? = null,
    val sharesCount: Long? = null,
    val sharesRaw: String? = null,
    val repostsCount: Long? = null,
    val repostsRaw: String? = null,
    val postedDateText: String? = null,
)

@Entity(
    tableName = "unique_images",
    indices = [
        Index(value = ["sha256"]),
        Index(value = ["firstSeenMs"]),
    ],
)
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

@Entity(
    tableName = "capture_gaps",
    indices = [Index(value = ["startTimeMs"])],
)
data class CaptureGapEntity(
    @PrimaryKey val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val reason: String,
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

@Entity(tableName = "capture_meta")
data class CaptureMetaEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(
    tableName = "captured_notifications",
    indices = [
        Index(value = ["postedAtMs"]),
        Index(value = ["packageName", "postedAtMs"]),
        Index(value = ["dedupKey"]),
    ],
)
data class CapturedNotificationEntity(
    @PrimaryKey val id: String,
    val packageName: String,
    val appLabel: String,
    val title: String? = null,
    val text: String? = null,
    val subText: String? = null,
    val conversationTitle: String? = null,
    val messagesSummary: String? = null,
    val channelId: String? = null,
    val category: String? = null,
    val postedAtMs: Long,
    val timezoneId: String,
    val dedupKey: String,
    val isRedacted: Boolean = false,
)

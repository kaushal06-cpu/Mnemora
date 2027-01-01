package app.mnemora.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface MemoryVaultDao {

    @Query("SELECT * FROM memory_events WHERE eventKind = 'app_switch' ORDER BY startTimeMs ASC")
    fun getAllAppSwitches(): List<MemoryEventEntity>

    @Query("SELECT * FROM memory_events WHERE eventKind != 'app_switch' ORDER BY startTimeMs DESC LIMIT 1000")
    fun getRecentScreenItems(): List<MemoryEventEntity>

    @Query("SELECT * FROM memory_events WHERE eventKind != 'app_switch' AND startTimeMs >= :startMs AND startTimeMs <= :endMs ORDER BY startTimeMs ASC")
    fun getScreenItemsInRange(startMs: Long, endMs: Long): List<MemoryEventEntity>

    @Query("SELECT * FROM memory_events ORDER BY startTimeMs ASC")
    fun getAllEvents(): List<MemoryEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertEvent(event: MemoryEventEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertEvents(events: List<MemoryEventEntity>)

    @Query("DELETE FROM memory_events WHERE id = :id")
    fun deleteEventById(id: String)

    @Query("DELETE FROM memory_events WHERE startTimeMs >= :startMs AND startTimeMs <= :endMs")
    fun deleteEventsInRange(startMs: Long, endMs: Long): Int

    @Query("SELECT * FROM unique_images WHERE sha256 = :sha256 LIMIT 1")
    fun findImageBySha256(sha256: String): UniqueImageEntity?

    @Query("SELECT * FROM unique_images ORDER BY firstSeenMs DESC LIMIT 500")
    fun getRecentImages(): List<UniqueImageEntity>

    @Query("SELECT * FROM unique_images WHERE id = :id LIMIT 1")
    fun findImageById(id: String): UniqueImageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertImage(image: UniqueImageEntity)

    @Query("SELECT * FROM capture_gaps ORDER BY startTimeMs DESC LIMIT 500")
    fun getAllGaps(): List<CaptureGapEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertGap(gap: CaptureGapEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertGaps(gaps: List<CaptureGapEntity>)

    @Query("SELECT * FROM unique_images WHERE firstSeenMs >= :startMs AND firstSeenMs <= :endMs")
    fun getImagesInRange(startMs: Long, endMs: Long): List<UniqueImageEntity>

    @Query("SELECT * FROM unique_images WHERE firstSeenMs < :cutoffMs")
    fun getImagesBefore(cutoffMs: Long): List<UniqueImageEntity>

    @Query("DELETE FROM unique_images WHERE id = :id")
    fun deleteImageById(id: String)

    @Query("SELECT * FROM ask_history ORDER BY createdAtMs DESC LIMIT 100")
    fun getRecentAskHistory(): List<AskHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAskHistory(entry: AskHistoryEntity)

    @Query("SELECT value FROM capture_meta WHERE `key` = :key LIMIT 1")
    fun getMeta(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun setMeta(entry: CaptureMetaEntity)

    @Query("SELECT * FROM captured_notifications ORDER BY postedAtMs DESC LIMIT :limit")
    fun getRecentNotifications(limit: Int = 500): List<CapturedNotificationEntity>

    @Query("SELECT * FROM captured_notifications WHERE dedupKey = :dedupKey LIMIT 1")
    fun findNotificationByDedupKey(dedupKey: String): CapturedNotificationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertNotification(notification: CapturedNotificationEntity)

    @Query("DELETE FROM captured_notifications WHERE id = :id")
    fun deleteNotificationById(id: String)

    @Query("DELETE FROM captured_notifications WHERE postedAtMs >= :startMs AND postedAtMs <= :endMs")
    fun deleteNotificationsInRange(startMs: Long, endMs: Long): Int
}

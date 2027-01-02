package app.mnemora.domain

import java.util.Locale

enum class RecordingQuality(
    val id: String,
    val label: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val fps: Int,
    val videoBitrateBps: Int,
) {
    COMPACT_480P("480p", "Compact (480p · 24fps)", 480, 854, 24, 1_500_000),
    BALANCED_720P("720p", "Balanced (720p · 30fps)", 720, 1280, 30, 3_500_000),
    SHARP_1080P("1080p", "Sharp (1080p · 30fps)", 1080, 1920, 30, 6_000_000);

    companion object {
        fun fromId(id: String?): RecordingQuality =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BALANCED_720P
    }
}

data class RecordingAppMarker(
    val offsetMs: Long,
    val timestampMs: Long,
    val appLabel: String,
    val packageName: String,
    val contentType: String? = null,
    val title: String? = null,
)

data class ScreenRecordingRecord(
    val id: String,
    val filePath: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val fps: Int,
    val qualityId: String,
    val segmentIndex: Int = 1,
    val markers: List<RecordingAppMarker> = emptyList(),
)

data class RecordingMatch(
    val recording: ScreenRecordingRecord,
    val offsetMs: Long,
)

data class RecordingRuntimeState(
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val startedAtMs: Long? = null,
    val elapsedMs: Long = 0L,
    val segmentIndex: Int = 0,
    val activeClipPath: String? = null,
    val lastError: String? = null,
)

/**
 * Pure-JVM helpers for full-phone screen video recordings: sizing, pruning, timeline marker
 * matching, and safe scaled video dimensions.
 */
object ScreenRecordingRules {
    val storageCapOptionsMb: List<Int> = listOf(500, 1024, 2048, 5120)
    val segmentMinutesOptions: List<Int> = listOf(5, 10, 15, 30)

    /**
     * Scales device screen dimensions down to fit within [quality] while preserving aspect ratio
     * and keeping both width and height even (required by H.264 / MediaRecorder encoders).
     */
    fun computeScaledSize(
        deviceWidth: Int,
        deviceHeight: Int,
        quality: RecordingQuality,
    ): Pair<Int, Int> {
        val safeW = deviceWidth.coerceAtLeast(320)
        val safeH = deviceHeight.coerceAtLeast(320)
        val isLandscape = safeW > safeH
        val capW = if (isLandscape) quality.maxHeight else quality.maxWidth
        val capH = if (isLandscape) quality.maxWidth else quality.maxHeight
        val scale = minOf(1.0, capW.toDouble() / safeW.toDouble(), capH.toDouble() / safeH.toDouble())
        val rawW = (safeW * scale).toInt().coerceAtLeast(240)
        val rawH = (safeH * scale).toInt().coerceAtLeast(240)
        val evenW = if (rawW % 2 == 0) rawW else rawW - 1
        val evenH = if (rawH % 2 == 0) rawH else rawH - 1
        return evenW.coerceAtLeast(240) to evenH.coerceAtLeast(240)
    }

    /** Returns recordings to delete (oldest first) so remaining total stays within [maxBytes]. */
    fun selectClipsToPrune(
        recordings: List<ScreenRecordingRecord>,
        maxBytes: Long,
        activeFilePath: String? = null,
    ): List<ScreenRecordingRecord> {
        if (maxBytes <= 0L) return emptyList()
        val sortedNewestFirst = recordings.sortedByDescending { it.startTimeMs }
        var keptBytes = 0L
        val toDelete = mutableListOf<ScreenRecordingRecord>()
        for (clip in sortedNewestFirst) {
            val isActive = !activeFilePath.isNullOrBlank() && clip.filePath == activeFilePath
            if (isActive || keptBytes + clip.fileSizeBytes <= maxBytes) {
                keptBytes += clip.fileSizeBytes.coerceAtLeast(0L)
            } else {
                toDelete.add(clip)
            }
        }
        return toDelete
    }

    /** Finds the recording clip covering [timestampMs] and the exact seek offset in milliseconds. */
    fun findRecordingForTimestamp(
        recordings: List<ScreenRecordingRecord>,
        timestampMs: Long,
        toleranceMs: Long = 3_000L,
    ): RecordingMatch? {
        if (timestampMs <= 0L || recordings.isEmpty()) return null
        val match = recordings
            .sortedByDescending { it.startTimeMs }
            .firstOrNull { clip ->
                val startBound = clip.startTimeMs - toleranceMs
                val endBound = clip.endTimeMs.coerceAtLeast(clip.startTimeMs) + toleranceMs
                timestampMs in startBound..endBound
            } ?: return null
        val rawOffset = (timestampMs - match.startTimeMs).coerceAtLeast(0L)
        val clampedOffset = if (match.durationMs > 0L) rawOffset.coerceAtMost(match.durationMs) else rawOffset
        return RecordingMatch(recording = match, offsetMs = clampedOffset)
    }

    /** Deduplicates back-to-back markers for the same app and content title within [minGapMs]. */
    fun shouldAppendMarker(
        existing: List<RecordingAppMarker>,
        appLabel: String,
        contentType: String?,
        title: String?,
        timestampMs: Long,
        minGapMs: Long = 1_500L,
    ): Boolean {
        val last = existing.lastOrNull() ?: return true
        if (timestampMs - last.timestampMs < 0L) return false
        val sameApp = last.appLabel.equals(appLabel, ignoreCase = true)
        val sameType = last.contentType.orEmpty().equals(contentType.orEmpty(), ignoreCase = true)
        val sameTitle = last.title.orEmpty().equals(title.orEmpty(), ignoreCase = true)
        if (sameApp && sameType && sameTitle) return false
        if (sameApp && title.isNullOrBlank() && (timestampMs - last.timestampMs) < minGapMs) return false
        return true
    }

    fun formatFileSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> "${safe / 1024L} KB"
            else -> "$safe B"
        }
    }

    fun formatOffsetClock(offsetMs: Long): String {
        val totalSec = (offsetMs.coerceAtLeast(0L)) / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }
}

package app.mnemora.domain

import java.util.Locale

enum class RecordingStatus(val label: String) {
    READY("Ready"),
    RECORDING("Recording"),
    PAUSED("Paused"),
    SAVING("Saving"),
    STOPPED("Stopped"),
    ERROR("Error"),
}

enum class RecordingFpsOption(val fps: Int, val label: String) {
    FPS_24(24, "24 FPS"),
    FPS_30(30, "30 FPS"),
    FPS_60(60, "60 FPS");

    companion object {
        fun fromFps(fps: Int): RecordingFpsOption =
            entries.firstOrNull { it.fps == fps } ?: FPS_30
    }
}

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
    val isEncrypted: Boolean = false,
    val sha256Prefix: String? = null,
    val isCorrupted: Boolean = false,
    val recoveredFromIncomplete: Boolean = false,
    val mimeType: String = "video/mp4",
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
    val status: RecordingStatus = RecordingStatus.READY,
    val resolutionLabel: String = "720p",
    val fps: Int = 30,
    val storageUsedBytes: Long = 0L,
    val availableStorageBytes: Long = 0L,
    val fileStatus: String = "Ready",
    val isEncryptedMode: Boolean = true,
)

/**
 * Pure-JVM helpers for Mnemora Protected screen video recordings: sizing, adaptive encoding,
 * state transitions, corruption checks, pruning, and timeline marker matching.
 */
object ScreenRecordingRules {
    const val MIN_FREE_STORAGE_BYTES: Long = 80L * 1024L * 1024L // 80 MB safety floor
    val storageCapOptionsMb: List<Int> = listOf(500, 1024, 2048, 5120)
    val segmentMinutesOptions: List<Int> = listOf(5, 10, 15, 30)
    val playbackSpeedOptions: List<Float> = listOf(0.5f, 1.0f, 1.25f, 1.5f, 2.0f)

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

    /** Caps requested frame rate to what the current display/device supports. */
    fun resolveEffectiveFps(requestedFps: Int, maxSupportedFps: Int): Int {
        val clampedMax = maxSupportedFps.coerceIn(24, 60)
        return when {
            requestedFps >= 60 && clampedMax >= 55 -> 60
            requestedFps >= 30 && clampedMax >= 29 -> 30
            else -> 24
        }
    }

    /**
     * Adaptive H.264 bitrate tuned to avoid excessive battery drain and thermal throttling while
     * keeping screen text sharp across 480p/720p/1080p and 24/30/60 FPS.
     */
    fun resolveAdaptiveBitrateBps(quality: RecordingQuality, fps: Int): Int {
        val base = quality.videoBitrateBps
        return when {
            fps >= 60 -> (base * 1.45).toInt().coerceAtMost(10_000_000)
            fps <= 24 -> (base * 0.85).toInt().coerceAtLeast(900_000)
            else -> base
        }
    }

    /** Estimates approximate storage consumption in bytes per minute of recording. */
    fun estimateBytesPerMinute(quality: RecordingQuality, fps: Int): Long {
        val bps = resolveAdaptiveBitrateBps(quality, fps).toLong()
        return (bps / 8L) * 60L
    }

    fun hasEnoughStorage(
        availableBytes: Long,
        minRequiredBytes: Long = MIN_FREE_STORAGE_BYTES,
    ): Boolean = availableBytes >= minRequiredBytes

    /**
     * Validates that a state transition cannot accidentally start duplicate recording sessions
     * or move from idle straight to paused.
     */
    fun isSessionTransitionAllowed(from: RecordingStatus, to: RecordingStatus): Boolean {
        if (from == to) return false
        return when (from) {
            RecordingStatus.READY, RecordingStatus.STOPPED, RecordingStatus.ERROR ->
                to == RecordingStatus.RECORDING || to == RecordingStatus.READY || to == RecordingStatus.ERROR
            RecordingStatus.RECORDING ->
                to == RecordingStatus.PAUSED || to == RecordingStatus.SAVING || to == RecordingStatus.ERROR || to == RecordingStatus.STOPPED
            RecordingStatus.PAUSED ->
                to == RecordingStatus.RECORDING || to == RecordingStatus.SAVING || to == RecordingStatus.ERROR || to == RecordingStatus.STOPPED
            RecordingStatus.SAVING ->
                to == RecordingStatus.STOPPED || to == RecordingStatus.READY || to == RecordingStatus.ERROR
        }
    }

    /** Checks the ISO BMFF 'ftyp' box at byte offset 4..7 to spot truncated/corrupted MP4 files. */
    fun isValidMp4Header(headerBytes: ByteArray): Boolean {
        if (headerBytes.size < 12) return false
        return headerBytes[4] == 'f'.code.toByte() &&
            headerBytes[5] == 't'.code.toByte() &&
            headerBytes[6] == 'y'.code.toByte() &&
            headerBytes[7] == 'p'.code.toByte()
    }

    fun formatResolution(width: Int, height: Int): String {
        val shortEdge = minOf(width, height).coerceAtLeast(0)
        return when {
            shortEdge >= 1000 -> "1080p"
            shortEdge >= 700 -> "720p"
            shortEdge >= 460 -> "480p"
            shortEdge > 0 -> "${width}×${height}"
            else -> "720p"
        }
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

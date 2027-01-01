package app.mnemora.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class AppSwitchRecord(
    val id: String,
    val stepNumber: Int,
    val packageName: String,
    val appLabel: String,
    val startTimeMs: Long,
    val endTimeMs: Long?,
    val timezoneId: String,
    val sourceOrigin: String, // "accessibility" | "usage_events" | "browser" | "media"
    val screenTitle: String? = null,
    val accountOrChat: String? = null,
    val folder: String? = null,
    val urlOrDeepLink: String? = null,
    val linkOrigin: String? = null,
    val openedViaLink: Boolean = false,
    val searchWords: String? = null,
    val skimmed: Boolean = false,
) {
    fun durationMs(nowMs: Long = System.currentTimeMillis()): Long? {
        val end = endTimeMs ?: return null
        return (end - startTimeMs).coerceAtLeast(0L)
    }
}

data class CaptureGapRecord(
    val id: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val reason: String, // "paused" | "service_stopped" | "system_restarted" | "permission_missing"
)

data class CaptureHealthState(
    val isPaused: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val databaseEncrypted: Boolean = false,
    val lastSwitchMs: Long? = null,
    val lastAppLabel: String? = null,
    val lastPackageName: String? = null,
    val lastSourceOrigin: String? = null,
    val totalSwitches: Int = 0,
    val lastSyncMs: Long? = null,
    val lastPassNodes: Int = 0,
    val lastPassMs: Long = 0L,
    val lastError: String? = null,
)

data class CaptureMissRecord(
    val timestampMs: Long,
    val packageName: String,
    val className: String,
)

object CaptureMissRules {
    fun countForDate(
        misses: List<CaptureMissRecord>,
        date: java.time.LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int {
        val startMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return misses.count { it.timestampMs in startMs until endMs }
    }
}

/**
 * Pure JVM formatters matching Mnemora's exact timestamp spec:
 * "Thursday, 31 December 2026, 3:59:12 pm"
 */
object AppSwitchFormatter {
    private val fullPattern = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, h:mm:ss a", Locale.ENGLISH)
    private val clockPattern = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.ENGLISH)

    fun formatFullTimestamp(epochMs: Long, timezoneId: String = ZoneId.systemDefault().id): String {
        val zone = runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.systemDefault())
        return Instant.ofEpochMilli(epochMs)
            .atZone(zone)
            .format(fullPattern)
            .replace(" AM", " am")
            .replace(" PM", " pm")
    }

    fun formatClockTime(epochMs: Long, timezoneId: String = ZoneId.systemDefault().id): String {
        val zone = runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.systemDefault())
        return Instant.ofEpochMilli(epochMs)
            .atZone(zone)
            .format(clockPattern)
            .replace(" AM", " am")
            .replace(" PM", " pm")
    }

    fun formatDuration(durationMs: Long): String {
        val safeMs = durationMs.coerceAtLeast(0L)
        if (safeMs < 1_000L) return "$safeMs ms"
        if (safeMs < 10_000L && safeMs % 1_000L != 0L) {
            return "%.1f s".format(Locale.ENGLISH, safeMs / 1_000.0)
        }
        val totalSeconds = safeMs / 1_000L
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L -> "%d h %02d m".format(Locale.ENGLISH, hours, minutes)
            minutes > 0L -> "%d m %02d s".format(Locale.ENGLISH, minutes, seconds)
            else -> "$seconds s"
        }
    }
}

/**
 * Pure JVM ordering and deduplication logic for app switches.
 * Returning to an app after visiting another app ALWAYS creates a new numbered step.
 */
object AppSwitchSequence {
    fun normalizeAndNumber(
        rawRecords: List<AppSwitchRecord>,
        sameAppCooldownMs: Long = 2_000L,
    ): List<AppSwitchRecord> {
        val sorted = rawRecords
            .filter { it.packageName.isNotBlank() && it.startTimeMs > 0L }
            .sortedWith(compareBy<AppSwitchRecord> { it.startTimeMs }.thenBy { it.sourceOrigin != "accessibility" })

        val merged = mutableListOf<AppSwitchRecord>()
        for (record in sorted) {
            val prev = merged.lastOrNull()
            if (prev != null && prev.packageName == record.packageName) {
                val timeDelta = record.startTimeMs - prev.startTimeMs
                val overlapsPrev = prev.endTimeMs != null && record.startTimeMs <= prev.endTimeMs + sameAppCooldownMs
                if (timeDelta <= sameAppCooldownMs || prev.endTimeMs == null || overlapsPrev) {
                    val keepLabel = prev.appLabel.ifBlank { record.appLabel }
                    val bestEnd = when {
                        prev.endTimeMs == null && record.endTimeMs == null -> null
                        prev.endTimeMs == null -> record.endTimeMs
                        record.endTimeMs == null -> prev.endTimeMs
                        else -> maxOf(prev.endTimeMs, record.endTimeMs)
                    }
                    merged[merged.lastIndex] = prev.copy(
                        appLabel = keepLabel,
                        endTimeMs = bestEnd,
                    )
                    continue
                }
            }
            merged.add(record)
        }

        return merged.mapIndexed { index, record ->
            val nextStart = merged.getOrNull(index + 1)?.startTimeMs
            val resolvedEnd = when {
                record.endTimeMs != null && record.endTimeMs >= record.startTimeMs -> record.endTimeMs
                nextStart != null && nextStart >= record.startTimeMs -> nextStart
                else -> null
            }
            record.copy(
                stepNumber = index + 1,
                endTimeMs = resolvedEnd,
            )
        }
    }
}

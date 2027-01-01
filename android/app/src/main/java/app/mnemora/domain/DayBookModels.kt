package app.mnemora.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class AppUsageTotal(
    val packageName: String,
    val appLabel: String,
    val totalDurationMs: Long,
    val visitCount: Int,
)

data class FlowArrow(
    val fromStepNumber: Int,
    val toStepNumber: Int,
    val switchTimeMs: Long,
    val timezoneId: String,
    val openedViaLink: Boolean,
    val gapBefore: CaptureGapRecord? = null,
)

data class RelatedVisitLink(
    val fromStepNumber: Int,
    val toStepNumber: Int,
    val appLabel: String,
    val reason: String,
    val timestampMs: Long,
)

data class DayBookPage(
    val date: LocalDate,
    val dateLabel: String,
    val sessions: List<AppSwitchRecord>,
    val gaps: List<CaptureGapRecord>,
    val appTotals: List<AppUsageTotal>,
    val arrows: List<FlowArrow>,
    val relatedLinks: List<RelatedVisitLink>,
)

/**
 * Pure JVM builder for Day Book pages and Flow graphs.
 * Uses only recorded facts; never invents titles, links, durations, or semantic relations.
 */
object DayBookBuilder {
    private val dateHeaderPattern = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)

    fun formatDateHeader(date: LocalDate): String = date.format(dateHeaderPattern)

    fun availableDates(
        records: List<AppSwitchRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<LocalDate> = records
        .map { Instant.ofEpochMilli(it.startTimeMs).atZone(zoneId).toLocalDate() }
        .distinct()
        .sortedDescending()

    /**
     * Aggregates recorded time and visits per app across the 7-day window ending on [endDate].
     */
    fun weeklyAppTotals(
        endDate: LocalDate,
        allRecords: List<AppSwitchRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<AppUsageTotal> {
        val startMs = endDate.minusDays(6).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endMs = endDate.atTime(LocalTime.MAX).atZone(zoneId).toInstant().toEpochMilli()
        val window = allRecords.filter { it.startTimeMs in startMs..endMs }.sortedBy { it.startTimeMs }
        val totalsMap = linkedMapOf<String, AppUsageTotal>()
        for (i in window.indices) {
            val rec = window[i]
            val nextStart = window.getOrNull(i + 1)?.startTimeMs
            val resolvedEnd = when {
                rec.endTimeMs != null && rec.endTimeMs >= rec.startTimeMs -> rec.endTimeMs
                nextStart != null && nextStart >= rec.startTimeMs -> nextStart
                else -> null
            }
            val dur = if (resolvedEnd != null && resolvedEnd >= rec.startTimeMs) {
                resolvedEnd - rec.startTimeMs
            } else 0L
            val existing = totalsMap[rec.packageName]
            if (existing == null) {
                totalsMap[rec.packageName] = AppUsageTotal(
                    packageName = rec.packageName,
                    appLabel = rec.appLabel,
                    totalDurationMs = dur,
                    visitCount = 1,
                )
            } else {
                totalsMap[rec.packageName] = existing.copy(
                    totalDurationMs = existing.totalDurationMs + dur,
                    visitCount = existing.visitCount + 1,
                )
            }
        }
        return totalsMap.values.sortedWith(
            compareByDescending<AppUsageTotal> { it.totalDurationMs }
                .thenByDescending { it.visitCount }
                .thenBy { it.appLabel.lowercase(Locale.ENGLISH) }
        )
    }

    fun build(
        date: LocalDate,
        allRecords: List<AppSwitchRecord>,
        allGaps: List<CaptureGapRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): DayBookPage {
        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = date.atTime(LocalTime.MAX).atZone(zoneId).toInstant().toEpochMilli()

        val dayRecordsRaw = allRecords
            .filter { it.startTimeMs in dayStartMs..dayEndMs }
            .sortedBy { it.startTimeMs }

        // Number each visit chronologically within this day (1, 2, 3...)
        val daySessions = dayRecordsRaw.mapIndexed { idx, rec ->
            val nextStart = dayRecordsRaw.getOrNull(idx + 1)?.startTimeMs
            val resolvedEnd = when {
                rec.endTimeMs != null && rec.endTimeMs >= rec.startTimeMs -> rec.endTimeMs
                nextStart != null && nextStart >= rec.startTimeMs -> nextStart
                else -> null
            }
            rec.copy(stepNumber = idx + 1, endTimeMs = resolvedEnd)
        }

        val dayGaps = allGaps
            .filter { it.startTimeMs <= dayEndMs && it.endTimeMs >= dayStartMs }
            .sortedBy { it.startTimeMs }

        val totalsMap = linkedMapOf<String, AppUsageTotal>()
        for (session in daySessions) {
            val dur = session.durationMs() ?: 0L
            val existing = totalsMap[session.packageName]
            if (existing == null) {
                totalsMap[session.packageName] = AppUsageTotal(
                    packageName = session.packageName,
                    appLabel = session.appLabel,
                    totalDurationMs = dur,
                    visitCount = 1,
                )
            } else {
                totalsMap[session.packageName] = existing.copy(
                    totalDurationMs = existing.totalDurationMs + dur,
                    visitCount = existing.visitCount + 1,
                )
            }
        }
        val appTotals = totalsMap.values.sortedWith(
            compareByDescending<AppUsageTotal> { it.totalDurationMs }
                .thenByDescending { it.visitCount }
                .thenBy { it.appLabel.lowercase(Locale.ENGLISH) }
        )

        val arrows = mutableListOf<FlowArrow>()
        for (i in 0 until daySessions.lastIndex) {
            val from = daySessions[i]
            val to = daySessions[i + 1]
            val gapBetween = dayGaps.firstOrNull { g ->
                g.startTimeMs >= from.startTimeMs && g.startTimeMs <= to.startTimeMs
            }
            arrows.add(
                FlowArrow(
                    fromStepNumber = from.stepNumber,
                    toStepNumber = to.stepNumber,
                    switchTimeMs = to.startTimeMs,
                    timezoneId = to.timezoneId,
                    openedViaLink = to.openedViaLink,
                    gapBefore = gapBetween,
                )
            )
        }

        // Fact-only related links for the second Flow view (Phase 4 adds semantic/topic links).
        val related = mutableListOf<RelatedVisitLink>()
        val lastSeenByPkg = mutableMapOf<String, AppSwitchRecord>()
        for (session in daySessions) {
            val prevSame = lastSeenByPkg[session.packageName]
            if (prevSame != null) {
                related.add(
                    RelatedVisitLink(
                        fromStepNumber = prevSame.stepNumber,
                        toStepNumber = session.stepNumber,
                        appLabel = session.appLabel,
                        reason = "Same app revisited (step #${prevSame.stepNumber} → #${session.stepNumber})",
                        timestampMs = session.startTimeMs,
                    )
                )
            }
            if (session.openedViaLink && session.stepNumber > 1) {
                val prior = daySessions[session.stepNumber - 2]
                related.add(
                    RelatedVisitLink(
                        fromStepNumber = prior.stepNumber,
                        toStepNumber = session.stepNumber,
                        appLabel = session.appLabel,
                        reason = "Opened via link from ${prior.appLabel}",
                        timestampMs = session.startTimeMs,
                    )
                )
            }
            lastSeenByPkg[session.packageName] = session
        }

        return DayBookPage(
            date = date,
            dateLabel = formatDateHeader(date),
            sessions = daySessions,
            gaps = dayGaps,
            appTotals = appTotals,
            arrows = arrows,
            relatedLinks = related,
        )
    }

    /**
     * Groups 2+ consecutive short app switches (duration strictly under [shortThresholdMs])
     * into a compact expandable group so busy days scroll much faster without dropping data.
     */
    fun groupConsecutiveShortSwitches(
        sessions: List<AppSwitchRecord>,
        shortThresholdMs: Long = 10_000L,
    ): List<FlowEntry> {
        if (sessions.isEmpty()) return emptyList()
        val result = mutableListOf<FlowEntry>()
        val buffer = mutableListOf<AppSwitchRecord>()

        fun flushBuffer() {
            if (buffer.isEmpty()) return
            if (buffer.size == 1) {
                result.add(FlowEntry.Single(buffer.first()))
            } else {
                val items = buffer.toList()
                val totalDur = items.sumOf { it.durationMs() ?: 0L }
                result.add(
                    FlowEntry.ShortGroup(
                        id = "grp-${items.first().id}-${items.last().stepNumber}",
                        sessions = items,
                        totalDurationMs = totalDur,
                        anchorStartMs = items.first().startTimeMs,
                    )
                )
            }
            buffer.clear()
        }

        for (session in sessions) {
            val dur = session.durationMs()
            val isShort = dur != null && dur < shortThresholdMs
            if (isShort) {
                buffer.add(session)
            } else {
                flushBuffer()
                result.add(FlowEntry.Single(session))
            }
        }
        flushBuffer()
        return result
    }

    /**
     * Renumbers a filtered list strictly chronologically (1, 2, 3, ...) so hiding Home Screen
     * or <2s quick glances NEVER leaves skipped numbers like #1540 -> #1542 -> #1545.
     * Preserves original record IDs so Compose keys and detail lookups stay exact.
     */
    fun renumberSequentially(sessions: List<AppSwitchRecord>): List<AppSwitchRecord> {
        if (sessions.isEmpty()) return emptyList()
        return sessions
            .sortedBy { it.startTimeMs }
            .mapIndexed { idx, rec -> rec.copy(stepNumber = idx + 1) }
    }
}

sealed class FlowEntry {
    abstract val anchorStartMs: Long
    abstract val key: String

    data class Single(val session: AppSwitchRecord) : FlowEntry() {
        override val anchorStartMs: Long get() = session.startTimeMs
        override val key: String get() = "flow-${session.id}-${session.stepNumber}"
    }

    data class ShortGroup(
        val id: String,
        val sessions: List<AppSwitchRecord>,
        val totalDurationMs: Long,
        override val anchorStartMs: Long,
    ) : FlowEntry() {
        override val key: String get() = id
    }
}

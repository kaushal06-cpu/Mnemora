package app.mnemora.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class ScrollingSpell(
    val appLabel: String,
    val startTimeMs: Long,
    val durationMs: Long,
)

data class RepeatedSearchGroup(
    val normalizedQuery: String,
    val originalQuery: String,
    val count: Int,
    val latestMs: Long,
    val previousMs: Long,
)

data class FactSummary(
    val title: String,
    val detail: String,
)

/**
 * Pure JVM helpers for Phase 5 features:
 * Continue, What led me here, Time truth, Asked again, Daily recap, Weekly story, and On this day.
 * Every value is computed deterministically from real recorded data.
 */
object Phase5Insights {
    private val feedApps = setOf("Instagram", "Pinterest", "YouTube", "Reddit", "X")
    private const val SCROLL_SPELL_MIN_MS = 10 * 60_000L

    fun continueItems(items: List<ScreenItemRecord>): List<ScreenItemRecord> = items
        .filter { item ->
            val unfinishedVideo = item.mediaDurationMs != null &&
                item.mediaDurationMs > 0L &&
                item.mediaPositionMs != null &&
                item.mediaPositionMs in 5_000L until ((item.mediaDurationMs * 9L) / 10L)
            val reopenablePage = item.contentType == "page" &&
                !item.urlOrDeepLink.isNullOrBlank() &&
                !item.skimmed
            unfinishedVideo || reopenablePage
        }
        .sortedByDescending { it.startTimeMs }
        .distinctBy { it.urlOrDeepLink ?: it.title ?: it.id }
        .take(25)

    fun whatLedMeHere(
        targetStartTimeMs: Long,
        switches: List<AppSwitchRecord>,
        maxSteps: Int = 5,
    ): List<AppSwitchRecord> = switches
        .filter { it.startTimeMs < targetStartTimeMs }
        .sortedBy { it.startTimeMs }
        .takeLast(maxSteps)

    fun scrollingSpells(
        switches: List<AppSwitchRecord>,
        minDurationMs: Long = SCROLL_SPELL_MIN_MS,
    ): List<ScrollingSpell> = switches
        .filter { sw ->
            val dur = sw.durationMs() ?: 0L
            sw.appLabel in feedApps && dur >= minDurationMs
        }
        .sortedByDescending { it.durationMs() ?: 0L }
        .map { sw ->
            ScrollingSpell(
                appLabel = sw.appLabel,
                startTimeMs = sw.startTimeMs,
                durationMs = sw.durationMs() ?: 0L,
            )
        }

    fun askedAgain(
        askHistory: List<MemoryQueryAnswer>,
        items: List<ScreenItemRecord>,
    ): List<RepeatedSearchGroup> {
        val grouped = mutableMapOf<String, MutableList<Pair<String, Long>>>()

        for (ans in askHistory) {
            val norm = ans.question.trim().lowercase().replace(Regex("""\s+"""), " ")
            if (norm.length >= 3) {
                grouped.getOrPut(norm) { mutableListOf() }.add(ans.question.trim() to ans.createdAtMs)
            }
        }
        for (item in items) {
            val sw = item.searchWords?.trim() ?: continue
            val norm = sw.lowercase().replace(Regex("""\s+"""), " ")
            if (norm.length >= 3) {
                grouped.getOrPut(norm) { mutableListOf() }.add(sw to item.startTimeMs)
            }
        }

        return grouped.entries
            .filter { it.value.size >= 2 }
            .map { (norm, hits) ->
                val sorted = hits.sortedByDescending { it.second }
                RepeatedSearchGroup(
                    normalizedQuery = norm,
                    originalQuery = sorted.first().first,
                    count = sorted.size,
                    latestMs = sorted.first().second,
                    previousMs = sorted[1].second,
                )
            }
            .sortedByDescending { it.latestMs }
    }

    fun dailyRecap(
        date: LocalDate,
        switches: List<AppSwitchRecord>,
        items: List<ScreenItemRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): FactSummary {
        val page = DayBookBuilder.build(date, switches, emptyList(), zoneId)
        val dayStart = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEnd = date.atTime(LocalTime.MAX).atZone(zoneId).toInstant().toEpochMilli()
        val dayItems = items.filter { it.startTimeMs in dayStart..dayEnd }
        val topApp = page.appTotals.firstOrNull()
        val totalMs = page.appTotals.sumOf { it.totalDurationMs }
        val spells = scrollingSpells(page.sessions)
        return FactSummary(
            title = "Daily recap · ${page.dateLabel}",
            detail = if (page.sessions.isEmpty() && dayItems.isEmpty()) {
                "Nothing recorded on this day."
            } else {
                buildString {
                    append("${page.sessions.size} app visit(s), ${dayItems.size} captured item(s), total tracked ${AppSwitchFormatter.formatDuration(totalMs)}.")
                    if (topApp != null) {
                        append(" Most time: ${topApp.appLabel} (${AppSwitchFormatter.formatDuration(topApp.totalDurationMs)}).")
                    }
                    if (spells.isNotEmpty()) {
                        append(" Long scrolling spells (≥10 min): ${spells.size}.")
                    }
                }
            },
        )
    }

    fun weeklyStory(
        endDate: LocalDate,
        switches: List<AppSwitchRecord>,
        items: List<ScreenItemRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): FactSummary {
        val startDate = endDate.minusDays(6)
        val startMs = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endMs = endDate.atTime(LocalTime.MAX).atZone(zoneId).toInstant().toEpochMilli()
        val weekSwitches = switches.filter { it.startTimeMs in startMs..endMs }
        val weekItems = items.filter { it.startTimeMs in startMs..endMs }
        val byApp = weekSwitches.groupBy { it.appLabel }
            .mapValues { (_, list) -> list.sumOf { it.durationMs() ?: 0L } }
            .entries
            .sortedByDescending { it.value }
            .take(3)
        return FactSummary(
            title = "Weekly story · Last 7 days",
            detail = if (weekSwitches.isEmpty() && weekItems.isEmpty()) {
                "No activity recorded in the last 7 days."
            } else {
                val topStr = byApp.joinToString(", ") { "${it.key} (${AppSwitchFormatter.formatDuration(it.value)})" }
                "${weekSwitches.size} app visit(s) and ${weekItems.size} captured item(s). Top apps: $topStr."
            },
        )
    }

    fun onThisDay(
        today: LocalDate,
        switches: List<AppSwitchRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): FactSummary? {
        val priorMatches = switches.filter { sw ->
            val d = Instant.ofEpochMilli(sw.startTimeMs).atZone(zoneId).toLocalDate()
            d.month == today.month && d.dayOfMonth == today.dayOfMonth && d.year < today.year
        }
        if (priorMatches.isEmpty()) return null
        val years = priorMatches.map {
            Instant.ofEpochMilli(it.startTimeMs).atZone(zoneId).year
        }.distinct().sorted()
        return FactSummary(
            title = "On this day (${years.joinToString(", ")})",
            detail = "${priorMatches.size} recorded visit(s) from previous year(s).",
        )
    }
}

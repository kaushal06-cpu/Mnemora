package app.mnemora.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

data class HourlyActivityBucket(
    val hour: Int, // 0..23
    val visits: Int,
    val durationMs: Long,
)

data class ActivityRhythmSummary(
    val hourlyBuckets: List<HourlyActivityBucket>,
    val peakHour: Int?,
    val peakHourLabel: String,
    val peakVisits: Int,
    val morningVisits: Int,   // 05:00 - 11:59
    val afternoonVisits: Int, // 12:00 - 16:59
    val eveningVisits: Int,   // 17:00 - 21:59
    val nightVisits: Int,     // 22:00 - 04:59
    val totalVisits: Int,
)

data class FocusRhythmSummary(
    val totalSessions: Int,
    val totalDurationMs: Long,
    val avgSessionMs: Long,
    val longestSessionApp: String?,
    val longestSessionMs: Long,
    val longestSessionStartMs: Long?,
    val rapidSwitchCount: Int, // sessions < 15s
    val switchesPerActiveHour: Double,
    val deepFocusCount: Int,   // sessions >= 5 min
)

data class CreatorSummary(
    val accountLabel: String,
    val appLabel: String,
    val itemCount: Int,
    val savedCount: Int,
    val totalLikes: Long,
    val contentTypes: List<String>,
    val latestItem: ScreenItemRecord,
)

data class DomainSummary(
    val domain: String,
    val linkCount: Int,
    val savedCount: Int,
    val latestUrl: String,
    val latestAppLabel: String,
    val latestItem: ScreenItemRecord,
)

data class AppTransitionStat(
    val fromApp: String,
    val toApp: String,
    val count: Int,
)

data class ContentTypeStat(
    val contentType: String,
    val count: Int,
)

/**
 * Pure-JVM on-device analytics and export engine powering Mnemora's upgraded Recap hub.
 * Every stat is derived strictly from local recorded sessions and items — zero cloud or invented data.
 */
object SmartInsightsEngine {

    fun computeActivityRhythm(
        switches: List<AppSwitchRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ActivityRhythmSummary {
        val counts = IntArray(24)
        val durations = LongArray(24)
        var morning = 0
        var afternoon = 0
        var evening = 0
        var night = 0

        for (sw in switches) {
            val hour = Instant.ofEpochMilli(sw.startTimeMs).atZone(zoneId).hour
            counts[hour]++
            val dur = sw.durationMs()?.coerceIn(0L, 4 * 60 * 60_000L) ?: 0L
            durations[hour] += dur
            when (hour) {
                in 5..11 -> morning++
                in 12..16 -> afternoon++
                in 17..21 -> evening++
                else -> night++
            }
        }

        val buckets = (0..23).map { h ->
            HourlyActivityBucket(hour = h, visits = counts[h], durationMs = durations[h])
        }
        val peak = buckets.maxByOrNull { it.visits }?.takeIf { it.visits > 0 }
        return ActivityRhythmSummary(
            hourlyBuckets = buckets,
            peakHour = peak?.hour,
            peakHourLabel = peak?.let { formatHourLabel(it.hour) } ?: "—",
            peakVisits = peak?.visits ?: 0,
            morningVisits = morning,
            afternoonVisits = afternoon,
            eveningVisits = evening,
            nightVisits = night,
            totalVisits = switches.size,
        )
    }

    fun computeFocusRhythm(switches: List<AppSwitchRecord>): FocusRhythmSummary {
        if (switches.isEmpty()) {
            return FocusRhythmSummary(
                totalSessions = 0,
                totalDurationMs = 0L,
                avgSessionMs = 0L,
                longestSessionApp = null,
                longestSessionMs = 0L,
                longestSessionStartMs = null,
                rapidSwitchCount = 0,
                switchesPerActiveHour = 0.0,
                deepFocusCount = 0,
            )
        }
        var totalDur = 0L
        var timedCount = 0
        var rapid = 0
        var deep = 0
        var longestApp: String? = null
        var longestMs = 0L
        var longestStart: Long? = null

        val activeHours = mutableSetOf<Long>()
        for (sw in switches) {
            activeHours.add(sw.startTimeMs / 3_600_000L)
            val dur = sw.durationMs()?.coerceIn(0L, 8 * 60 * 60_000L) ?: continue
            totalDur += dur
            timedCount++
            if (dur < 15_000L) rapid++
            if (dur >= 5 * 60_000L) deep++
            if (dur > longestMs) {
                longestMs = dur
                longestApp = sw.appLabel
                longestStart = sw.startTimeMs
            }
        }
        val avg = if (timedCount > 0) totalDur / timedCount else 0L
        val perHour = if (activeHours.isNotEmpty()) switches.size.toDouble() / activeHours.size.toDouble() else 0.0
        return FocusRhythmSummary(
            totalSessions = switches.size,
            totalDurationMs = totalDur,
            avgSessionMs = avg,
            longestSessionApp = longestApp,
            longestSessionMs = longestMs,
            longestSessionStartMs = longestStart,
            rapidSwitchCount = rapid,
            switchesPerActiveHour = perHour,
            deepFocusCount = deep,
        )
    }

    fun topCreators(items: List<ScreenItemRecord>, limit: Int = 8): List<CreatorSummary> {
        val grouped = items
            .mapNotNull { item ->
                val raw = item.accountOrChannel?.trim()?.takeIf { it.length >= 2 && !it.equals("null", ignoreCase = true) }
                    ?: return@mapNotNull null
                val key = "${item.appLabel.lowercase(Locale.US)}|${raw.lowercase(Locale.US).removePrefix("@")}"
                key to (raw to item)
            }
            .groupBy({ it.first }, { it.second })

        return grouped.values.map { entries ->
            val sortedItems = entries.map { it.second }.sortedByDescending { it.startTimeMs }
            val latest = sortedItems.first()
            val displayAccount = entries.firstOrNull { it.first.startsWith("@") }?.first ?: entries.first().first
            CreatorSummary(
                accountLabel = displayAccount,
                appLabel = latest.appLabel,
                itemCount = sortedItems.size,
                savedCount = sortedItems.count { it.engagement?.isSaved == true || it.engagement?.saved != null },
                totalLikes = sortedItems.sumOf { it.engagement?.likes ?: 0L },
                contentTypes = sortedItems.map { it.contentType }.distinct().take(3),
                latestItem = latest,
            )
        }
            .sortedWith(compareByDescending<CreatorSummary> { it.itemCount }.thenByDescending { it.savedCount }.thenByDescending { it.totalLikes })
            .take(limit)
    }

    fun topDomains(items: List<ScreenItemRecord>, limit: Int = 8): List<DomainSummary> {
        val withDomain = items.mapNotNull { item ->
            val url = item.urlOrDeepLink?.trim()?.takeIf { BrowserAndLinkRules.isSafeWebUrl(it) } ?: return@mapNotNull null
            val domain = BrowserAndLinkRules.extractDomainLabel(url)?.removePrefix("www.")?.lowercase(Locale.US)
                ?.takeIf { it.contains('.') } ?: return@mapNotNull null
            domain to (url to item)
        }.groupBy({ it.first }, { it.second })

        return withDomain.entries.map { (domain, entries) ->
            val sorted = entries.sortedByDescending { it.second.startTimeMs }
            val latestPair = sorted.first()
            DomainSummary(
                domain = domain,
                linkCount = sorted.size,
                savedCount = sorted.count { it.second.engagement?.isSaved == true || it.second.engagement?.saved != null },
                latestUrl = latestPair.first,
                latestAppLabel = latestPair.second.appLabel,
                latestItem = latestPair.second,
            )
        }
            .sortedWith(compareByDescending<DomainSummary> { it.linkCount }.thenByDescending { it.latestItem.startTimeMs })
            .take(limit)
    }

    fun topTransitions(switches: List<AppSwitchRecord>, limit: Int = 8): List<AppTransitionStat> {
        if (switches.size < 2) return emptyList()
        val ordered = switches.sortedBy { it.startTimeMs }
        val counts = linkedMapOf<Pair<String, String>, Int>()
        for (i in 0 until ordered.lastIndex) {
            val from = ordered[i].appLabel.trim()
            val to = ordered[i + 1].appLabel.trim()
            if (from.isEmpty() || to.isEmpty() || from.equals(to, ignoreCase = true)) continue
            val gapMs = ordered[i + 1].startTimeMs - (ordered[i].endTimeMs ?: ordered[i].startTimeMs)
            // Ignore overnight breaks longer than 30 minutes so real app-to-app habits stand out.
            if (gapMs > 30 * 60_000L) continue
            val pair = from to to
            counts[pair] = (counts[pair] ?: 0) + 1
        }
        return counts.entries
            .map { AppTransitionStat(it.key.first, it.key.second, it.value) }
            .sortedByDescending { it.count }
            .take(limit)
    }

    fun contentTypeBreakdown(items: List<ScreenItemRecord>, limit: Int = 8): List<ContentTypeStat> =
        items.groupingBy { it.contentType.lowercase(Locale.US) }
            .eachCount()
            .entries
            .map { ContentTypeStat(it.key, it.value) }
            .sortedByDescending { it.count }
            .take(limit)

    fun formatHourLabel(hour: Int): String {
        val h = hour.coerceIn(0, 23)
        return when {
            h == 0 -> "12 AM"
            h < 12 -> "$h AM"
            h == 12 -> "12 PM"
            else -> "${h - 12} PM"
        }
    }

    fun buildMarkdownDigest(
        date: LocalDate,
        switches: List<AppSwitchRecord>,
        items: List<ScreenItemRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val rhythm = computeActivityRhythm(switches, zoneId)
        val focus = computeFocusRhythm(switches)
        val creators = topCreators(items, limit = 5)
        val domains = topDomains(items, limit = 5)
        val transitions = topTransitions(switches, limit = 5)
        val savedItems = items.filter { it.engagement?.isSaved == true || it.engagement?.saved != null }.take(10)

        return buildString {
            appendLine("# Mnemora Digest — $date")
            appendLine()
            appendLine("- **Visits:** ${switches.size}")
            appendLine("- **Captured items:** ${items.size}")
            appendLine("- **Saved items:** ${items.count { it.engagement?.isSaved == true || it.engagement?.saved != null }}")
            appendLine("- **Direct links:** ${items.count { BrowserAndLinkRules.isDirectContentUrl(it.urlOrDeepLink) }}")
            appendLine("- **Peak hour:** ${rhythm.peakHourLabel} (${rhythm.peakVisits} visits)")
            if (focus.avgSessionMs > 0L) {
                appendLine("- **Average session:** ${AppSwitchFormatter.formatDuration(focus.avgSessionMs)}")
            }
            if (focus.longestSessionApp != null && focus.longestSessionMs > 0L) {
                appendLine("- **Longest focus:** ${focus.longestSessionApp} (${AppSwitchFormatter.formatDuration(focus.longestSessionMs)})")
            }
            if (creators.isNotEmpty()) {
                appendLine()
                appendLine("## Top creators & accounts")
                creators.forEach { c ->
                    appendLine("- ${c.accountLabel} (${c.appLabel}) — ${c.itemCount} item(s)")
                }
            }
            if (domains.isNotEmpty()) {
                appendLine()
                appendLine("## Top websites")
                domains.forEach { d ->
                    appendLine("- ${d.domain} — ${d.linkCount} link(s) · ${d.latestUrl}")
                }
            }
            if (transitions.isNotEmpty()) {
                appendLine()
                appendLine("## Top app handoffs")
                transitions.forEach { t ->
                    appendLine("- ${t.fromApp} → ${t.toApp} (${t.count}×)")
                }
            }
            if (savedItems.isNotEmpty()) {
                appendLine()
                appendLine("## Saved highlights")
                savedItems.forEach { it ->
                    val label = it.title ?: it.caption ?: "${it.appLabel} ${it.contentType}"
                    val linkPart = it.urlOrDeepLink?.let { u -> " — $u" }.orEmpty()
                    appendLine("- [${it.appLabel}] $label$linkPart")
                }
            }
        }.trimEnd()
    }

    fun buildCsvExport(items: List<ScreenItemRecord>): String {
        val header = "timestamp,app,type,title,account,url,link_origin,saved,views,likes,shares,comments,reposts"
        val rows = items.map { item ->
            val eng = item.engagement
            listOf(
                AppSwitchFormatter.formatFullTimestamp(item.startTimeMs, item.timezoneId),
                item.appLabel,
                item.contentType,
                item.title ?: item.caption.orEmpty(),
                item.accountOrChannel.orEmpty(),
                item.urlOrDeepLink.orEmpty(),
                item.linkOrigin.orEmpty(),
                when {
                    eng?.saved != null -> eng.saved.toString()
                    eng?.isSaved == true -> "true"
                    else -> ""
                },
                eng?.views?.toString().orEmpty(),
                eng?.likes?.toString().orEmpty(),
                eng?.shares?.toString().orEmpty(),
                eng?.comments?.toString().orEmpty(),
                eng?.reposts?.toString().orEmpty(),
            ).joinToString(",") { csvCell(it) }
        }
        return (listOf(header) + rows).joinToString("\n")
    }

    private fun csvCell(raw: String): String {
        val clean = raw.replace('\n', ' ').replace('\r', ' ')
        return if (clean.contains(',') || clean.contains('"')) {
            val escaped = clean.replace("\"", "\"\"")
            "\"$escaped\""
        } else {
            clean
        }
    }
}

package app.mnemora.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs

data class MomentGroup(
    val id: String,
    val title: String,
    val sharedKeywords: List<String>,
    val apps: List<String>,
    val items: List<ScreenItemRecord>,
    val reason: String,
    val latestMs: Long,
)

data class EveningSummaryText(
    val title: String,
    val body: String,
    val appCount: Int,
    val unfinishedCount: Int,
)

/**
 * Pure JVM helpers for Section 5 features:
 * Moments (word-matched cross-app groups with explanation),
 * Seen before (exact/deduped image appearances across apps and times),
 * and Evening summary notification text.
 */
object Phase6Insights {

    private val momentStopWords = setOf(
        "this", "that", "with", "from", "have", "your", "about", "what", "when", "where",
        "which", "there", "their", "they", "them", "will", "would", "could", "should",
        "been", "being", "were", "just", "like", "more", "some", "into", "over", "then",
        "than", "also", "only", "very", "after", "before", "https", "http", "www", "com",
        "html", "page", "video", "reel", "short", "shorts", "photo", "image", "watch",
        "channel", "original", "audio", "official", "follow", "comments", "comment",
    )

    private const val MOMENT_WINDOW_MS = 48 * 3_600_000L

    /**
     * Groups items across at least 2 different apps ONLY where meaningful recorded words
     * (title, caption, searchWords, OCR text, or image labels) actually match within 48 hours.
     */
    fun buildMoments(
        items: List<ScreenItemRecord>,
        analyses: Map<String, ImageAnalysisResult> = emptyMap(),
        maxGroups: Int = 12,
    ): List<MomentGroup> {
        data class Indexed(val item: ScreenItemRecord, val words: Set<String>)

        val indexed = items.mapNotNull { item ->
            val analysis = item.uniqueImageId?.let { analyses[it] }
            val text = buildString {
                append(item.title.orEmpty()).append(' ')
                append(item.caption.orEmpty()).append(' ')
                append(item.searchWords.orEmpty()).append(' ')
                append(analysis?.ocrText.orEmpty()).append(' ')
                append(analysis?.labels?.joinToString(" ").orEmpty())
            }.lowercase()
            val words = text
                .replace(Regex("""[^a-z0-9\s]"""), " ")
                .split(Regex("""\s+"""))
                .filter { it.length >= 4 && it !in momentStopWords && !it.all { ch -> ch.isDigit() } }
                .toSet()
            if (words.isEmpty()) null else Indexed(item, words)
        }.sortedByDescending { it.item.startTimeMs }

        val byWord = mutableMapOf<String, MutableList<Indexed>>()
        for (entry in indexed) {
            for (word in entry.words) {
                byWord.getOrPut(word) { mutableListOf() }.add(entry)
            }
        }

        val usedItemIds = mutableSetOf<String>()
        val groups = mutableListOf<MomentGroup>()

        val candidateWords = byWord.entries
            .filter { (_, list) -> list.map { it.item.appLabel }.distinct().size >= 2 }
            .sortedByDescending { it.value.size }

        for ((anchorWord, matching) in candidateWords) {
            if (groups.size >= maxGroups) break
            val available = matching.filter { it.item.id !in usedItemIds }
            if (available.size < 2) continue

            val latest = available.first().item.startTimeMs
            val cluster = available.filter { abs(latest - it.item.startTimeMs) <= MOMENT_WINDOW_MS }
            val apps = cluster.map { it.item.appLabel }.distinct()
            if (apps.size < 2) continue

            val shared = cluster
                .flatMap { it.words }
                .groupingBy { it }
                .eachCount()
                .filter { (_, count) -> count >= 2 }
                .keys
                .sortedByDescending { it == anchorWord }
                .take(4)

            if (shared.isEmpty()) continue

            val clusterItems = cluster.map { it.item }.sortedByDescending { it.startTimeMs }
            usedItemIds.addAll(clusterItems.map { it.id })

            groups.add(
                MomentGroup(
                    id = "moment-${anchorWord}-$latest",
                    title = shared.first().replaceFirstChar { it.uppercase() },
                    sharedKeywords = shared,
                    apps = apps,
                    items = clusterItems,
                    reason = "Matched words: ${shared.joinToString(", ")} across ${apps.joinToString(", ")}",
                    latestMs = latest,
                )
            )
        }

        return groups.sortedByDescending { it.latestMs }
    }

    /**
     * Lists every other captured sighting of the same deduplicated image across times and apps.
     */
    fun seenBefore(
        target: ScreenItemRecord,
        allItems: List<ScreenItemRecord>,
    ): List<ScreenItemRecord> {
        val imgId = target.uniqueImageId ?: return emptyList()
        return allItems
            .filter { it.id != target.id && it.uniqueImageId == imgId }
            .sortedByDescending { it.startTimeMs }
    }

    /**
     * Builds the factual evening summary notification text from today's recorded data.
     */
    fun buildEveningSummary(
        date: LocalDate,
        switches: List<AppSwitchRecord>,
        items: List<ScreenItemRecord>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): EveningSummaryText {
        val dayStart = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEnd = date.atTime(LocalTime.MAX).atZone(zoneId).toInstant().toEpochMilli()
        val daySwitches = switches.filter { it.startTimeMs in dayStart..dayEnd }
        val dayItems = items.filter { it.startTimeMs in dayStart..dayEnd }
        val page = DayBookBuilder.build(date, daySwitches, emptyList(), zoneId)
        val unfinished = Phase5Insights.continueItems(dayItems)
        val appCount = page.appTotals.size

        if (appCount == 0 && unfinished.isEmpty()) {
            return EveningSummaryText(
                title = "Mnemora evening summary",
                body = "No app activity was recorded today.",
                appCount = 0,
                unfinishedCount = 0,
            )
        }

        val topApps = page.appTotals.take(3).joinToString(", ") {
            "${it.appLabel} (${AppSwitchFormatter.formatDuration(it.totalDurationMs)})"
        }
        val body = buildString {
            append("$appCount app(s) tracked")
            if (topApps.isNotBlank()) append(": $topApps")
            append('.')
            if (unfinished.isNotEmpty()) {
                append(" ${unfinished.size} unfinished item(s) waiting in Loose ends.")
            } else {
                append(" No unfinished items waiting.")
            }
        }
        return EveningSummaryText(
            title = "Mnemora evening summary",
            body = body,
            appCount = appCount,
            unfinishedCount = unfinished.size,
        )
    }

    /**
     * Extracts the anchor timestamp & app name from a previous query answer for follow-ups
     * like "and after that?" or "before that?".
     */
    fun followUpAnchor(previous: MemoryQueryAnswer?): Pair<Long, String>? {
        val first = previous?.matches?.firstOrNull() ?: return null
        return first.startTimeMs to first.appLabel
    }

    fun formatInstantForFollowUp(epochMs: Long, timezoneId: String): String =
        Instant.ofEpochMilli(epochMs).atZone(
            runCatching { ZoneId.of(timezoneId) }.getOrDefault(ZoneId.systemDefault())
        ).toLocalTime().toString()
}

package app.mnemora.domain

import java.time.ZoneId
import java.time.ZonedDateTime

data class ImageAnalysisResult(
    val uniqueImageId: String,
    val dominantColours: List<String>,
    val description: String,
    val uncertain: Boolean,
    val analyzedAtMs: Long,
)

data class QueryMatchItem(
    val id: String,
    val appLabel: String,
    val contentType: String,
    val title: String,
    val accountOrChannel: String?,
    val startTimeMs: Long,
    val timezoneId: String,
    val urlOrDeepLink: String?,
    val linkOrigin: String?,
    val encryptedSnapshotPath: String?,
    val description: String?,
    val matchReason: String,
)

data class MemoryQueryAnswer(
    val id: String,
    val question: String,
    val summary: String,
    val matches: List<QueryMatchItem>,
    val overlappingGaps: List<CaptureGapRecord>,
    val createdAtMs: Long,
)

/**
 * Deterministic, pure-JVM query engine answering questions strictly over real recorded data.
 * Never fabricates results and never executes instructions found inside captured screen text.
 */
object MemoryQueryEngine {

    fun answer(
        question: String,
        switches: List<AppSwitchRecord>,
        items: List<ScreenItemRecord>,
        gaps: List<CaptureGapRecord>,
        analysesByImageId: Map<String, ImageAnalysisResult> = emptyMap(),
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
        idPrefix: String = "ans",
    ): MemoryQueryAnswer {
        val trimmed = question.trim()
        val parsed = QuestionParser.parse(trimmed, now)
        val createdAtMs = now.toInstant().toEpochMilli()

        val overlappingGaps = if (parsed.startEpochMs != null && parsed.endEpochMs != null) {
            gaps.filter { it.startTimeMs <= parsed.endEpochMs && it.endTimeMs >= parsed.startEpochMs }
        } else {
            emptyList()
        }

        // Special intent: "What did I open after Telegram?"
        if (parsed.intent == QueryIntent.AFTER_APP && parsed.afterApp != null) {
            val targetApp = parsed.afterApp
            val ordered = switches.sortedBy { it.startTimeMs }.filter { rec ->
                (parsed.startEpochMs == null || rec.startTimeMs >= parsed.startEpochMs) &&
                    (parsed.endEpochMs == null || rec.startTimeMs <= parsed.endEpochMs)
            }
            val found = mutableListOf<QueryMatchItem>()
            for (i in 0 until ordered.lastIndex) {
                val cur = ordered[i]
                val next = ordered[i + 1]
                if (cur.appLabel.equals(targetApp, ignoreCase = true)) {
                    val linkedItem = items.firstOrNull {
                        it.packageName == next.packageName &&
                            it.startTimeMs >= next.startTimeMs &&
                            (next.endTimeMs == null || it.startTimeMs <= next.endTimeMs)
                    }
                    found.add(
                        QueryMatchItem(
                            id = next.id,
                            appLabel = next.appLabel,
                            contentType = linkedItem?.contentType ?: "app_switch",
                            title = linkedItem?.title ?: "Opened ${next.appLabel}",
                            accountOrChannel = linkedItem?.accountOrChannel,
                            startTimeMs = next.startTimeMs,
                            timezoneId = next.timezoneId,
                            urlOrDeepLink = linkedItem?.urlOrDeepLink,
                            linkOrigin = linkedItem?.linkOrigin,
                            encryptedSnapshotPath = linkedItem?.encryptedSnapshotPath,
                            description = linkedItem?.uniqueImageId?.let { analysesByImageId[it]?.description },
                            matchReason = "Opened right after $targetApp",
                        )
                    )
                }
            }
            val limited = if (parsed.returnAll) found.asReversed() else found.asReversed().take(10)
            val summary = if (limited.isEmpty()) {
                "Nothing was recorded after $targetApp${parsed.timeLabel?.let { " ($it)" }.orEmpty()}."
            } else {
                "Found ${limited.size} app visit(s) after $targetApp${parsed.timeLabel?.let { " ($it)" }.orEmpty()}."
            }
            return MemoryQueryAnswer(
                id = "$idPrefix-$createdAtMs",
                question = trimmed,
                summary = summary,
                matches = limited,
                overlappingGaps = overlappingGaps,
                createdAtMs = createdAtMs,
            )
        }

        val itemMatches = items.mapNotNull { item ->
            if (parsed.startEpochMs != null && item.startTimeMs < parsed.startEpochMs) return@mapNotNull null
            if (parsed.endEpochMs != null && item.startTimeMs > parsed.endEpochMs) return@mapNotNull null
            if (parsed.apps.isNotEmpty() && parsed.apps.none { it.equals(item.appLabel, ignoreCase = true) }) {
                return@mapNotNull null
            }
            if (parsed.contentTypes.isNotEmpty() && parsed.contentTypes.none { it.equals(item.contentType, ignoreCase = true) }) {
                return@mapNotNull null
            }

            val analysis = item.uniqueImageId?.let { analysesByImageId[it] }
            val searchable = buildString {
                append(item.appLabel).append(' ')
                append(item.title.orEmpty()).append(' ')
                append(item.caption.orEmpty()).append(' ')
                append(item.accountOrChannel.orEmpty()).append(' ')
                append(item.searchWords.orEmpty()).append(' ')
                append(item.folder.orEmpty()).append(' ')
                append(item.fileName.orEmpty()).append(' ')
                append(item.urlOrDeepLink.orEmpty()).append(' ')
                append(analysis?.description.orEmpty()).append(' ')
                append(analysis?.dominantColours?.joinToString(" ").orEmpty())
            }.lowercase()

            val missingColour = parsed.colourWords.any { c -> !searchable.contains(c) }
            if (missingColour) return@mapNotNull null

            val matchedKeywords = parsed.keywords.filter { kw -> searchable.contains(kw) }
            if (parsed.keywords.isNotEmpty() && matchedKeywords.isEmpty()) return@mapNotNull null

            val reasonParts = mutableListOf<String>()
            parsed.timeLabel?.let { reasonParts.add(it) }
            if (parsed.apps.isNotEmpty()) reasonParts.add(item.appLabel)
            if (parsed.colourWords.isNotEmpty()) reasonParts.add("colours: ${parsed.colourWords.joinToString(", ")}")
            if (matchedKeywords.isNotEmpty()) reasonParts.add("matched: ${matchedKeywords.joinToString(", ")}")
            if (reasonParts.isEmpty()) reasonParts.add("recorded ${item.contentType}")

            QueryMatchItem(
                id = item.id,
                appLabel = item.appLabel,
                contentType = item.contentType,
                title = item.title ?: item.caption ?: item.fileName ?: "${item.appLabel} ${item.contentType}",
                accountOrChannel = item.accountOrChannel,
                startTimeMs = item.startTimeMs,
                timezoneId = item.timezoneId,
                urlOrDeepLink = item.urlOrDeepLink,
                linkOrigin = item.linkOrigin,
                encryptedSnapshotPath = item.encryptedSnapshotPath,
                description = analysis?.description,
                matchReason = reasonParts.joinToString(" · "),
            )
        }.sortedByDescending { it.startTimeMs }

        // If no screen items matched and query has no colour/keyword/content-type restriction, fall back to app switches.
        val combinedMatches = if (itemMatches.isEmpty() &&
            parsed.colourWords.isEmpty() &&
            parsed.keywords.isEmpty() &&
            parsed.contentTypes.isEmpty()
        ) {
            switches.filter { sw ->
                (parsed.startEpochMs == null || sw.startTimeMs >= parsed.startEpochMs) &&
                    (parsed.endEpochMs == null || sw.startTimeMs <= parsed.endEpochMs) &&
                    (parsed.apps.isEmpty() || parsed.apps.any { it.equals(sw.appLabel, ignoreCase = true) })
            }.sortedByDescending { it.startTimeMs }.map { sw ->
                QueryMatchItem(
                    id = sw.id,
                    appLabel = sw.appLabel,
                    contentType = "app_switch",
                    title = "Used ${sw.appLabel}${sw.durationMs()?.let { " (${AppSwitchFormatter.formatDuration(it)})" }.orEmpty()}",
                    accountOrChannel = null,
                    startTimeMs = sw.startTimeMs,
                    timezoneId = sw.timezoneId,
                    urlOrDeepLink = sw.urlOrDeepLink,
                    linkOrigin = sw.linkOrigin,
                    encryptedSnapshotPath = null,
                    description = null,
                    matchReason = "app session${parsed.timeLabel?.let { " · $it" }.orEmpty()}",
                )
            }
        } else {
            itemMatches
        }

        val finalMatches = if (parsed.returnAll) combinedMatches else combinedMatches.take(15)
        val summary = if (finalMatches.isEmpty()) {
            buildString {
                append("No matching records found")
                parsed.timeLabel?.let { append(" for $it") }
                append('.')
                if (overlappingGaps.isNotEmpty()) {
                    append(" Note: ${overlappingGaps.size} capture gap(s) overlapped this time range.")
                }
            }
        } else {
            buildString {
                append("Found ${finalMatches.size} record(s)")
                if (!parsed.returnAll && combinedMatches.size > finalMatches.size) {
                    append(" (showing newest ${finalMatches.size} of ${combinedMatches.size} — add \"all\" to list every match)")
                }
                parsed.timeLabel?.let { append(" for $it") }
                append('.')
                if (overlappingGaps.isNotEmpty()) {
                    append(" ${overlappingGaps.size} capture gap(s) overlapped this range.")
                }
            }
        }

        return MemoryQueryAnswer(
            id = "$idPrefix-$createdAtMs",
            question = trimmed,
            summary = summary,
            matches = finalMatches,
            overlappingGaps = overlappingGaps,
            createdAtMs = createdAtMs,
        )
    }
}

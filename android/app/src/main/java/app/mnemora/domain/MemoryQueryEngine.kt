package app.mnemora.domain

import java.time.ZoneId
import java.time.ZonedDateTime

data class ImageAnalysisResult(
    val uniqueImageId: String,
    val dominantColours: List<String>,
    val description: String,
    val uncertain: Boolean,
    val analyzedAtMs: Long,
    val ocrText: String = "",
    val labels: List<String> = emptyList(),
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
    val packageName: String? = null,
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
        previousAnswer: MemoryQueryAnswer? = null,
        notifications: List<CapturedNotificationRecord> = emptyList(),
    ): MemoryQueryAnswer {
        val trimmed = question.trim()
        val parsed = QuestionParser.parse(trimmed, now)
        val createdAtMs = now.toInstant().toEpochMilli()

        val overlappingGaps = if (parsed.startEpochMs != null && parsed.endEpochMs != null) {
            gaps.filter { it.startTimeMs <= parsed.endEpochMs && it.endTimeMs >= parsed.startEpochMs }
        } else {
            emptyList()
        }

        // "What am I doing now?" / "latest" / "last app": return the active or most recent activity.
        if (parsed.intent == QueryIntent.NOW_CONTEXT) {
            val activeSwitch = switches.maxByOrNull { it.startTimeMs }
            val latestItem = items.maxByOrNull { it.startTimeMs }
            val nowMatches = mutableListOf<QueryMatchItem>()
            if (latestItem != null) {
                nowMatches.add(
                    QueryMatchItem(
                        id = latestItem.id,
                        appLabel = latestItem.appLabel,
                        contentType = latestItem.contentType,
                        title = latestItem.title ?: latestItem.caption ?: latestItem.fileName ?: "${latestItem.appLabel} ${latestItem.contentType}",
                        accountOrChannel = latestItem.accountOrChannel,
                        startTimeMs = latestItem.startTimeMs,
                        timezoneId = latestItem.timezoneId,
                        urlOrDeepLink = latestItem.urlOrDeepLink,
                        linkOrigin = latestItem.linkOrigin,
                        encryptedSnapshotPath = latestItem.encryptedSnapshotPath,
                        description = latestItem.uniqueImageId?.let { analysesByImageId[it]?.description },
                        matchReason = "Most recent item",
                        packageName = latestItem.packageName,
                    )
                )
            }
            if (activeSwitch != null && (latestItem == null || activeSwitch.startTimeMs >= latestItem.startTimeMs)) {
                nowMatches.add(
                    0,
                    QueryMatchItem(
                        id = activeSwitch.id,
                        appLabel = activeSwitch.appLabel,
                        contentType = "app_switch",
                        title = if (activeSwitch.endTimeMs == null) {
                            "Currently in ${activeSwitch.appLabel}"
                        } else {
                            "Last opened ${activeSwitch.appLabel}"
                        },
                        accountOrChannel = activeSwitch.accountOrChat,
                        startTimeMs = activeSwitch.startTimeMs,
                        timezoneId = activeSwitch.timezoneId,
                        urlOrDeepLink = activeSwitch.urlOrDeepLink,
                        linkOrigin = activeSwitch.linkOrigin,
                        encryptedSnapshotPath = null,
                        description = null,
                        matchReason = if (activeSwitch.endTimeMs == null) "Active now" else "Most recent app",
                        packageName = activeSwitch.packageName,
                    )
                )
            }
            val summary = when {
                nowMatches.isEmpty() -> "Nothing has been recorded yet."
                activeSwitch != null && activeSwitch.endTimeMs == null ->
                    "You are currently in ${activeSwitch.appLabel} (since ${AppSwitchFormatter.formatClockTime(activeSwitch.startTimeMs, activeSwitch.timezoneId)})."
                else -> "Most recent activity: ${nowMatches.first().appLabel} at ${AppSwitchFormatter.formatClockTime(nowMatches.first().startTimeMs, nowMatches.first().timezoneId)}."
            }
            return MemoryQueryAnswer(
                id = "$idPrefix-$createdAtMs",
                question = trimmed,
                summary = summary,
                matches = nowMatches.distinctBy { it.id }.take(5),
                overlappingGaps = emptyList(),
                createdAtMs = createdAtMs,
            )
        }

        // Follow-up questions: "and after that?" / "before that?" reuse the previous answer's time & app.
        if (parsed.intent == QueryIntent.FOLLOW_UP_AFTER || parsed.intent == QueryIntent.FOLLOW_UP_BEFORE) {
            val anchor = Phase6Insights.followUpAnchor(previousAnswer)
            if (anchor == null) {
                return MemoryQueryAnswer(
                    id = "$idPrefix-$createdAtMs",
                    question = trimmed,
                    summary = "Ask a question first so I know which time and app to follow up from.",
                    matches = emptyList(),
                    overlappingGaps = emptyList(),
                    createdAtMs = createdAtMs,
                )
            }
            val (anchorMs, anchorApp) = anchor
            val isAfter = parsed.intent == QueryIntent.FOLLOW_UP_AFTER
            val orderedSwitches = switches.sortedBy { it.startTimeMs }
            val nextSwitch = if (isAfter) {
                orderedSwitches.firstOrNull { it.startTimeMs > anchorMs && !it.appLabel.equals(anchorApp, ignoreCase = true) }
                    ?: orderedSwitches.firstOrNull { it.startTimeMs > anchorMs }
            } else {
                orderedSwitches.lastOrNull { it.startTimeMs < anchorMs && !it.appLabel.equals(anchorApp, ignoreCase = true) }
                    ?: orderedSwitches.lastOrNull { it.startTimeMs < anchorMs }
            }
            val nextItem = if (isAfter) {
                items.filter { it.startTimeMs > anchorMs }.minByOrNull { it.startTimeMs }
            } else {
                items.filter { it.startTimeMs < anchorMs }.maxByOrNull { it.startTimeMs }
            }

            val followMatches = mutableListOf<QueryMatchItem>()
            if (nextSwitch != null) {
                val itemInSwitch = items.firstOrNull {
                    it.packageName == nextSwitch.packageName &&
                        it.startTimeMs >= nextSwitch.startTimeMs &&
                        (nextSwitch.endTimeMs == null || it.startTimeMs <= nextSwitch.endTimeMs)
                }
                followMatches.add(
                    QueryMatchItem(
                        id = nextSwitch.id,
                        appLabel = nextSwitch.appLabel,
                        contentType = itemInSwitch?.contentType ?: "app_switch",
                        title = itemInSwitch?.title ?: "Opened ${nextSwitch.appLabel}",
                        accountOrChannel = itemInSwitch?.accountOrChannel,
                        startTimeMs = nextSwitch.startTimeMs,
                        timezoneId = nextSwitch.timezoneId,
                        urlOrDeepLink = itemInSwitch?.urlOrDeepLink,
                        linkOrigin = itemInSwitch?.linkOrigin,
                        encryptedSnapshotPath = itemInSwitch?.encryptedSnapshotPath,
                        description = itemInSwitch?.uniqueImageId?.let { analysesByImageId[it]?.description },
                        matchReason = if (isAfter) "Next after $anchorApp" else "Just before $anchorApp",
                    )
                )
            } else if (nextItem != null) {
                followMatches.add(
                    QueryMatchItem(
                        id = nextItem.id,
                        appLabel = nextItem.appLabel,
                        contentType = nextItem.contentType,
                        title = nextItem.title ?: nextItem.caption ?: "${nextItem.appLabel} ${nextItem.contentType}",
                        accountOrChannel = nextItem.accountOrChannel,
                        startTimeMs = nextItem.startTimeMs,
                        timezoneId = nextItem.timezoneId,
                        urlOrDeepLink = nextItem.urlOrDeepLink,
                        linkOrigin = nextItem.linkOrigin,
                        encryptedSnapshotPath = nextItem.encryptedSnapshotPath,
                        description = nextItem.uniqueImageId?.let { analysesByImageId[it]?.description },
                        matchReason = if (isAfter) "Next item after $anchorApp" else "Previous item before $anchorApp",
                    )
                )
            }

            val dirWord = if (isAfter) "after" else "before"
            val summary = if (followMatches.isEmpty()) {
                "Nothing was recorded $dirWord $anchorApp (${AppSwitchFormatter.formatClockTime(anchorMs)})."
            } else {
                "Right $dirWord $anchorApp (${AppSwitchFormatter.formatClockTime(anchorMs)}): ${followMatches.first().appLabel}."
            }
            return MemoryQueryAnswer(
                id = "$idPrefix-$createdAtMs",
                question = trimmed,
                summary = summary,
                matches = followMatches,
                overlappingGaps = emptyList(),
                createdAtMs = createdAtMs,
            )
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

        val engagementFilter = EngagementMetricsRules.parseSearchFilter(trimmed)
        val hasEngagementFilter = engagementFilter.hasNumericOrSavedFilter()
        val wantsSavedOnly = parsed.requireSaved || engagementFilter.requireSaved
        val askedEngagementSort = when {
            Regex("""\bmost\s+(?:liked|likes)\b|\btop\s+likes?\b""").containsMatchIn(trimmed.lowercase()) -> "likes"
            Regex("""\bmost\s+(?:saved|saves?|bookmarked)\b|\btop\s+saved\b""").containsMatchIn(trimmed.lowercase()) -> "saved"
            Regex("""\bmost\s+(?:shared|shares?)\b|\btop\s+shares?\b""").containsMatchIn(trimmed.lowercase()) -> "shares"
            Regex("""\bmost\s+(?:commented|comments?)\b|\btop\s+comments?\b""").containsMatchIn(trimmed.lowercase()) -> "comments"
            Regex("""\bmost\s+(?:reposted|reposts?|retweeted)\b|\btop\s+reposts?\b""").containsMatchIn(trimmed.lowercase()) -> "reposts"
            Regex("""\bmost\s+(?:viewed|views?|watched)\b|\btop\s+views?\b""").containsMatchIn(trimmed.lowercase()) -> "views"
            else -> null
        }

        val effectiveKeywords = if (hasEngagementFilter) {
            val cleanedLower = EngagementMetricsRules.stripEngagementPhrases(trimmed).lowercase()
            val cleanedHasUrl = Regex("""(?:https?://|[a-z0-9-]+\.(?:com|org|net|io|ai|dev|app|in|co|tv|me|gg|cc|ws|to|google)(?:/|\b))""", RegexOption.IGNORE_CASE)
                .containsMatchIn(cleanedLower)
            val cleanedTokens = cleanedLower
                .replace(if (cleanedHasUrl) Regex("""[^a-z0-9@._:/?=&\s-]""") else Regex("""[^a-z0-9@\s]"""), " ")
                .split(Regex("""\s+"""))
                .filter { it.length >= 2 }
                .toSet()
            parsed.keywords.filter { it in cleanedTokens }
        } else {
            parsed.keywords
        }

        val scoredItems = items.mapNotNull { item ->
            if (parsed.startEpochMs != null && item.startTimeMs < parsed.startEpochMs) return@mapNotNull null
            if (parsed.endEpochMs != null && item.startTimeMs > parsed.endEpochMs) return@mapNotNull null
            if (parsed.apps.isNotEmpty() && parsed.apps.none { it.equals(item.appLabel, ignoreCase = true) }) {
                return@mapNotNull null
            }
            if (parsed.contentTypes.isNotEmpty() && parsed.contentTypes.none { it.equals(item.contentType, ignoreCase = true) }) {
                return@mapNotNull null
            }
            if (hasEngagementFilter && !engagementFilter.matches(item.engagement)) {
                return@mapNotNull null
            }
            if (wantsSavedOnly && item.engagement?.isSaved != true && item.engagement?.saved == null) {
                return@mapNotNull null
            }
            if (askedEngagementSort != null) {
                val hasMetric = when (askedEngagementSort) {
                    "likes" -> item.engagement?.likes != null
                    "saved" -> item.engagement?.saved != null || item.engagement?.isSaved == true
                    "shares" -> item.engagement?.shares != null
                    "comments" -> item.engagement?.comments != null
                    "reposts" -> item.engagement?.reposts != null
                    "views" -> item.engagement?.views != null
                    else -> true
                }
                if (!hasMetric) return@mapNotNull null
            }

            val analysis = item.uniqueImageId?.let { analysesByImageId[it] }
            val urlTokens = BrowserAndLinkRules.extractSearchTokensFromUrl(item.urlOrDeepLink)
            val searchable = buildString {
                append(item.appLabel).append(' ')
                append(item.contentType).append(' ')
                append(item.title.orEmpty()).append(' ')
                append(item.caption.orEmpty()).append(' ')
                append(item.accountOrChannel.orEmpty()).append(' ')
                append(item.searchWords.orEmpty()).append(' ')
                append(item.folder.orEmpty()).append(' ')
                append(item.fileName.orEmpty()).append(' ')
                append(item.urlOrDeepLink.orEmpty()).append(' ')
                append(urlTokens).append(' ')
                append(item.engagement?.toSearchableText().orEmpty()).append(' ')
                append(analysis?.description.orEmpty()).append(' ')
                append(analysis?.ocrText.orEmpty()).append(' ')
                append(analysis?.labels?.joinToString(" ").orEmpty()).append(' ')
                append(analysis?.dominantColours?.joinToString(" ").orEmpty())
            }.lowercase()

            val missingColour = parsed.colourWords.any { c -> !searchable.contains(c) }
            if (missingColour) return@mapNotNull null

            val directUrlMatch = effectiveKeywords.any { kw ->
                (kw.contains("://") || kw.contains('.') || kw.contains('/')) && searchable.contains(kw)
            }
            val semantic = if (effectiveKeywords.isNotEmpty() && !directUrlMatch) {
                val sc = LocalSemanticEngine.scoreDocument(effectiveKeywords, searchable)
                if (!sc.isMatch) return@mapNotNull null
                sc
            } else {
                null
            }

            val reasonParts = mutableListOf<String>()
            parsed.timeLabel?.let { reasonParts.add(it) }
            if (parsed.apps.isNotEmpty()) reasonParts.add(item.appLabel)
            if (directUrlMatch) reasonParts.add("exact link match")
            if ((hasEngagementFilter || wantsSavedOnly || askedEngagementSort != null) && item.engagement != null) {
                reasonParts.add(item.engagement.formatSummary())
            }
            if (parsed.colourWords.isNotEmpty()) reasonParts.add("colours: ${parsed.colourWords.joinToString(", ")}")
            if (semantic != null) {
                if (semantic.directMatches.isNotEmpty()) {
                    reasonParts.add("matched: ${semantic.directMatches.joinToString(", ")}")
                }
                if (semantic.conceptMatches.isNotEmpty()) {
                    reasonParts.add("related: ${semantic.conceptMatches.joinToString(", ")}")
                } else if (semantic.directMatches.isEmpty() && semantic.vectorSimilarity > 0.0) {
                    reasonParts.add("similar (${(semantic.vectorSimilarity * 100).toInt()}%)")
                }
            }
            if (reasonParts.isEmpty()) reasonParts.add("recorded ${item.contentType}")

            val match = QueryMatchItem(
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
                packageName = item.packageName,
            )
            val sortWeight = when (askedEngagementSort) {
                "likes" -> (item.engagement?.likes ?: 0L).toDouble()
                "saved" -> (item.engagement?.saved ?: if (item.engagement?.isSaved == true) 1L else 0L).toDouble()
                "shares" -> (item.engagement?.shares ?: 0L).toDouble()
                "comments" -> (item.engagement?.comments ?: 0L).toDouble()
                "reposts" -> (item.engagement?.reposts ?: 0L).toDouble()
                "views" -> (item.engagement?.views ?: 0L).toDouble()
                else -> if (directUrlMatch) 10.0 else (semantic?.score ?: 0.5)
            }
            sortWeight to match
        }
        val itemMatches = scoredItems
            .sortedWith(
                compareByDescending<Pair<Double, QueryMatchItem>> {
                    if (askedEngagementSort != null || effectiveKeywords.isNotEmpty()) it.first else 0.0
                }.thenByDescending { it.second.startTimeMs },
            )
            .map { it.second }

        val lowerQ = trimmed.lowercase()
        val asksNotification = lowerQ.contains("notification") || lowerQ.contains("alert") || lowerQ.contains("notified")
        val notifMatches = if (!hasEngagementFilter && askedEngagementSort == null && !wantsSavedOnly && notifications.isNotEmpty() && parsed.contentTypes.isEmpty() && parsed.colourWords.isEmpty()) {
            val notifKeywords = parsed.keywords.filterNot { it in setOf("notification", "notifications", "alert", "alerts", "notified") }
            notifications.mapNotNull { n ->
                if (parsed.startEpochMs != null && n.postedAtMs < parsed.startEpochMs) return@mapNotNull null
                if (parsed.endEpochMs != null && n.postedAtMs > parsed.endEpochMs) return@mapNotNull null
                if (parsed.apps.isNotEmpty() && parsed.apps.none { it.equals(n.appLabel, ignoreCase = true) }) {
                    return@mapNotNull null
                }
                val hay = buildString {
                    append(n.appLabel).append(' ')
                    append(n.title.orEmpty()).append(' ')
                    append(n.text.orEmpty()).append(' ')
                    append(n.conversationTitle.orEmpty()).append(' ')
                    append(n.messagesSummary.orEmpty())
                }.lowercase()
                val matchedKw = notifKeywords.filter { hay.contains(it) }
                if (notifKeywords.isNotEmpty() && matchedKw.isEmpty()) return@mapNotNull null
                if (!asksNotification && notifKeywords.isEmpty() && parsed.apps.isEmpty()) return@mapNotNull null
                QueryMatchItem(
                    id = n.id,
                    appLabel = n.appLabel,
                    contentType = "notification",
                    title = n.title ?: n.conversationTitle ?: "${n.appLabel} notification",
                    accountOrChannel = n.conversationTitle ?: n.channelId,
                    startTimeMs = n.postedAtMs,
                    timezoneId = n.timezoneId,
                    urlOrDeepLink = null,
                    linkOrigin = "not_captured",
                    encryptedSnapshotPath = null,
                    description = n.messagesSummary ?: n.text,
                    matchReason = buildList {
                        add("notification")
                        parsed.timeLabel?.let { add(it) }
                        if (matchedKw.isNotEmpty()) add("matched: ${matchedKw.joinToString(", ")}")
                    }.joinToString(" · "),
                    packageName = n.packageName,
                )
            }
        } else emptyList()

        val mergedMatches = if (askedEngagementSort != null) itemMatches else (itemMatches + notifMatches).sortedByDescending { it.startTimeMs }

        // If no screen items or notifications matched and query has no colour/keyword/content-type restriction, fall back to app switches.
        val combinedMatches = if (mergedMatches.isEmpty() &&
            !hasEngagementFilter &&
            !wantsSavedOnly &&
            askedEngagementSort == null &&
            parsed.colourWords.isEmpty() &&
            effectiveKeywords.isEmpty() &&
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
                    packageName = sw.packageName,
                )
            }
        } else {
            mergedMatches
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

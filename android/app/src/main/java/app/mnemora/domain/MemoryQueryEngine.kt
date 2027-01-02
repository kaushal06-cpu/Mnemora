package app.mnemora.domain

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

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
    val confidence: Double = 1.0,
    val highlightedSnippet: String? = null,
)

data class MemoryQueryAnswer(
    val id: String,
    val question: String,
    val summary: String,
    val matches: List<QueryMatchItem>,
    val overlappingGaps: List<CaptureGapRecord>,
    val createdAtMs: Long,
    val directAnswer: String? = null,
    val intentLabel: String? = null,
    val suggestedFollowUps: List<String> = emptyList(),
    val statsLine: String? = null,
)

/**
 * Deterministic, pure-JVM offline query engine answering questions strictly over real recorded data.
 *
 * Upgraded with:
 * - Exact quoted phrases ("..."), @account filters, exclusion words (without/-), direct-link filters
 * - Analytics intents: COUNT_SUMMARY, TIME_SPENT, TOP_APPS, TOP_CREATORS, BEFORE_APP, FIRST_ACTIVITY
 * - Precision field-weighted ranking (title > @account > exact URL/ID > phrase > OCR > concept > typo)
 * - Safe typo fallback strictly for words >= 5 chars (never invents short-word false positives)
 * - Direct crisp answer headline, confidence score, matching snippet excerpts, and smart follow-ups
 *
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

        // Helper for time/app switch filtering.
        fun filterSwitches(includeApps: Boolean = true): List<AppSwitchRecord> = switches.filter { sw ->
            (parsed.startEpochMs == null || sw.startTimeMs >= parsed.startEpochMs) &&
                (parsed.endEpochMs == null || sw.startTimeMs <= parsed.endEpochMs) &&
                (!includeApps || parsed.apps.isEmpty() || parsed.apps.any { it.equals(sw.appLabel, ignoreCase = true) })
        }

        // 1. "What am I doing now?" / "latest" / "last app"
        if (parsed.intent == QueryIntent.NOW_CONTEXT) {
            val activeSwitch = switches.maxByOrNull { it.startTimeMs }
            val latestItem = items.maxByOrNull { it.startTimeMs }
            val nowMatches = mutableListOf<QueryMatchItem>()
            if (latestItem != null) {
                nowMatches.add(
                    itemToMatch(
                        item = latestItem,
                        analysis = latestItem.uniqueImageId?.let { analysesByImageId[it] },
                        reason = "Most recent item",
                        confidence = 1.0,
                        snippet = null,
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
                        title = if (activeSwitch.endTimeMs == null) "Currently in ${activeSwitch.appLabel}" else "Last opened ${activeSwitch.appLabel}",
                        accountOrChannel = activeSwitch.accountOrChat,
                        startTimeMs = activeSwitch.startTimeMs,
                        timezoneId = activeSwitch.timezoneId,
                        urlOrDeepLink = activeSwitch.urlOrDeepLink,
                        linkOrigin = activeSwitch.linkOrigin,
                        encryptedSnapshotPath = null,
                        description = null,
                        matchReason = if (activeSwitch.endTimeMs == null) "Active now" else "Most recent app",
                        packageName = activeSwitch.packageName,
                        confidence = 1.0,
                    )
                )
            }
            val direct = when {
                nowMatches.isEmpty() -> "Nothing has been recorded yet."
                activeSwitch != null && activeSwitch.endTimeMs == null ->
                    "You are currently in ${activeSwitch.appLabel} since ${AppSwitchFormatter.formatClockTime(activeSwitch.startTimeMs, activeSwitch.timezoneId)}."
                else -> "Most recent: ${nowMatches.first().appLabel} at ${AppSwitchFormatter.formatClockTime(nowMatches.first().startTimeMs, nowMatches.first().timezoneId)}."
            }
            return MemoryQueryAnswer(
                id = "$idPrefix-$createdAtMs",
                question = trimmed,
                summary = direct,
                matches = nowMatches.distinctBy { it.id }.take(5),
                overlappingGaps = emptyList(),
                createdAtMs = createdAtMs,
                directAnswer = direct,
                intentLabel = "Live context",
                suggestedFollowUps = listOf("Before that?", "How long today?", "Top apps today"),
            )
        }

        // 2. Follow-up questions: "and after that?" / "before that?"
        if (parsed.intent == QueryIntent.FOLLOW_UP_AFTER || parsed.intent == QueryIntent.FOLLOW_UP_BEFORE) {
            val anchor = Phase6Insights.followUpAnchor(previousAnswer)
            if (anchor == null) {
                val msg = "Ask a question first so I know which time and app to follow up from."
                return MemoryQueryAnswer(
                    id = "$idPrefix-$createdAtMs",
                    question = trimmed,
                    summary = msg,
                    matches = emptyList(),
                    overlappingGaps = emptyList(),
                    createdAtMs = createdAtMs,
                    directAnswer = msg,
                    intentLabel = "Follow-up",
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
                        packageName = nextSwitch.packageName,
                        confidence = 1.0,
                    )
                )
            } else if (nextItem != null) {
                followMatches.add(
                    itemToMatch(
                        item = nextItem,
                        analysis = nextItem.uniqueImageId?.let { analysesByImageId[it] },
                        reason = if (isAfter) "Next item after $anchorApp" else "Previous item before $anchorApp",
                        confidence = 1.0,
                        snippet = null,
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
                directAnswer = summary,
                intentLabel = if (isAfter) "Next step" else "Previous step",
                suggestedFollowUps = if (followMatches.isNotEmpty()) {
                    listOf("And after that?", "Before that?", "How long on ${followMatches.first().appLabel} today?")
                } else emptyList(),
            )
        }

        // 3. Sequence intents: "What did I open after Telegram?" / "What did I open before YouTube?"
        if ((parsed.intent == QueryIntent.AFTER_APP && parsed.afterApp != null) ||
            (parsed.intent == QueryIntent.BEFORE_APP && parsed.beforeApp != null)
        ) {
            val isAfter = parsed.intent == QueryIntent.AFTER_APP
            val targetApp = (if (isAfter) parsed.afterApp else parsed.beforeApp)!!
            val ordered = filterSwitches(includeApps = false).sortedBy { it.startTimeMs }
            val found = mutableListOf<QueryMatchItem>()
            for (i in ordered.indices) {
                val cur = ordered[i]
                if (!cur.appLabel.equals(targetApp, ignoreCase = true)) continue
                val neighbor = if (isAfter) ordered.getOrNull(i + 1) else ordered.getOrNull(i - 1)
                if (neighbor == null) continue
                val linkedItem = items.firstOrNull {
                    it.packageName == neighbor.packageName &&
                        it.startTimeMs >= neighbor.startTimeMs &&
                        (neighbor.endTimeMs == null || it.startTimeMs <= neighbor.endTimeMs)
                }
                found.add(
                    QueryMatchItem(
                        id = neighbor.id,
                        appLabel = neighbor.appLabel,
                        contentType = linkedItem?.contentType ?: "app_switch",
                        title = linkedItem?.title ?: "Opened ${neighbor.appLabel}",
                        accountOrChannel = linkedItem?.accountOrChannel,
                        startTimeMs = neighbor.startTimeMs,
                        timezoneId = neighbor.timezoneId,
                        urlOrDeepLink = linkedItem?.urlOrDeepLink,
                        linkOrigin = linkedItem?.linkOrigin,
                        encryptedSnapshotPath = linkedItem?.encryptedSnapshotPath,
                        description = linkedItem?.uniqueImageId?.let { analysesByImageId[it]?.description },
                        matchReason = if (isAfter) "Opened right after $targetApp" else "Opened right before $targetApp",
                        packageName = neighbor.packageName,
                        confidence = 1.0,
                    )
                )
            }
            val orderedFound = if (parsed.sortOldestFirst) found else found.asReversed()
            val limit = parsed.topLimit ?: if (parsed.returnAll) orderedFound.size else 10
            val limited = orderedFound.take(limit)
            val dirWord = if (isAfter) "after" else "before"
            val summary = if (limited.isEmpty()) {
                "Nothing was recorded $dirWord $targetApp${parsed.timeLabel?.let { " ($it)" }.orEmpty()}."
            } else {
                "Found ${limited.size} app visit(s) $dirWord $targetApp${parsed.timeLabel?.let { " ($it)" }.orEmpty()}."
            }
            val direct = if (limited.isNotEmpty()) {
                "Most recent $dirWord $targetApp: ${limited.first().appLabel} at ${AppSwitchFormatter.formatClockTime(limited.first().startTimeMs, limited.first().timezoneId)}."
            } else summary
            return MemoryQueryAnswer(
                id = "$idPrefix-$createdAtMs",
                question = trimmed,
                summary = summary,
                matches = limited,
                overlappingGaps = overlappingGaps,
                createdAtMs = createdAtMs,
                directAnswer = direct,
                intentLabel = if (isAfter) "After $targetApp" else "Before $targetApp",
                suggestedFollowUps = listOf("And after that?", "Before that?", "How long on $targetApp today?"),
            )
        }

        // 4. First activity / earliest visit in time window
        if (parsed.intent == QueryIntent.FIRST_ACTIVITY) {
            val firstSw = filterSwitches().minByOrNull { it.startTimeMs }
            val firstItem = items.filter { it ->
                (parsed.startEpochMs == null || it.startTimeMs >= parsed.startEpochMs) &&
                    (parsed.endEpochMs == null || it.startTimeMs <= parsed.endEpochMs) &&
                    (parsed.apps.isEmpty() || parsed.apps.any { a -> a.equals(it.appLabel, ignoreCase = true) }) &&
                    (parsed.contentTypes.isEmpty() || parsed.contentTypes.any { t -> t.equals(it.contentType, ignoreCase = true) })
            }.minByOrNull { it.startTimeMs }
            val matches = buildList {
                if (firstSw != null) {
                    add(
                        QueryMatchItem(
                            id = firstSw.id,
                            appLabel = firstSw.appLabel,
                            contentType = "app_switch",
                            title = "First opened ${firstSw.appLabel}",
                            accountOrChannel = firstSw.accountOrChat,
                            startTimeMs = firstSw.startTimeMs,
                            timezoneId = firstSw.timezoneId,
                            urlOrDeepLink = firstSw.urlOrDeepLink,
                            linkOrigin = firstSw.linkOrigin,
                            encryptedSnapshotPath = null,
                            description = null,
                            matchReason = "Earliest visit${parsed.timeLabel?.let { " · $it" }.orEmpty()}",
                            packageName = firstSw.packageName,
                            confidence = 1.0,
                        )
                    )
                }
                if (firstItem != null) {
                    add(
                        itemToMatch(
                            item = firstItem,
                            analysis = firstItem.uniqueImageId?.let { analysesByImageId[it] },
                            reason = "Earliest item${parsed.timeLabel?.let { " · $it" }.orEmpty()}",
                            confidence = 1.0,
                            snippet = null,
                        )
                    )
                }
            }.sortedBy { it.startTimeMs }
            val direct = matches.firstOrNull()?.let {
                "First activity${parsed.timeLabel?.let { l -> " ($l)" }.orEmpty()}: ${it.appLabel} at ${AppSwitchFormatter.formatClockTime(it.startTimeMs, it.timezoneId)}."
            } ?: "No activity recorded${parsed.timeLabel?.let { " for $it" }.orEmpty()}."
            return MemoryQueryAnswer(
                id = "$idPrefix-$createdAtMs",
                question = trimmed,
                summary = direct,
                matches = matches,
                overlappingGaps = overlappingGaps,
                createdAtMs = createdAtMs,
                directAnswer = direct,
                intentLabel = "Earliest activity",
                suggestedFollowUps = listOf("And after that?", "Top apps today", "How long today?"),
            )
        }

        // 5. Time spent & Top apps analytics
        if (parsed.intent == QueryIntent.TIME_SPENT || parsed.intent == QueryIntent.TOP_APPS) {
            val filteredSw = filterSwitches()
            val totalMs = filteredSw.sumOf { (it.durationMs() ?: 0L).coerceIn(0L, 4 * 3_600_000L) }
            val grouped = filteredSw.groupBy { it.appLabel }
                .entries
                .map { (app, list) ->
                    val dur = list.sumOf { (it.durationMs() ?: 0L).coerceIn(0L, 4 * 3_600_000L) }
                    val latest = list.maxByOrNull { it.startTimeMs }!!
                    Triple(app, dur, list.size to latest)
                }
                .sortedWith(compareByDescending<Triple<String, Long, Pair<Int, AppSwitchRecord>>> { it.second }.thenByDescending { it.third.first })
            val limit = parsed.topLimit ?: 8
            val appMatches = grouped.take(limit).map { (app, dur, pair) ->
                val (visits, latest) = pair
                val pct = if (totalMs > 0L) ((dur * 100L) / totalMs).toInt() else 0
                QueryMatchItem(
                    id = "stat-${latest.id}",
                    appLabel = app,
                    contentType = "app_switch",
                    title = "$app — ${AppSwitchFormatter.formatDuration(dur)} ($visits visit${if (visits == 1) "" else "s"})",
                    accountOrChannel = null,
                    startTimeMs = latest.startTimeMs,
                    timezoneId = latest.timezoneId,
                    urlOrDeepLink = null,
                    linkOrigin = "not_captured",
                    encryptedSnapshotPath = null,
                    description = if (pct > 0) "$pct% of tracked time in this window." else null,
                    matchReason = "${AppSwitchFormatter.formatDuration(dur)} · $visits×",
                    packageName = latest.packageName,
                    confidence = 1.0,
                )
            }
            val windowSuffix = parsed.timeLabel?.let { " ($it)" }.orEmpty()
            val direct = when {
                filteredSw.isEmpty() -> "No app usage recorded$windowSuffix."
                parsed.apps.size == 1 ->
                    "You spent ${AppSwitchFormatter.formatDuration(totalMs)} on ${parsed.apps.first()} across ${filteredSw.size} visit(s)$windowSuffix."
                else -> {
                    val top = grouped.first()
                    "Total tracked: ${AppSwitchFormatter.formatDuration(totalMs)} across ${filteredSw.size} visits$windowSuffix. Top: ${top.first} (${AppSwitchFormatter.formatDuration(top.second)})."
                }
            }
            return MemoryQueryAnswer(
                id = "$idPrefix-$createdAtMs",
                question = trimmed,
                summary = direct,
                matches = appMatches,
                overlappingGaps = overlappingGaps,
                createdAtMs = createdAtMs,
                directAnswer = direct,
                intentLabel = if (parsed.intent == QueryIntent.TOP_APPS) "Top apps" else "Time spent",
                statsLine = "${grouped.size} app(s) · ${filteredSw.size} visit(s) · ${AppSwitchFormatter.formatDuration(totalMs)}",
                suggestedFollowUps = listOf("Top creators today", "Show saved items", "First app today"),
            )
        }

        // 6. Top creators / channels ranking
        if (parsed.intent == QueryIntent.TOP_CREATORS) {
            val filteredItems = items.filter { it ->
                (parsed.startEpochMs == null || it.startTimeMs >= parsed.startEpochMs) &&
                    (parsed.endEpochMs == null || it.startTimeMs <= parsed.endEpochMs) &&
                    (parsed.apps.isEmpty() || parsed.apps.any { a -> a.equals(it.appLabel, ignoreCase = true) }) &&
                    (parsed.contentTypes.isEmpty() || parsed.contentTypes.any { t -> t.equals(it.contentType, ignoreCase = true) })
            }
            val top = SmartInsightsEngine.topCreators(filteredItems, limit = parsed.topLimit ?: 8)
            val creatorMatches = top.map { c ->
                QueryMatchItem(
                    id = "cr-${c.latestItem.id}",
                    appLabel = c.appLabel,
                    contentType = c.latestItem.contentType,
                    title = "${c.accountLabel} (${c.itemCount} item${if (c.itemCount == 1) "" else "s"})",
                    accountOrChannel = c.accountLabel,
                    startTimeMs = c.latestItem.startTimeMs,
                    timezoneId = c.latestItem.timezoneId,
                    urlOrDeepLink = c.latestItem.urlOrDeepLink,
                    linkOrigin = c.latestItem.linkOrigin,
                    encryptedSnapshotPath = c.latestItem.encryptedSnapshotPath,
                    description = buildList {
                        if (c.savedCount > 0) add("${c.savedCount} saved")
                        if (c.totalLikes > 0L) add("${c.totalLikes} total likes")
                        if (c.contentTypes.isNotEmpty()) add(c.contentTypes.joinToString(", "))
                    }.joinToString(" · ").ifBlank { null },
                    matchReason = "${c.itemCount}× seen",
                    packageName = c.latestItem.packageName,
                    confidence = 1.0,
                )
            }
            val windowSuffix = parsed.timeLabel?.let { " ($it)" }.orEmpty()
            val direct = if (top.isEmpty()) {
                "No creator accounts captured yet$windowSuffix."
            } else {
                "Top creator$windowSuffix: ${top.first().accountLabel} on ${top.first().appLabel} (${top.first().itemCount} items)."
            }
            return MemoryQueryAnswer(
                id = "$idPrefix-$createdAtMs",
                question = trimmed,
                summary = direct,
                matches = creatorMatches,
                overlappingGaps = overlappingGaps,
                createdAtMs = createdAtMs,
                directAnswer = direct,
                intentLabel = "Top creators",
                suggestedFollowUps = top.firstOrNull()?.let {
                    listOf("Show items from ${it.accountLabel}", "Most liked posts across all apps", "Show saved items")
                } ?: listOf("Show saved items", "Top apps today"),
            )
        }

        // 7. Standard, Exact, Engagement, Count & Hybrid Semantic Retrieval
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

        data class ScoredCandidate(
            val score: Double,
            val confidence: Double,
            val item: ScreenItemRecord,
            val match: QueryMatchItem,
        )

        fun evaluateItems(allowTypoFallback: Boolean): List<ScoredCandidate> = items.mapNotNull { item ->
            if (parsed.startEpochMs != null && item.startTimeMs < parsed.startEpochMs) return@mapNotNull null
            if (parsed.endEpochMs != null && item.startTimeMs > parsed.endEpochMs) return@mapNotNull null
            if (parsed.apps.isNotEmpty() && parsed.apps.none { it.equals(item.appLabel, ignoreCase = true) }) {
                return@mapNotNull null
            }
            if (parsed.contentTypes.isNotEmpty() && parsed.contentTypes.none { it.equals(item.contentType, ignoreCase = true) }) {
                return@mapNotNull null
            }
            if (parsed.directLinksOnly && !BrowserAndLinkRules.isDirectContentUrl(item.urlOrDeepLink)) {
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
            val titleLower = item.title.orEmpty().lowercase()
            val captionLower = item.caption.orEmpty().lowercase()
            val accountLower = item.accountOrChannel.orEmpty().lowercase().removePrefix("@")
            val ocrLower = analysis?.ocrText.orEmpty().lowercase()

            val searchable = buildString {
                append(item.appLabel).append(' ')
                append(item.contentType).append(' ')
                append(titleLower).append(' ')
                append(captionLower).append(' ')
                append(item.accountOrChannel.orEmpty()).append(' ')
                append(item.searchWords.orEmpty()).append(' ')
                append(item.folder.orEmpty()).append(' ')
                append(item.fileName.orEmpty()).append(' ')
                append(item.urlOrDeepLink.orEmpty()).append(' ')
                append(urlTokens).append(' ')
                append(item.engagement?.toSearchableText().orEmpty()).append(' ')
                append(analysis?.description.orEmpty()).append(' ')
                append(ocrLower).append(' ')
                append(analysis?.labels?.joinToString(" ").orEmpty()).append(' ')
                append(analysis?.dominantColours?.joinToString(" ").orEmpty())
            }.lowercase()

            // Exclusions ("without X", "-X") strictly filter out matching records.
            if (parsed.excludedKeywords.any { ex -> searchable.contains(ex) }) {
                return@mapNotNull null
            }

            // Exact "quoted phrases" must all appear verbatim.
            val missingPhrase = parsed.exactPhrases.any { phrase -> !searchable.contains(phrase) }
            if (missingPhrase) return@mapNotNull null

            // Explicit @account filter must match accountOrChannel or searchable text.
            if (parsed.accounts.isNotEmpty()) {
                val acctHit = parsed.accounts.any { wanted ->
                    accountLower.contains(wanted) || searchable.contains("@$wanted") || searchable.contains(wanted)
                }
                if (!acctHit) return@mapNotNull null
            }

            val missingColour = parsed.colourWords.any { c -> !searchable.contains(c) }
            if (missingColour) return@mapNotNull null

            val directUrlMatch = effectiveKeywords.any { kw ->
                (kw.contains("://") || kw.contains('.') || kw.contains('/')) && searchable.contains(kw)
            }
            val semantic = if (effectiveKeywords.isNotEmpty() && !directUrlMatch) {
                val sc = LocalSemanticEngine.scoreDocument(effectiveKeywords, searchable)
                if (!sc.isMatch) {
                    if (allowTypoFallback && matchesFuzzyTypo(effectiveKeywords, searchable)) {
                        SemanticScore(0.45, emptyList(), listOf("typo match"), 0.45)
                    } else {
                        return@mapNotNull null
                    }
                } else sc
            } else {
                null
            }

            // Compute field-weighted precision boost & confidence.
            var fieldBoost = 0.0
            if (parsed.exactPhrases.isNotEmpty()) fieldBoost += 0.4
            if (parsed.accounts.isNotEmpty() && parsed.accounts.any { accountLower == it || accountLower.contains(it) }) fieldBoost += 0.35
            if (directUrlMatch) fieldBoost += 10.0
            val titleHitCount = effectiveKeywords.count { titleLower.contains(it) }
            if (effectiveKeywords.isNotEmpty() && titleHitCount == effectiveKeywords.size) fieldBoost += 0.45
            else if (titleHitCount > 0) fieldBoost += 0.2 * titleHitCount

            val confidence = when {
                directUrlMatch -> 1.0
                parsed.exactPhrases.isNotEmpty() && effectiveKeywords.isEmpty() -> 0.99
                effectiveKeywords.isNotEmpty() && titleHitCount == effectiveKeywords.size -> 0.96
                semantic != null && semantic.directMatches.size == effectiveKeywords.size -> 0.92
                semantic != null && semantic.directMatches.isNotEmpty() -> (0.70 + 0.22 * semantic.score).coerceIn(0.60, 0.92)
                semantic != null && semantic.conceptMatches.contains("typo match") -> 0.58
                semantic != null -> semantic.score.coerceIn(0.45, 0.85)
                else -> 0.95
            }

            val snippet = extractSnippet(
                queryTerms = parsed.exactPhrases + effectiveKeywords,
                sources = listOf(item.caption, analysis?.ocrText, analysis?.description),
            )

            val reasonParts = mutableListOf<String>()
            parsed.timeLabel?.let { reasonParts.add(it) }
            if (parsed.apps.isNotEmpty()) reasonParts.add(item.appLabel)
            if (directUrlMatch) reasonParts.add("exact link match")
            if (parsed.exactPhrases.isNotEmpty()) reasonParts.add("exact phrase")
            if (parsed.accounts.isNotEmpty()) reasonParts.add("@${parsed.accounts.first()}")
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

            val match = itemToMatch(
                item = item,
                analysis = analysis,
                reason = reasonParts.joinToString(" · "),
                confidence = confidence,
                snippet = snippet,
            )
            val sortWeight = when (askedEngagementSort) {
                "likes" -> (item.engagement?.likes ?: 0L).toDouble()
                "saved" -> (item.engagement?.saved ?: if (item.engagement?.isSaved == true) 1L else 0L).toDouble()
                "shares" -> (item.engagement?.shares ?: 0L).toDouble()
                "comments" -> (item.engagement?.comments ?: 0L).toDouble()
                "reposts" -> (item.engagement?.reposts ?: 0L).toDouble()
                "views" -> (item.engagement?.views ?: 0L).toDouble()
                else -> (semantic?.score ?: 0.5) + fieldBoost
            }
            ScoredCandidate(sortWeight, confidence, item, match)
        }

        val primaryScored = evaluateItems(allowTypoFallback = false)
        val usedTypoFallback = primaryScored.isEmpty() && effectiveKeywords.any { it.length >= 5 }
        val scoredItems = if (usedTypoFallback) evaluateItems(allowTypoFallback = true) else primaryScored

        val itemMatches = scoredItems
            .sortedWith(
                if (parsed.sortOldestFirst && askedEngagementSort == null) {
                    compareBy<ScoredCandidate> { it.item.startTimeMs }
                } else {
                    compareByDescending<ScoredCandidate> {
                        if (askedEngagementSort != null || effectiveKeywords.isNotEmpty() || parsed.exactPhrases.isNotEmpty() || parsed.accounts.isNotEmpty()) it.score else 0.0
                    }.thenByDescending { it.item.startTimeMs }
                },
            )
            .map { it.match }

        // Notifications search (excluded on engagement/saved/link/account-only item queries)
        val lowerQ = trimmed.lowercase()
        val asksNotification = lowerQ.contains("notification") || lowerQ.contains("alert") || lowerQ.contains("notified")
        val notifMatches = if (
            !hasEngagementFilter &&
            askedEngagementSort == null &&
            !wantsSavedOnly &&
            !parsed.directLinksOnly &&
            notifications.isNotEmpty() &&
            parsed.contentTypes.isEmpty() &&
            parsed.colourWords.isEmpty()
        ) {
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
                if (parsed.excludedKeywords.any { hay.contains(it) }) return@mapNotNull null
                if (parsed.exactPhrases.any { !hay.contains(it) }) return@mapNotNull null
                if (parsed.accounts.isNotEmpty() && parsed.accounts.none { hay.contains(it) }) return@mapNotNull null
                val matchedKw = notifKeywords.filter { hay.contains(it) }
                if (notifKeywords.isNotEmpty() && matchedKw.isEmpty()) return@mapNotNull null
                if (!asksNotification && notifKeywords.isEmpty() && parsed.apps.isEmpty() && parsed.exactPhrases.isEmpty()) return@mapNotNull null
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
                    confidence = if (parsed.exactPhrases.isNotEmpty() || matchedKw.size == notifKeywords.size) 0.95 else 0.78,
                    highlightedSnippet = extractSnippet(parsed.exactPhrases + notifKeywords, listOf(n.messagesSummary, n.text)),
                )
            }
        } else emptyList()

        val mergedMatches = if (askedEngagementSort != null) {
            itemMatches
        } else if (parsed.sortOldestFirst) {
            (itemMatches + notifMatches).sortedBy { it.startTimeMs }
        } else if (effectiveKeywords.isNotEmpty() || parsed.exactPhrases.isNotEmpty()) {
            (itemMatches + notifMatches).sortedWith(compareByDescending<QueryMatchItem> { it.confidence }.thenByDescending { it.startTimeMs })
        } else {
            (itemMatches + notifMatches).sortedByDescending { it.startTimeMs }
        }

        // Fall back to app switches when there are no content/keyword/engagement restrictions.
        val combinedMatches = if (
            mergedMatches.isEmpty() &&
            !hasEngagementFilter &&
            !wantsSavedOnly &&
            !parsed.directLinksOnly &&
            askedEngagementSort == null &&
            parsed.colourWords.isEmpty() &&
            effectiveKeywords.isEmpty() &&
            parsed.exactPhrases.isEmpty() &&
            parsed.accounts.isEmpty() &&
            parsed.contentTypes.isEmpty()
        ) {
            filterSwitches().sortedWith(
                if (parsed.sortOldestFirst) compareBy { it.startTimeMs } else compareByDescending { it.startTimeMs },
            ).map { sw ->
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
                    confidence = 1.0,
                )
            }
        } else {
            mergedMatches
        }

        val limit = parsed.topLimit ?: if (parsed.returnAll) combinedMatches.size else 15
        val finalMatches = combinedMatches.take(limit)

        val directLinksCount = combinedMatches.count { BrowserAndLinkRules.isDirectContentUrl(it.urlOrDeepLink) }
        val savedCount = scoredItems.count { it.item.engagement?.isSaved == true || it.item.engagement?.saved != null }
        val statsLine = if (combinedMatches.isNotEmpty()) {
            buildList {
                add("${combinedMatches.size} match${if (combinedMatches.size == 1) "" else "es"}")
                if (directLinksCount > 0) add("$directLinksCount exact link${if (directLinksCount == 1) "" else "s"}")
                if (savedCount > 0) add("$savedCount saved")
                if (usedTypoFallback) add("fuzzy spelling match")
            }.joinToString(" · ")
        } else null

        val directAnswer = when {
            parsed.intent == QueryIntent.COUNT_SUMMARY -> {
                val windowSuffix = parsed.timeLabel?.let { " ($it)" }.orEmpty()
                val appSuffix = if (parsed.apps.isNotEmpty()) " on ${parsed.apps.joinToString(", ")}" else ""
                "Exact count: ${combinedMatches.size} matching record(s)$appSuffix$windowSuffix."
            }
            finalMatches.isEmpty() -> null
            askedEngagementSort != null -> {
                val top = finalMatches.first()
                "Top by $askedEngagementSort: ${top.title} (${top.appLabel})."
            }
            finalMatches.size == 1 -> {
                val only = finalMatches.first()
                "Exact match: ${only.title} on ${only.appLabel} (${AppSwitchFormatter.formatClockTime(only.startTimeMs, only.timezoneId)})."
            }
            else -> null
        }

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
                if (!parsed.returnAll && parsed.topLimit == null && combinedMatches.size > finalMatches.size) {
                    append(" (showing top ${finalMatches.size} of ${combinedMatches.size} — add \"all\" to list every match)")
                }
                parsed.timeLabel?.let { append(" for $it") }
                if (usedTypoFallback) append(" (including close spelling match)")
                append('.')
                if (overlappingGaps.isNotEmpty()) {
                    append(" ${overlappingGaps.size} capture gap(s) overlapped this range.")
                }
            }
        }

        val intentLabel = when {
            parsed.intent == QueryIntent.COUNT_SUMMARY -> "Exact count"
            askedEngagementSort != null -> "Ranked by $askedEngagementSort"
            parsed.directLinksOnly -> "Exact links"
            parsed.exactPhrases.isNotEmpty() -> "Exact phrase"
            parsed.accounts.isNotEmpty() -> "Account filter"
            wantsSavedOnly -> "Saved items"
            asksNotification -> "Notifications"
            parsed.intent == QueryIntent.SEARCH_HISTORY -> "Search history"
            usedTypoFallback -> "Close spelling"
            else -> null
        }

        val followUps = buildList {
            finalMatches.firstOrNull()?.let { top ->
                add("And after that?")
                add("Before that?")
                if (!top.accountOrChannel.isNullOrBlank() && parsed.accounts.isEmpty()) {
                    val cleanHandle = if (top.accountOrChannel.startsWith("@")) top.accountOrChannel else "@${top.accountOrChannel.replace(" ", "")}"
                    if (cleanHandle.length in 3..32 && !cleanHandle.contains('\n')) {
                        add("Show items from $cleanHandle")
                    }
                }
            }
            if (combinedMatches.size > finalMatches.size && !parsed.returnAll) {
                add("all $trimmed")
            }
            if (finalMatches.isEmpty() && parsed.timeLabel != null) {
                add("Top apps ${parsed.timeLabel.lowercase()}")
            }
        }.distinct().take(3)

        return MemoryQueryAnswer(
            id = "$idPrefix-$createdAtMs",
            question = trimmed,
            summary = summary,
            matches = finalMatches,
            overlappingGaps = overlappingGaps,
            createdAtMs = createdAtMs,
            directAnswer = directAnswer,
            intentLabel = intentLabel,
            suggestedFollowUps = followUps,
            statsLine = statsLine,
        )
    }

    private fun itemToMatch(
        item: ScreenItemRecord,
        analysis: ImageAnalysisResult?,
        reason: String,
        confidence: Double,
        snippet: String?,
    ): QueryMatchItem = QueryMatchItem(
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
        matchReason = reason,
        packageName = item.packageName,
        confidence = confidence,
        highlightedSnippet = snippet,
    )

    private fun extractSnippet(queryTerms: List<String>, sources: List<String?>): String? {
        val cleanTerms = queryTerms.map { it.trim().lowercase() }.filter { it.length >= 2 }
        if (cleanTerms.isEmpty()) return null
        for (src in sources) {
            val clean = src?.replace('\n', ' ')?.trim()?.takeIf { it.isNotBlank() } ?: continue
            val lower = clean.lowercase()
            val hitTerm = cleanTerms.firstOrNull { lower.contains(it) } ?: continue
            val idx = lower.indexOf(hitTerm)
            val start = (idx - 35).coerceAtLeast(0)
            val end = (idx + hitTerm.length + 75).coerceAtMost(clean.length)
            val prefix = if (start > 0) "…" else ""
            val suffix = if (end < clean.length) "…" else ""
            return "$prefix${clean.substring(start, end).trim()}$suffix"
        }
        return null
    }

    /** Tight typo tolerance strictly for keywords >= 5 chars (edit distance 1, or 2 for >= 8 chars). */
    private fun matchesFuzzyTypo(keywords: List<String>, searchableLower: String): Boolean {
        val docTokens = searchableLower
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 4 }
            .distinct()
        if (docTokens.isEmpty()) return false
        return keywords.all { kw ->
            if (searchableLower.contains(kw)) return@all true
            if (kw.length < 5) return@all false
            val maxDist = if (kw.length >= 8) 2 else 1
            docTokens.any { dt ->
                abs(dt.length - kw.length) <= maxDist && levenshtein(kw, dt, maxDist) <= maxDist
            }
        }
    }

    private fun levenshtein(a: String, b: String, limit: Int): Int {
        if (a == b) return 0
        if (abs(a.length - b.length) > limit) return limit + 1
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var rowMin = cur[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (cur[j] < rowMin) rowMin = cur[j]
            }
            if (rowMin > limit) return limit + 1
            System.arraycopy(cur, 0, prev, 0, prev.size)
        }
        return prev[b.length]
    }
}

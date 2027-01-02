package app.mnemora.domain

import java.text.NumberFormat
import java.util.Locale

/**
 * Exact engagement counts captured from visible screen text / accessibility labels / sibling pairs
 * (YouTube, Instagram, Facebook, LinkedIn, X, Reddit, Threads, TikTok, Pinterest, etc.).
 * Stores both the parsed numeric value (for exact count search) and raw text (e.g. "12.5K").
 */
data class EngagementMetrics(
    val likes: Long? = null,
    val likesRaw: String? = null,
    val comments: Long? = null,
    val commentsRaw: String? = null,
    val shares: Long? = null,
    val sharesRaw: String? = null,
    val reposts: Long? = null,
    val repostsRaw: String? = null,
    val views: Long? = null,
    val viewsRaw: String? = null,
    val saved: Long? = null,
    val savedRaw: String? = null,
    val isSaved: Boolean = false,
) {
    fun isEmpty(): Boolean =
        views == null && likes == null && shares == null && comments == null &&
            reposts == null && saved == null && !isSaved

    fun metricCount(): Int =
        listOf(views, likes, shares, comments, reposts, saved).count { it != null }

    fun formatSummary(): String = listOfNotNull(
        formatOne(views, viewsRaw, "view", "views"),
        formatOne(likes, likesRaw, "like", "likes"),
        formatOne(shares, sharesRaw, "share", "shares"),
        formatOne(comments, commentsRaw, "comment", "comments"),
        formatOne(reposts, repostsRaw, "repost", "reposts"),
        formatOne(saved, savedRaw, "save", "saved") ?: if (isSaved) "Saved" else null,
    ).joinToString(" · ")

    fun toSearchableText(): String = buildString {
        if (views != null) {
            append(views).append(" views view ").append(formatComma(views)).append(" views ")
            viewsRaw?.let { append(it.lowercase(Locale.US)).append(" views ") }
        }
        if (likes != null) {
            append(likes).append(" likes like ").append(formatComma(likes)).append(" likes ")
            likesRaw?.let { append(it.lowercase(Locale.US)).append(" likes ") }
        }
        if (shares != null) {
            append(shares).append(" shares share ").append(formatComma(shares)).append(" shares ")
            sharesRaw?.let { append(it.lowercase(Locale.US)).append(" shares ") }
        }
        if (comments != null) {
            append(comments).append(" comments comment ").append(formatComma(comments)).append(" comments ")
            commentsRaw?.let { append(it.lowercase(Locale.US)).append(" comments ") }
        }
        if (reposts != null) {
            append(reposts).append(" reposts repost ").append(formatComma(reposts)).append(" reposts ")
            repostsRaw?.let { append(it.lowercase(Locale.US)).append(" reposts ") }
        }
        if (saved != null) {
            append(saved).append(" saved saves save bookmark bookmarked ").append(formatComma(saved)).append(" saved ")
            savedRaw?.let { append(it.lowercase(Locale.US)).append(" saved ") }
        } else if (isSaved) {
            append("saved bookmark bookmarked ")
        }
    }.trim()

    fun mergeWith(other: EngagementMetrics?): EngagementMetrics {
        if (other == null || other.isEmpty()) return this
        return EngagementMetrics(
            likes = other.likes ?: likes,
            likesRaw = other.likesRaw ?: likesRaw,
            comments = other.comments ?: comments,
            commentsRaw = other.commentsRaw ?: commentsRaw,
            shares = other.shares ?: shares,
            sharesRaw = other.sharesRaw ?: sharesRaw,
            reposts = other.reposts ?: reposts,
            repostsRaw = other.repostsRaw ?: repostsRaw,
            views = other.views ?: views,
            viewsRaw = other.viewsRaw ?: viewsRaw,
            saved = other.saved ?: saved,
            savedRaw = other.savedRaw ?: savedRaw,
            isSaved = other.isSaved || isSaved,
        )
    }

    fun isViewsApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(viewsRaw)
    fun isLikesApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(likesRaw)
    fun isCommentsApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(commentsRaw)
    fun isSharesApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(sharesRaw)
    fun isRepostsApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(repostsRaw)
    fun isSavedApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(savedRaw)

    fun hasAnyApproximate(): Boolean =
        isViewsApproximate() || isLikesApproximate() || isCommentsApproximate() ||
            isSharesApproximate() || isRepostsApproximate() || isSavedApproximate()

    private fun formatOne(count: Long?, raw: String?, singular: String, plural: String): String? {
        if (count == null && raw.isNullOrBlank()) return null
        val display = raw?.trim()?.takeIf { it.isNotBlank() } ?: formatComma(count ?: return null)
        val unit = if (count == 1L) singular else plural
        val prefix = if (EngagementMetricsRules.isAbbreviatedRaw(raw)) "≈" else ""
        return "$prefix$display $unit"
    }

    private fun formatComma(value: Long): String =
        NumberFormat.getIntegerInstance(Locale.US).format(value)
}

/**
 * Structured engagement filters parsed from a user search query.
 */
data class EngagementSearchFilter(
    val likes: Long? = null,
    val likesRaw: String? = null,
    val comments: Long? = null,
    val commentsRaw: String? = null,
    val shares: Long? = null,
    val sharesRaw: String? = null,
    val reposts: Long? = null,
    val repostsRaw: String? = null,
    val rawTokens: List<String> = emptyList(),
    val views: Long? = null,
    val viewsRaw: String? = null,
    val saved: Long? = null,
    val savedRaw: String? = null,
    val requireSaved: Boolean = false,
) {
    fun isEmpty(): Boolean =
        views == null && likes == null && comments == null && shares == null &&
            reposts == null && saved == null && !requireSaved && rawTokens.isEmpty()

    fun hasNumericOrSavedFilter(): Boolean =
        views != null || likes != null || comments != null || shares != null ||
            reposts != null || saved != null || requireSaved

    fun matches(metrics: EngagementMetrics?): Boolean {
        if (isEmpty()) return true
        if (metrics == null || metrics.isEmpty()) return false
        if (requireSaved && !metrics.isSaved && metrics.saved == null) return false
        if (views != null && !countMatches(metrics.views, metrics.viewsRaw, views, viewsRaw)) return false
        if (likes != null && !countMatches(metrics.likes, metrics.likesRaw, likes, likesRaw)) return false
        if (comments != null && !countMatches(metrics.comments, metrics.commentsRaw, comments, commentsRaw)) return false
        if (shares != null && !countMatches(metrics.shares, metrics.sharesRaw, shares, sharesRaw)) return false
        if (reposts != null && !countMatches(metrics.reposts, metrics.repostsRaw, reposts, repostsRaw)) return false
        if (saved != null && !countMatches(metrics.saved, metrics.savedRaw, saved, savedRaw)) return false
        return true
    }

    private fun countMatches(
        actual: Long?,
        actualRaw: String?,
        target: Long,
        targetRaw: String?,
    ): Boolean {
        if (actual == null) return false
        if (actual != target) return false
        val actualApprox = EngagementMetricsRules.isAbbreviatedRaw(actualRaw)
        val targetApprox = EngagementMetricsRules.isAbbreviatedRaw(targetRaw)
        if (actualApprox && !targetApprox) return false
        return true
    }
}

/**
 * Pure-JVM extractor and exact matcher for likes, comments, shares, and reposts across all apps.
 * Handles inline text, newline-separated accessibility labels, view-ID-tagged bare counters,
 * AND adjacent sibling pairs (e.g. ["Like", "12.5K"] or ["342", "comments"]).
 */
object EngagementMetricsRules {
    private const val NUM_TOKEN = """(\d{1,3}(?:,\d{2,3})+|\d+(?:\.\d+)?)\s*(lakhs?|lacs?|crores?|cr|[kKmMbB])?\b"""
    private val bareCountRegex = Regex("""^\s*$NUM_TOKEN\s*$""", RegexOption.IGNORE_CASE)
    private val indianOrCompactSuffixRegex = Regex("""(lakhs?|lacs?|crores?|cr|[kKmMbB])$""", RegexOption.IGNORE_CASE)

    private val viewsPatterns = listOf(
        Regex("""(?:view|play)\s+(?:count|number)\s*(?:is|:)?\s*$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:views?|plays?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:views?|plays?)\s*[,:\n-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val likesPatterns = listOf(
        Regex("""along\s+with\s+$NUM_TOKEN\s+other\s+people""", RegexOption.IGNORE_CASE),
        Regex("""liked\s+by\s+.+?\s+and\s+$NUM_TOKEN\s+others?""", RegexOption.IGNORE_CASE),
        Regex("""like\s+(?:count|number)\s*(?:is|:)?\s*$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:likes?|reactions?|upvotes?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:likes?|liked|reactions?|upvotes?)\s*[,:\n-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val commentsPatterns = listOf(
        Regex("""view\s+all\s+$NUM_TOKEN\s+comments?""", RegexOption.IGNORE_CASE),
        Regex("""view\s+$NUM_TOKEN\s+comments?""", RegexOption.IGNORE_CASE),
        Regex("""comment\s+(?:count|number)\s*(?:is|:)?\s*$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:comments?|replies)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:comments?|comment|replies|reply)\s*[,:\n-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val sharesPatterns = listOf(
        Regex("""(?:share|send)\s+(?:count|number)\s*(?:is|:)?\s*$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:shares?|sends?|forwards?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:shares?|share|sends?|send|forwards?)\s*[,:\n-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val repostsPatterns = listOf(
        Regex("""(?:repost|reshare|retweet)\s+(?:count|number)\s*(?:is|:)?\s*$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:reposts?|retweets?|reshares?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:reposts?|repost|retweets?|retweet|reshares?|reshare)\s*[,:\n-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val savedPatterns = listOf(
        Regex("""(?:save|saved|bookmark|bookmarks|favorite|favorites|favourite|favourites)\s+(?:count|number)\s*(?:is|:)?\s*$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:saves?|saved|bookmarks?|favorites?|favourites?|collections?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:saves?|saved|bookmarks?|bookmarked|favorites?|favourites?)\s*[,:\n-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val savedStateIndicators = setOf(
        "remove from saved", "remove bookmark", "unsave", "unbookmark",
        "added to saved", "added to bookmarks", "added to favorites",
        "added to favourites", "saved to collection", "in your saved",
        "bookmarked", "saved post", "saved reel", "saved video", "saved pin",
        "remove from favorites", "remove from favourites",
    )

    private val viewLabelKeywords = setOf("view", "views", "view count", "play", "plays", "play count")
    private val likeLabelKeywords = setOf("like", "likes", "liked", "like button", "like this video", "like this reel", "like this post", "reaction", "reactions", "upvote", "upvotes")
    private val commentLabelKeywords = setOf("comment", "comments", "comment button", "view comments", "reply", "replies")
    private val shareLabelKeywords = setOf("share", "shares", "share button", "send", "sends", "forward", "forwards")
    private val repostLabelKeywords = setOf("repost", "reposts", "repost button", "reshare", "reshares", "retweet", "retweets")
    private val saveLabelKeywords = setOf("save", "saves", "saved", "save button", "bookmark", "bookmarks", "bookmark button", "favorite", "favorites", "favourite", "favourites")

    private val noiseLineRegex = Regex(
        """^(?:view\s+all\s+[\d.,kKmMbB]+\s+comments?|liked\s+by\s+.+|like\s+this\s+video\s+along\s+with\s+.+|comment,?\s+[\d.,kKmMbB]+\s+comments?|share,?\s+[\d.,kKmMbB]+\s+shares?|repost,?\s+[\d.,kKmMbB]+\s+reposts?|[\d.,kKmMbB]+(?:\s*(?:lakhs?|lacs?|crores?|cr))?\s*(?:likes?|comments?|replies|shares?|sends?|reposts?|retweets?|reshares?|reactions?|upvotes?|views?|plays?)|double\s+tap\s+to\s+play|video\s+player|tap\s+to\s+unmute|tap\s+to\s+pause|audio\s+is\s+muted|go\s+to\s+channel|show\s+transcript|more\s+actions|click\s+here\s+to\s+get\s+older\s+messages|messages\s+and\s+calls\s+are\s+end-to-end\s+encrypted|you\s+reacted.*|read\s+more|copy\s+link)$""",
        RegexOption.IGNORE_CASE,
    )

    fun isEngagementOrUiNoise(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return true
        return noiseLineRegex.matches(trimmed)
    }

    fun parseCount(numberPart: String, suffixPart: String?): Long? {
        val normalized = numberPart.replace(",", "").trim()
        val base = normalized.toDoubleOrNull() ?: return null
        if (base < 0.0 || !base.isFinite()) return null
        val mult = when (suffixPart?.trim()?.uppercase(Locale.US)) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            "LAKH", "LAKHS", "LAC", "LACS" -> 100_000.0
            "CRORE", "CRORES", "CR" -> 10_000_000.0
            null, "" -> 1.0
            else -> return null
        }
        return kotlin.math.round(base * mult).toLong().takeIf { it >= 0L }
    }

    fun extractBareCount(rawText: String?): Pair<Long, String>? {
        val text = rawText?.trim()?.takeIf { it.isNotEmpty() && it.length <= 28 } ?: return null
        val m = bareCountRegex.matchEntire(text) ?: return null
        val num = m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
        val suf = m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
        val parsed = parseCount(num, suf) ?: return null
        val rawFormatted = formatRawCount(num, suf)
        return parsed to rawFormatted
    }

    private fun formatRawCount(num: String, suf: String?): String {
        if (suf.isNullOrBlank()) return num
        return when (val upper = suf.trim().uppercase(Locale.US)) {
            "K", "M", "B" -> "$num$upper"
            else -> "$num ${suf.trim().lowercase(Locale.US)}"
        }
    }

    fun extractFromLines(lines: List<String>): EngagementMetrics {
        var views: Pair<Long, String>? = null
        var likes: Pair<Long, String>? = null
        var comments: Pair<Long, String>? = null
        var shares: Pair<Long, String>? = null
        var reposts: Pair<Long, String>? = null
        var saved: Pair<Long, String>? = null
        var isSaved = false

        val expanded = lines.flatMap { raw ->
            val trimmed = raw.trim()
            if (trimmed.contains('\n')) listOf(trimmed) + trimmed.lines() else listOf(trimmed)
        }

        for (raw in expanded) {
            val text = raw.trim().replace('\n', ' ')
            if (text.isEmpty() || text.length > 260) continue
            val lower = text.lowercase(Locale.US)
            if (!isSaved && (lower == "saved" || savedStateIndicators.any { lower.contains(it) })) {
                isSaved = true
            }
            val parsed = extractNonOverlappingMetrics(text)
            if (views == null) views = parsed["views"]?.second
            if (likes == null) likes = parsed["likes"]?.second
            if (comments == null) comments = parsed["comments"]?.second
            if (shares == null) shares = parsed["shares"]?.second
            if (reposts == null) reposts = parsed["reposts"]?.second
            if (saved == null) saved = parsed["saved"]?.second
            if (views != null && likes != null && comments != null && shares != null && reposts != null && saved != null && isSaved) break
        }

        return EngagementMetrics(
            likes = likes?.first,
            likesRaw = likes?.second,
            comments = comments?.first,
            commentsRaw = comments?.second,
            shares = shares?.first,
            sharesRaw = shares?.second,
            reposts = reposts?.first,
            repostsRaw = reposts?.second,
            views = views?.first,
            viewsRaw = views?.second,
            saved = saved?.first,
            savedRaw = saved?.second,
            isSaved = isSaved || (saved != null && saved.first > 0L),
        )
    }

    /**
     * Extracts engagement metrics from tree-ordered UI lines where a button label and its counter
     * appear in adjacent sibling/child nodes (e.g. ["Like", "12.5K"] or ["342", "Comments"]).
     */
    fun extractFromOrderedPairs(orderedLines: List<String>): EngagementMetrics {
        var views: Pair<Long, String>? = null
        var likes: Pair<Long, String>? = null
        var comments: Pair<Long, String>? = null
        var shares: Pair<Long, String>? = null
        var reposts: Pair<Long, String>? = null
        var saved: Pair<Long, String>? = null

        val cleaned = orderedLines
            .flatMap { it.lines() }
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= 120 }

        val usedCountIndices = mutableSetOf<Int>()
        for (i in cleaned.indices) {
            val cur = cleaned[i]
            val curLower = cur.lowercase(Locale.US).trimEnd(':', ',', '.')
            val kind = classifyMetricKeyword(curLower) ?: continue

            var matchedIdx: Int? = null
            var matchedCount: Pair<Long, String>? = null

            // 1. Direct next sibling: ["Like", "12.5K"]
            val nextIdx = i + 1
            if (nextIdx < cleaned.size && nextIdx !in usedCountIndices) {
                extractBareCount(cleaned[nextIdx])?.let {
                    matchedIdx = nextIdx
                    matchedCount = it
                }
            }
            // 2. Next sibling past a tiny connector label: ["Comment", "icon", "512"]
            if (matchedCount == null) {
                val mid = cleaned.getOrNull(i + 1)?.lowercase(Locale.US)?.trim().orEmpty()
                val isConnector = mid.isEmpty() || mid in setOf("button", "icon", "count", "number", "tab", "item")
                val next2Idx = i + 2
                if (isConnector && next2Idx < cleaned.size && next2Idx !in usedCountIndices) {
                    extractBareCount(cleaned[next2Idx])?.let {
                        matchedIdx = next2Idx
                        matchedCount = it
                    }
                }
            }
            // 3. Fallback to unclaimed previous sibling: ["91", "Comments"]
            if (matchedCount == null) {
                val prevIdx = i - 1
                if (prevIdx >= 0 && prevIdx !in usedCountIndices) {
                    extractBareCount(cleaned[prevIdx])?.let {
                        matchedIdx = prevIdx
                        matchedCount = it
                    }
                }
            }

            val count = matchedCount ?: continue
            matchedIdx?.let { usedCountIndices.add(it) }
            when (kind) {
                "views" -> if (views == null) views = count
                "likes" -> if (likes == null) likes = count
                "comments" -> if (comments == null) comments = count
                "shares" -> if (shares == null) shares = count
                "reposts" -> if (reposts == null) reposts = count
                "saved" -> if (saved == null) saved = count
            }
        }

        return EngagementMetrics(
            likes = likes?.first,
            likesRaw = likes?.second,
            comments = comments?.first,
            commentsRaw = comments?.second,
            shares = shares?.first,
            sharesRaw = shares?.second,
            reposts = reposts?.first,
            repostsRaw = reposts?.second,
            views = views?.first,
            viewsRaw = views?.second,
            saved = saved?.first,
            savedRaw = saved?.second,
        )
    }

    private fun classifyMetricKeyword(lower: String): String? = when {
        lower in viewLabelKeywords -> "views"
        lower in likeLabelKeywords || lower.startsWith("like this ") -> "likes"
        lower in commentLabelKeywords || lower.startsWith("view all ") && lower.endsWith("comments") -> "comments"
        lower in shareLabelKeywords -> "shares"
        lower in repostLabelKeywords -> "reposts"
        lower in saveLabelKeywords -> "saved"
        else -> null
    }

    /**
     * Full multi-strategy extractor combining:
     * 1. Inline text / content-description patterns (handles YouTube, IG, FB, X, LinkedIn, Reddit, Threads, TikTok).
     * 2. View-ID paired bare counts (view_count, play_count, clips_like_count, comment_count, direct_share_count, repost_count, etc.).
     * 3. Ordered sibling/child label-to-number pairs (["Views", "1.5 lakh"], ["Like", "12.5K"], ["342", "Comments"]).
     */
    fun extractFromLinesAndViewIds(
        lines: List<String>,
        viewIds: Map<String, String>,
        orderedLines: List<String> = lines,
    ): EngagementMetrics {
        val fromLines = extractFromLines(lines + viewIds.values)
        val fromPairs = extractFromOrderedPairs(orderedLines)

        var views = (fromLines.views?.let { it to (fromLines.viewsRaw ?: it.toString()) })
            ?: fromPairs.views?.let { it to (fromPairs.viewsRaw ?: it.toString()) }
        var likes = (fromLines.likes?.let { it to (fromLines.likesRaw ?: it.toString()) })
            ?: fromPairs.likes?.let { it to (fromPairs.likesRaw ?: it.toString()) }
        var comments = (fromLines.comments?.let { it to (fromLines.commentsRaw ?: it.toString()) })
            ?: fromPairs.comments?.let { it to (fromPairs.commentsRaw ?: it.toString()) }
        var shares = (fromLines.shares?.let { it to (fromLines.sharesRaw ?: it.toString()) })
            ?: fromPairs.shares?.let { it to (fromPairs.sharesRaw ?: it.toString()) }
        var reposts = (fromLines.reposts?.let { it to (fromLines.repostsRaw ?: it.toString()) })
            ?: fromPairs.reposts?.let { it to (fromPairs.repostsRaw ?: it.toString()) }
        var saved = (fromLines.saved?.let { it to (fromLines.savedRaw ?: it.toString()) })
            ?: fromPairs.saved?.let { it to (fromPairs.savedRaw ?: it.toString()) }
        var isSaved = fromLines.isSaved

        for ((rawId, rawValue) in viewIds) {
            val id = rawId.lowercase(Locale.US)
            val value = rawValue.trim()
            if (value.isEmpty() || value.length > 140) continue
            val isNegativeContext = id.contains("timestamp") || id.contains("follower") ||
                id.contains("following") || id.contains("duration") || id.contains("position") ||
                id.contains("subscriber") || id.contains("member_count")
            if (isNegativeContext) continue

            if (views == null && (
                    id.contains("view_count") || id.contains("views_count") || id.contains("play_count") ||
                        id.contains("video_views") || id.contains("reel_view") || id.contains("clips_view") ||
                        id.contains("clips_play") || id.contains("reel_play") || id.contains("video_view_count") ||
                        id.contains("metadata_views") || id.contains("watch_count")
                    )
            ) {
                views = extractBareCount(value) ?: matchFirst(value, viewsPatterns)
            }
            if (likes == null && (
                    id.contains("like_count") || id.contains("likes_count") || id.contains("like_button") ||
                        id.contains("clips_like") || id.contains("reel_like") || id.contains("like_text") ||
                        id.contains("reaction_count") || id.contains("upvote") || id.contains("digg_count") ||
                        id.contains("reel_player_like") || id.contains("text_like") || id.contains("row_feed_button_like") ||
                        id.contains("inline_like") || id.contains("feedback_like") || id.contains("vote_count")
                    )
            ) {
                likes = extractBareCount(value) ?: matchFirst(value, likesPatterns)
            }
            if (comments == null && (
                    id.contains("comment_count") || id.contains("comments_count") || id.contains("comment_button") ||
                        id.contains("clips_comment") || id.contains("reel_comment") || id.contains("row_feed_button_comment") ||
                        id.contains("reply_count") || id.contains("reel_player_comment") || id.contains("inline_reply") ||
                        id.contains("row_feed_comment") || id.contains("comment_text")
                    )
            ) {
                comments = extractBareCount(value) ?: matchFirst(value, commentsPatterns)
            }
            if (shares == null && (
                    id.contains("share_count") || id.contains("shares_count") || id.contains("direct_share") ||
                        id.contains("clips_share") || id.contains("reel_share") || id.contains("share_text") ||
                        id.contains("row_feed_button_share") || id.contains("send_count") || id.contains("share_button") ||
                        id.contains("reel_player_share") || id.contains("inline_share")
                    )
            ) {
                shares = extractBareCount(value) ?: matchFirst(value, sharesPatterns)
            }
            if (reposts == null && (
                    id.contains("repost_count") || id.contains("reposts_count") || id.contains("reshare_count") ||
                        id.contains("clips_repost") || id.contains("reel_repost") || id.contains("row_feed_button_repost") ||
                        id.contains("reshare_button") || id.contains("retweet_count") || id.contains("repost_button") ||
                        id.contains("inline_retweet") || id.contains("repost_text")
                    )
            ) {
                reposts = extractBareCount(value) ?: matchFirst(value, repostsPatterns)
            }
            if (id.contains("save_count") || id.contains("saves_count") || id.contains("bookmark_count") ||
                id.contains("favorites_count") || id.contains("favourite_count") || id.contains("collect_count") ||
                id.contains("clips_save") || id.contains("reel_save") || id.contains("row_feed_button_save") ||
                id.contains("save_button") || id.contains("bookmark_button") || id.contains("bookmark_text") ||
                id.contains("favorite_button") || id.contains("pin_save_count")
            ) {
                if (saved == null) {
                    saved = extractBareCount(value) ?: matchFirst(value, savedPatterns)
                }
                val lv = value.lowercase(Locale.US)
                if (!isSaved && (lv == "saved" || savedStateIndicators.any { lv.contains(it) })) {
                    isSaved = true
                }
            }
            if (views != null && likes != null && comments != null && shares != null && reposts != null && saved != null && isSaved) break
        }

        return EngagementMetrics(
            likes = likes?.first,
            likesRaw = likes?.second,
            comments = comments?.first,
            commentsRaw = comments?.second,
            shares = shares?.first,
            sharesRaw = shares?.second,
            reposts = reposts?.first,
            repostsRaw = reposts?.second,
            views = views?.first,
            viewsRaw = views?.second,
            saved = saved?.first,
            savedRaw = saved?.second,
            isSaved = isSaved || (saved != null && saved.first > 0L),
        )
    }

    /** Formats a concise target-vs-live comparison line in strict order: Views, Likes, Shares, Comments, Reposts, Saved. */
    fun formatComparison(target: EngagementMetrics?, live: EngagementMetrics?): String {
        if ((target == null || target.isEmpty()) && (live == null || live.isEmpty())) return ""
        val parts = mutableListOf<String>()
        fun addOne(tag: String, want: Long?, wantRaw: String?, got: Long?, gotRaw: String?) {
            if (want == null && got == null) return
            val wDisp = wantRaw ?: want?.toString() ?: "—"
            val gDisp = gotRaw ?: got?.toString() ?: "—"
            val mark = when {
                want == null || got == null -> ""
                AutoFindMatcher.engagementValueMatches(want, wantRaw, got, gotRaw) -> "✓"
                else -> "≠"
            }
            parts += "$tag $wDisp/$gDisp$mark"
        }
        addOne("V", target?.views, target?.viewsRaw, live?.views, live?.viewsRaw)
        addOne("L", target?.likes, target?.likesRaw, live?.likes, live?.likesRaw)
        addOne("S", target?.shares, target?.sharesRaw, live?.shares, live?.sharesRaw)
        addOne("C", target?.comments, target?.commentsRaw, live?.comments, live?.commentsRaw)
        addOne("R", target?.reposts, target?.repostsRaw, live?.reposts, live?.repostsRaw)
        if (target?.saved != null || live?.saved != null) {
            addOne("Sv", target?.saved, target?.savedRaw, live?.saved, live?.savedRaw)
        } else if (target?.isSaved == true || live?.isSaved == true) {
            val mark = if (target?.isSaved == true && live?.isSaved == true) "✓" else ""
            parts += "Sv ${if (target?.isSaved == true) "Yes" else "—"}/${if (live?.isSaved == true) "Yes" else "—"}$mark"
        }
        return parts.joinToString(" · ")
    }

    /** Formats a concise checklist of saved engagement numbers Auto-Find will compare. */
    fun formatTargetChecklist(target: EngagementMetrics?): String {
        if (target == null || target.isEmpty()) return "No views/likes/shares/comments/reposts/saved captured (unknown)"
        return buildList {
            target.views?.let { add("Views: ${target.viewsRaw ?: it}") }
            target.likes?.let { add("Likes: ${target.likesRaw ?: it}") }
            target.shares?.let { add("Shares: ${target.sharesRaw ?: it}") }
            target.comments?.let { add("Comments: ${target.commentsRaw ?: it}") }
            target.reposts?.let { add("Reposts: ${target.repostsRaw ?: it}") }
            when {
                target.saved != null -> add("Saved: ${target.savedRaw ?: target.saved}")
                target.isSaved -> add("Saved: Yes")
            }
        }.joinToString(" · ")
    }

    fun isAbbreviatedRaw(raw: String?): Boolean {
        val trimmed = raw?.trim() ?: return false
        return trimmed.isNotEmpty() && indianOrCompactSuffixRegex.containsMatchIn(trimmed)
    }

    fun abbreviationToleranceStep(raw: String?): Long {
        val m = raw?.trim()?.let { indianOrCompactSuffixRegex.find(it) } ?: return 0L
        return when (m.groupValues.getOrNull(1)?.uppercase(Locale.US)) {
            "K" -> 50L
            "M" -> 50_000L
            "B" -> 50_000_000L
            "LAKH", "LAKHS", "LAC", "LACS" -> 5_000L
            "CRORE", "CRORES", "CR" -> 500_000L
            else -> 0L
        }
    }

    fun parseSearchFilter(rawQuery: String): EngagementSearchFilter {
        val text = rawQuery.trim()
        if (text.isBlank()) return EngagementSearchFilter()
        val lower = text.lowercase(Locale.US)
        val parsed = extractNonOverlappingMetrics(text)
        val views = parsed["views"]?.second
        val likes = parsed["likes"]?.second
        val comments = parsed["comments"]?.second
        val shares = parsed["shares"]?.second
        val reposts = parsed["reposts"]?.second
        val saved = parsed["saved"]?.second
        val requireSaved = saved == null && Regex("""\b(?:saved|bookmarked|bookmarks)\b""").containsMatchIn(lower)
        return EngagementSearchFilter(
            likes = likes?.first,
            likesRaw = likes?.second,
            comments = comments?.first,
            commentsRaw = comments?.second,
            shares = shares?.first,
            sharesRaw = shares?.second,
            reposts = reposts?.first,
            repostsRaw = reposts?.second,
            views = views?.first,
            viewsRaw = views?.second,
            saved = saved?.first,
            savedRaw = saved?.second,
            requireSaved = requireSaved,
        )
    }

    fun stripEngagementPhrases(rawQuery: String): String {
        val ranges = extractNonOverlappingMetrics(rawQuery).values.map { it.first }.sortedByDescending { it.first }
        if (ranges.isNotEmpty()) {
            val sb = StringBuilder(rawQuery)
            for (r in ranges) {
                val start = r.first.coerceAtLeast(0)
                val end = (r.last + 1).coerceAtMost(sb.length)
                if (start < end) sb.replace(start, end, " ")
            }
            return sb.toString().replace(Regex("""\s+"""), " ").trim()
        }
        var residual = rawQuery
        for (regex in viewsPatterns + likesPatterns + commentsPatterns + sharesPatterns + repostsPatterns + savedPatterns) {
            residual = residual.replace(regex, " ")
        }
        return residual.replace(Regex("""\s+"""), " ").trim()
    }

    private fun extractNonOverlappingMetrics(text: String): Map<String, Pair<IntRange, Pair<Long, String>>> {
        data class Candidate(
            val kind: String,
            val range: IntRange,
            val value: Pair<Long, String>,
        )
        val candidates = mutableListOf<Candidate>()
        val groups = listOf(
            "views" to viewsPatterns,
            "likes" to likesPatterns,
            "comments" to commentsPatterns,
            "shares" to sharesPatterns,
            "reposts" to repostsPatterns,
            "saved" to savedPatterns,
        )
        for ((kind, patterns) in groups) {
            for (regex in patterns) {
                for (m in regex.findAll(text)) {
                    val num = m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: continue
                    val suf = m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
                    val parsed = parseCount(num, suf) ?: continue
                    val rawFormatted = formatRawCount(num, suf)
                    candidates += Candidate(kind = kind, range = m.range, value = parsed to rawFormatted)
                }
            }
        }
        if (candidates.isEmpty()) return emptyMap()
        val sorted = candidates.sortedWith(
            compareBy<Candidate> { it.range.first }
                .thenByDescending { it.range.last - it.range.first },
        )
        val claimed = mutableListOf<IntRange>()
        val result = linkedMapOf<String, Pair<IntRange, Pair<Long, String>>>()
        for (cand in sorted) {
            if (cand.kind in result) continue
            val overlaps = claimed.any { existing -> cand.range.first <= existing.last && cand.range.last >= existing.first }
            if (overlaps) continue
            claimed += cand.range
            result[cand.kind] = cand.range to cand.value
        }
        return result
    }

    fun matchesItemSearch(
        item: ScreenItemRecord,
        query: String,
        extraText: String = "",
    ): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        val engagementFilter = parseSearchFilter(trimmed)
        if (engagementFilter.hasNumericOrSavedFilter()) {
            if (!engagementFilter.matches(item.engagement)) return false
        }

        val residual = stripEngagementPhrases(trimmed)
        val tokens = residual
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9@._:/?=&-]+"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.isNotBlank() && it !in setOf("and", "with", "on", "in", "by", "from", "of", "the", "a") }
            .filterNot { engagementFilter.requireSaved && it in setOf("saved", "bookmarked", "bookmarks") }

        if (tokens.isEmpty()) return true
        val haystack = buildString {
            append(item.appLabel).append(' ')
            append(item.contentType).append(' ')
            append(item.title.orEmpty()).append(' ')
            append(item.caption.orEmpty()).append(' ')
            append(item.accountOrChannel.orEmpty()).append(' ')
            append(item.searchWords.orEmpty()).append(' ')
            append(item.urlOrDeepLink.orEmpty()).append(' ')
            append(BrowserAndLinkRules.extractSearchTokensFromUrl(item.urlOrDeepLink)).append(' ')
            append(item.engagement?.toSearchableText().orEmpty()).append(' ')
            append(extraText)
        }.lowercase(Locale.US)

        return tokens.all { tok ->
            haystack.contains(tok) || (tok.startsWith("@") && haystack.contains(tok.removePrefix("@")))
        }
    }

    private fun matchFirst(text: String, patterns: List<Regex>): Pair<Long, String>? {
        for (regex in patterns) {
            val m = regex.find(text) ?: continue
            val num = m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: continue
            val suf = m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
            val parsed = parseCount(num, suf) ?: continue
            val rawFormatted = formatRawCount(num, suf)
            return parsed to rawFormatted
        }
        return null
    }
}

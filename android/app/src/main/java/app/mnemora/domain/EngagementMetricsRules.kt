package app.mnemora.domain

import java.text.NumberFormat
import java.util.Locale

/**
 * Exact engagement counts captured from visible screen text / accessibility labels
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
) {
    fun isEmpty(): Boolean =
        likes == null && comments == null && shares == null && reposts == null

    fun formatSummary(): String = listOfNotNull(
        formatOne(likes, likesRaw, "like", "likes"),
        formatOne(comments, commentsRaw, "comment", "comments"),
        formatOne(shares, sharesRaw, "share", "shares"),
        formatOne(reposts, repostsRaw, "repost", "reposts"),
    ).joinToString(" · ")

    fun toSearchableText(): String = buildString {
        if (likes != null) {
            append(likes).append(" likes ").append(formatComma(likes)).append(" likes ")
            likesRaw?.let { append(it.lowercase()).append(" likes ") }
        }
        if (comments != null) {
            append(comments).append(" comments ").append(formatComma(comments)).append(" comments ")
            commentsRaw?.let { append(it.lowercase()).append(" comments ") }
        }
        if (shares != null) {
            append(shares).append(" shares ").append(formatComma(shares)).append(" shares ")
            sharesRaw?.let { append(it.lowercase()).append(" shares ") }
        }
        if (reposts != null) {
            append(reposts).append(" reposts ").append(formatComma(reposts)).append(" reposts ")
            repostsRaw?.let { append(it.lowercase()).append(" reposts ") }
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
        )
    }

    fun isLikesApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(likesRaw)
    fun isCommentsApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(commentsRaw)
    fun isSharesApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(sharesRaw)
    fun isRepostsApproximate(): Boolean = EngagementMetricsRules.isAbbreviatedRaw(repostsRaw)

    fun hasAnyApproximate(): Boolean =
        isLikesApproximate() || isCommentsApproximate() || isSharesApproximate() || isRepostsApproximate()

    private fun formatOne(count: Long?, raw: String?, singular: String, plural: String): String? {
        if (count == null && raw.isNullOrBlank()) return null
        val display = raw?.trim()?.takeIf { it.isNotBlank() } ?: formatComma(count ?: 0L)
        val unit = if (count == 1L) singular else plural
        val prefix = if (EngagementMetricsRules.isAbbreviatedRaw(raw)) "≈" else ""
        return "$prefix$display $unit"
    }

    private fun formatComma(value: Long): String =
        NumberFormat.getIntegerInstance(Locale.US).format(value)
}

/**
 * Structured engagement filters parsed from a user search query
 * (e.g. "@kotlin 1245 likes 89 comments 18 shares 9 reposts" or "12.5K likes").
 * Abbreviated queries (with K/M/B) match rounded display counts; exact integer queries
 * require an exact (non-abbreviated) captured count so "12.5K" is never misreported as exact 12,500.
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
) {
    fun isEmpty(): Boolean =
        likes == null && comments == null && shares == null && reposts == null && rawTokens.isEmpty()

    fun matches(metrics: EngagementMetrics?): Boolean {
        if (isEmpty()) return true
        if (metrics == null || metrics.isEmpty()) return false
        if (likes != null && !countMatches(metrics.likes, metrics.likesRaw, likes, likesRaw)) return false
        if (comments != null && !countMatches(metrics.comments, metrics.commentsRaw, comments, commentsRaw)) return false
        if (shares != null && !countMatches(metrics.shares, metrics.sharesRaw, shares, sharesRaw)) return false
        if (reposts != null && !countMatches(metrics.reposts, metrics.repostsRaw, reposts, repostsRaw)) return false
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
        // Reject exact integer query when the captured value is only an abbreviated rounded count.
        if (actualApprox && !targetApprox) return false
        return true
    }
}

/**
 * Pure-JVM extractor and exact matcher for likes, comments, shares, and reposts across all apps.
 */
object EngagementMetricsRules {
    private const val NUM_TOKEN = """(\d{1,3}(?:,\d{2,3})+|\d+(?:\.\d+)?)\s*([kKmMbB])?"""
    private val bareCountRegex = Regex("""^\s*$NUM_TOKEN\s*$""")

    private val likesPatterns = listOf(
        Regex("""along\s+with\s+$NUM_TOKEN\s+other\s+people""", RegexOption.IGNORE_CASE),
        Regex("""liked\s+by\s+.+?\s+and\s+$NUM_TOKEN\s+others?""", RegexOption.IGNORE_CASE),
        Regex("""like\s+number\s+is\s+$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:likes?|reactions?|upvotes?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:likes?|liked|reactions?|upvotes?)\s*[,:-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val commentsPatterns = listOf(
        Regex("""view\s+all\s+$NUM_TOKEN\s+comments?""", RegexOption.IGNORE_CASE),
        Regex("""view\s+$NUM_TOKEN\s+comments?""", RegexOption.IGNORE_CASE),
        Regex("""comment\s+number\s+is\s+$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:comments?|replies)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:comments?|comment|replies)\s*[,:-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val sharesPatterns = listOf(
        Regex("""(?:share|send)\s+number\s+is\s+$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:shares?|sends?|forwards?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:shares?|share|sends?|send|forwards?)\s*[,:-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val repostsPatterns = listOf(
        Regex("""(?:repost|reshare|retweet)\s+number\s+is\s+$NUM_TOKEN""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:reposts?|retweets?|reshares?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:reposts?|repost|retweets?|retweet|reshares?|reshare)\s*[,:-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val noiseLineRegex = Regex(
        """^(?:view\s+all\s+[\d.,kKmMbB]+\s+comments?|liked\s+by\s+.+|like\s+this\s+video\s+along\s+with\s+.+|comment,?\s+[\d.,kKmMbB]+\s+comments?|share,?\s+[\d.,kKmMbB]+\s+shares?|repost,?\s+[\d.,kKmMbB]+\s+reposts?|[\d.,kKmMbB]+\s*(?:likes?|comments?|replies|shares?|sends?|reposts?|retweets?|reshares?|reactions?|upvotes?|views?)|double\s+tap\s+to\s+play|video\s+player|tap\s+to\s+unmute|tap\s+to\s+pause|audio\s+is\s+muted|go\s+to\s+channel|show\s+transcript|more\s+actions|click\s+here\s+to\s+get\s+older\s+messages|messages\s+and\s+calls\s+are\s+end-to-end\s+encrypted|you\s+reacted.*|read\s+more|copy\s+link)$""",
        RegexOption.IGNORE_CASE,
    )

    /** Returns true when a scraped line is purely an engagement counter or player UI hint, NOT a caption/title. */
    fun isEngagementOrUiNoise(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return true
        return noiseLineRegex.matches(trimmed)
    }

    /** Parses a human-formatted count string like "1,234", "1,23,456", "12.5K", or "2M" into an exact Long. */
    fun parseCount(numberPart: String, suffixPart: String?): Long? {
        val normalized = numberPart.replace(",", "").trim()
        val base = normalized.toDoubleOrNull() ?: return null
        if (base < 0.0 || !base.isFinite()) return null
        val mult = when (suffixPart?.uppercase(Locale.US)) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B" -> 1_000_000_000.0
            else -> 1.0
        }
        return kotlin.math.round(base * mult).toLong().takeIf { it >= 0L }
    }

    /** Parses a standalone counter text (e.g. "12.5K" or "342") when paired with a known metric view ID. */
    fun extractBareCount(rawText: String?): Pair<Long, String>? {
        val text = rawText?.trim()?.takeIf { it.isNotEmpty() && it.length <= 24 } ?: return null
        val m = bareCountRegex.matchEntire(text) ?: return null
        val num = m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
        val suf = m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
        val parsed = parseCount(num, suf) ?: return null
        val rawFormatted = if (suf != null) "$num${suf.uppercase(Locale.US)}" else num
        return parsed to rawFormatted
    }

    /** Extracts exact likes, comments, shares, and reposts from visible screen lines and view-ID descriptions. */
    fun extractFromLines(lines: List<String>): EngagementMetrics {
        var likes: Pair<Long, String>? = null
        var comments: Pair<Long, String>? = null
        var shares: Pair<Long, String>? = null
        var reposts: Pair<Long, String>? = null

        for (raw in lines) {
            val text = raw.trim()
            if (text.isEmpty() || text.length > 260) continue
            if (likes == null) likes = matchFirst(text, likesPatterns)
            if (comments == null) comments = matchFirst(text, commentsPatterns)
            if (shares == null) shares = matchFirst(text, sharesPatterns)
            if (reposts == null) reposts = matchFirst(text, repostsPatterns)
            if (likes != null && comments != null && shares != null && reposts != null) break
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
        )
    }

    /**
     * Extracts likes, comments, shares, and reposts using BOTH full text patterns AND view-ID hints.
     * Crucial for Instagram Reels / YouTube Shorts / TikTok where counters appear as bare numbers
     * (e.g. "12.5K") under view IDs like `clips_like_count`, `comment_count`, `share_count`, `repost_count`.
     */
    fun extractFromLinesAndViewIds(
        lines: List<String>,
        viewIds: Map<String, String>,
    ): EngagementMetrics {
        val fromLines = extractFromLines(lines + viewIds.values)
        var likes = fromLines.likes?.let { it to (fromLines.likesRaw ?: it.toString()) }
        var comments = fromLines.comments?.let { it to (fromLines.commentsRaw ?: it.toString()) }
        var shares = fromLines.shares?.let { it to (fromLines.sharesRaw ?: it.toString()) }
        var reposts = fromLines.reposts?.let { it to (fromLines.repostsRaw ?: it.toString()) }

        for ((rawId, rawValue) in viewIds) {
            val id = rawId.lowercase(Locale.US)
            val value = rawValue.trim()
            if (value.isEmpty() || value.length > 120) continue
            val isNegativeContext = id.contains("timestamp") || id.contains("follower") ||
                id.contains("following") || id.contains("duration") || id.contains("position")
            if (isNegativeContext) continue

            if (likes == null && (id.contains("like_count") || id.contains("likes_count") || id.contains("like_button") || id.contains("reaction_count") || id.contains("upvote"))) {
                likes = extractBareCount(value) ?: matchFirst(value, likesPatterns)
            }
            if (comments == null && (id.contains("comment_count") || id.contains("comments_count") || id.contains("comment_button") || id.contains("reply_count"))) {
                comments = extractBareCount(value) ?: matchFirst(value, commentsPatterns)
            }
            if (shares == null && (id.contains("share_count") || id.contains("shares_count") || id.contains("direct_share") || id.contains("send_count") || id.contains("share_button"))) {
                shares = extractBareCount(value) ?: matchFirst(value, sharesPatterns)
            }
            if (reposts == null && (id.contains("repost_count") || id.contains("reposts_count") || id.contains("reshare_count") || id.contains("retweet_count") || id.contains("repost_button"))) {
                reposts = extractBareCount(value) ?: matchFirst(value, repostsPatterns)
            }
            if (likes != null && comments != null && shares != null && reposts != null) break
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
        )
    }

    /** True when a display string uses an abbreviated multiplier (K, M, or B) and is therefore rounded/approximate. */
    fun isAbbreviatedRaw(raw: String?): Boolean {
        val trimmed = raw?.trim() ?: return false
        return trimmed.isNotEmpty() && trimmed.last().uppercaseChar() in setOf('K', 'M', 'B')
    }

    /** Parses explicit engagement constraints from a user's question/search string. */
    fun parseSearchFilter(rawQuery: String): EngagementSearchFilter {
        val text = rawQuery.trim()
        if (text.isBlank()) return EngagementSearchFilter()
        val likes = matchFirst(text, likesPatterns)
        val comments = matchFirst(text, commentsPatterns)
        val shares = matchFirst(text, sharesPatterns)
        val reposts = matchFirst(text, repostsPatterns)
        return EngagementSearchFilter(
            likes = likes?.first,
            likesRaw = likes?.second,
            comments = comments?.first,
            commentsRaw = comments?.second,
            shares = shares?.first,
            sharesRaw = shares?.second,
            reposts = reposts?.first,
            repostsRaw = reposts?.second,
        )
    }

    /** Removes matched engagement phrases (e.g. "12.5K likes", "89 comments") so leftover text holds only account/caption words. */
    fun stripEngagementPhrases(rawQuery: String): String {
        var residual = rawQuery
        for (regex in likesPatterns + commentsPatterns + sharesPatterns + repostsPatterns) {
            residual = residual.replace(regex, " ")
        }
        return residual.replace(Regex("""\s+"""), " ").trim()
    }

    /**
     * Exact multi-field filter used in Seen search: matches account name, title, caption, URL,
     * personal notes, and any exact likes / comments / shares / reposts counts requested in [query].
     */
    fun matchesItemSearch(
        item: ScreenItemRecord,
        query: String,
        extraText: String = "",
    ): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        val engagementFilter = parseSearchFilter(trimmed)
        if (engagementFilter.likes != null ||
            engagementFilter.comments != null ||
            engagementFilter.shares != null ||
            engagementFilter.reposts != null
        ) {
            if (!engagementFilter.matches(item.engagement)) return false
        }

        // Remove the matched engagement phrases before checking leftover text tokens (account, caption, title).
        val residual = stripEngagementPhrases(trimmed)
        val tokens = residual
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9@._-]+"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.isNotBlank() && it !in setOf("and", "with", "on", "in", "by", "from", "of", "the", "a") }

        if (tokens.isEmpty()) return true
        val haystack = buildString {
            append(item.appLabel).append(' ')
            append(item.contentType).append(' ')
            append(item.title.orEmpty()).append(' ')
            append(item.caption.orEmpty()).append(' ')
            append(item.accountOrChannel.orEmpty()).append(' ')
            append(item.searchWords.orEmpty()).append(' ')
            append(item.urlOrDeepLink.orEmpty()).append(' ')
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
            val rawFormatted = if (suf != null) "$num${suf.uppercase(Locale.US)}" else num
            return parsed to rawFormatted
        }
        return null
    }
}

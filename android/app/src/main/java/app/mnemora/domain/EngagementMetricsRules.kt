package app.mnemora.domain

import java.text.NumberFormat
import java.util.Locale

private fun isCompactCountLabel(raw: String?): Boolean =
    !raw.isNullOrBlank() && Regex("""\d(?:[.,]\d+)?\s*[kmb]""", RegexOption.IGNORE_CASE).containsMatchIn(raw)

private fun normalizeCountLabel(raw: String?): String? =
    raw?.trim()?.replace(",", ".")?.replace(Regex("""\s+"""), "")?.uppercase(Locale.US)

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
        likes == null && comments == null && shares == null && reposts == null &&
            likesRaw.isNullOrBlank() && commentsRaw.isNullOrBlank() &&
            sharesRaw.isNullOrBlank() && repostsRaw.isNullOrBlank()

    fun formatSummary(): String = listOfNotNull(
        formatOne(likes, likesRaw, "like", "likes"),
        formatOne(comments, commentsRaw, "comment", "comments"),
        formatOne(shares, sharesRaw, "share", "shares"),
        formatOne(reposts, repostsRaw, "repost", "reposts"),
    ).joinToString(" · ")

    /**
     * Keeps compact labels (for example "12.5K") searchable as displayed. They are rounded
     * platform labels, so do not also index their calculated expansion as an exact number.
     */
    fun toSearchableText(): String = buildString {
        appendSearchCount(likes, likesRaw, "likes")
        appendSearchCount(comments, commentsRaw, "comments")
        appendSearchCount(shares, sharesRaw, "shares")
        appendSearchCount(reposts, repostsRaw, "reposts")
    }.trim()

    private fun StringBuilder.appendSearchCount(count: Long?, raw: String?, unit: String) {
        val displayed = raw?.trim()?.takeIf { it.isNotBlank() }
        if (displayed != null) {
            append(displayed.lowercase()).append(' ').append(unit).append(' ')
            if (!isCompactCountLabel(displayed)) {
                count?.let { append(it).append(' ').append(unit).append(' ') }
            }
        } else if (count != null) {
            append(count).append(' ').append(formatComma(count)).append(' ').append(unit).append(' ')
        }
    }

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

    private fun formatOne(count: Long?, raw: String?, singular: String, plural: String): String? {
        if (count == null && raw.isNullOrBlank()) return null
        val display = raw?.trim()?.takeIf { it.isNotBlank() } ?: formatComma(count ?: 0L)
        val unit = if (count == 1L) singular else plural
        return "$display $unit"
    }

    private fun formatComma(value: Long): String =
        NumberFormat.getIntegerInstance(Locale.US).format(value)
}

/**
 * Structured exact engagement filters parsed from a user search query
 * (e.g. "@kotlin 1245 likes 89 comments 18 shares 9 reposts").
 */
data class EngagementSearchFilter(
    val likes: Long? = null,
    val comments: Long? = null,
    val shares: Long? = null,
    val reposts: Long? = null,
    val rawTokens: List<String> = emptyList(),
    val likesRaw: String? = null,
    val commentsRaw: String? = null,
    val sharesRaw: String? = null,
    val repostsRaw: String? = null,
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

    private fun countMatches(actual: Long?, actualRaw: String?, target: Long, targetRaw: String?): Boolean {
        if (actual == null) return false
        if (isCompactCountLabel(targetRaw)) {
            // Compact values are rounded. Match the same visible label only; don't claim a precise total.
            return normalizeCountLabel(actualRaw) == normalizeCountLabel(targetRaw)
        }
        // An exact integer query cannot be verified from a rounded K/M/B value.
        if (isCompactCountLabel(actualRaw)) return false
        return actual == target
    }
}

/**
 * Pure-JVM extractor and exact matcher for likes, comments, shares, and reposts across all apps.
 */
object EngagementMetricsRules {
    private const val NUM_TOKEN = """(\d{1,3}(?:,\d{3})+|\d+(?:\.\d+)?)\s*([kKmMbB])?"""

    private val likesPatterns = listOf(
        Regex("""along\s+with\s+$NUM_TOKEN\s+other\s+people""", RegexOption.IGNORE_CASE),
        Regex("""liked\s+by\s+.+?\s+and\s+$NUM_TOKEN\s+others?""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:likes?|reactions?|upvotes?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:likes?|liked|reactions?|upvotes?)\s*[,:-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val commentsPatterns = listOf(
        Regex("""view\s+all\s+$NUM_TOKEN\s+comments?""", RegexOption.IGNORE_CASE),
        Regex("""\b$NUM_TOKEN\s*(?:comments?|replies)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:comments?|comment|replies)\s*[,:-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val sharesPatterns = listOf(
        Regex("""\b$NUM_TOKEN\s*(?:shares?|sends?|forwards?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:shares?|share|sends?|forwards?)\s*[,:-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
    )

    private val repostsPatterns = listOf(
        Regex("""\b$NUM_TOKEN\s*(?:reposts?|retweets?|reshares?)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:reposts?|repost|retweets?|retweet|reshares?)\s*[,:-]?\s*$NUM_TOKEN\b""", RegexOption.IGNORE_CASE),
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

    /** Converts a display count to a comparable number; suffixed values remain rounded labels, not exact totals. */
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

    /** Parses explicit engagement constraints from a user's question/search string. */
    fun parseSearchFilter(rawQuery: String): EngagementSearchFilter {
        val text = rawQuery.trim()
        if (text.isBlank()) return EngagementSearchFilter()
        val likes = matchFirst(text, likesPatterns)?.first
        val comments = matchFirst(text, commentsPatterns)?.first
        val shares = matchFirst(text, sharesPatterns)?.first
        val reposts = matchFirst(text, repostsPatterns)?.first
        return EngagementSearchFilter(
            likes = likes,
            comments = comments,
            shares = shares,
            reposts = reposts,
            likesRaw = matchFirst(text, likesPatterns)?.second,
            commentsRaw = matchFirst(text, commentsPatterns)?.second,
            sharesRaw = matchFirst(text, sharesPatterns)?.second,
            repostsRaw = matchFirst(text, repostsPatterns)?.second,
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
     * and any exact likes / comments / shares / reposts counts requested in [query].
     */
    fun matchesItemSearch(
        item: ScreenItemRecord,
        query: String,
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
            append(item.engagement?.toSearchableText().orEmpty())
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
            val isNamedUserPlusOthers = patterns === likesPatterns && regex == likesPatterns[1]
            val total = if (isNamedUserPlusOthers && suf == null) parsed + 1L else parsed
            val rawFormatted = when {
                suf != null -> "$num${suf.uppercase(Locale.US)}"
                isNamedUserPlusOthers -> NumberFormat.getIntegerInstance(Locale.US).format(total)
                else -> num
            }
            return total to rawFormatted
        }
        return null
    }
}

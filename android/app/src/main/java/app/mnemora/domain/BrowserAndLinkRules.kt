package app.mnemora.domain

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class YouTubeCandidate(
    val videoId: String,
    val title: String,
    val channelTitle: String,
    val durationMs: Long?,
) {
    val url: String get() = "https://www.youtube.com/watch?v=$videoId"
}

data class YouTubeCandidateMatch(
    val candidate: YouTubeCandidate,
    val score: Int,
    val durationDiffMs: Long?,
    val note: String,
    val isConfident: Boolean,
)

/**
 * Pure JVM helpers for Phase 3 URL classification, ISO-8601 YouTube duration parsing,
 * candidate ranking against observed video length, honest link badges, and external action URLs.
 */
object BrowserAndLinkRules {

    /**
     * Standardized v5 link labels: exact, matched, partial, or not available.
     */
    fun linkBadgeLabel(url: String?, linkOrigin: String?): String {
        if (url.isNullOrBlank() || linkOrigin == "not_captured") return "not available"
        return when (linkOrigin) {
            "browser", "default_browser", "exact_share", "mediastore", "chrome_bar" -> "exact"
            "youtube_search" -> "matched"
            "profile_handle" -> "profile"
            "chrome_bar_partial" -> "partial"
            else -> "exact"
        }
    }

    fun classifyVisitedUrlContentType(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("youtube.com/shorts/") -> "reel"
            lower.contains("instagram.com/reel/") || lower.contains("instagram.com/reels/") -> "reel"
            lower.contains("youtube.com/watch") || lower.contains("youtu.be/") -> "video"
            lower.contains("pinterest.com/pin/") || lower.contains("pin.it/") -> "pin"
            lower.contains("/search") && (lower.contains("q=") || lower.contains("search_query=")) -> "search"
            else -> "page"
        }
    }

    fun isSafeWebUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }

    /**
     * Extracts a clean Instagram or Pinterest web URL from a shared text payload.
     * Returns null for non-matching links or unrelated text.
     */
    fun extractShareableSocialUrl(rawText: String?): Pair<String, String>? {
        if (rawText.isNullOrBlank()) return null
        val match = Regex("""https?://[^\s"'<>]+""").find(rawText) ?: return null
        val url = match.value.trimEnd('.', ',', ';', ')', ']', '!')
        val lower = url.lowercase()
        return when {
            lower.contains("instagram.com/") -> url to "Instagram"
            lower.contains("pinterest.com/") || lower.contains("pin.it/") -> url to "Pinterest"
            else -> null
        }
    }

    /**
     * Parses YouTube Data API ISO-8601 duration strings like "PT1H2M30S", "PT4M12S", "PT45S".
     */
    fun parseIso8601DurationMs(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val match = Regex("""^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$""").matchEntire(iso.trim()) ?: return null
        val hours = match.groupValues[1].toLongOrNull() ?: 0L
        val minutes = match.groupValues[2].toLongOrNull() ?: 0L
        val seconds = match.groupValues[3].toLongOrNull() ?: 0L
        return (hours * 3_600L + minutes * 60L + seconds) * 1_000L
    }

    /**
     * Ranks up to the top 3 YouTube search candidates and marks the leader confident only when
     * it beats the runner-up cleanly (score >= 60 and margin >= 15, or exact duration <= 2 s).
     */
    fun rankYouTubeCandidates(
        candidates: List<YouTubeCandidate>,
        targetTitle: String,
        targetChannel: String?,
        targetDurationMs: Long?,
        limit: Int = 3,
    ): List<YouTubeCandidateMatch> {
        if (candidates.isEmpty()) return emptyList()
        val normTitle = targetTitle.lowercase().trim()
        val normChannel = targetChannel?.lowercase()?.trim().orEmpty()

        val ranked = candidates.map { c ->
            var score = 0
            val cTitle = c.title.lowercase()
            val cChannel = c.channelTitle.lowercase()
            if (normTitle.isNotBlank() && (cTitle.contains(normTitle) || normTitle.contains(cTitle))) {
                score += 40
            } else {
                val words = normTitle.split(Regex("""\s+""")).filter { it.length >= 3 }
                score += words.count { cTitle.contains(it) } * 6
            }
            if (normChannel.isNotBlank() && (cChannel.contains(normChannel) || normChannel.contains(cChannel))) {
                score += 25
            }
            val durDiffMs = if (targetDurationMs != null && c.durationMs != null) {
                kotlin.math.abs(targetDurationMs - c.durationMs)
            } else null
            if (durDiffMs != null) {
                when {
                    durDiffMs <= 2_000L -> score += 35
                    durDiffMs <= 10_000L -> score += 20
                    durDiffMs <= 30_000L -> score += 5
                    else -> score -= 15
                }
            }
            Triple(c, score, durDiffMs)
        }.sortedByDescending { it.second }.take(limit.coerceAtLeast(1))

        val top = ranked.first()
        val runnerUpScore = ranked.getOrNull(1)?.second
        val durationClose = top.third != null && top.third!! <= 2_000L
        val clearMargin = runnerUpScore == null || (top.second - runnerUpScore) >= 15
        val topConfident = (top.second >= 60 && clearMargin) || (top.second >= 55 && durationClose && clearMargin)

        return ranked.mapIndexed { idx, (c, score, durDiffMs) ->
            val note = when {
                durDiffMs == null -> "matched by search (length not compared)"
                durDiffMs <= 2_000L -> "matched by search (length within 2 s)"
                else -> "matched by search (length off by ${AppSwitchFormatter.formatDuration(durDiffMs)})"
            }
            YouTubeCandidateMatch(
                candidate = c,
                score = score,
                durationDiffMs = durDiffMs,
                note = note,
                isConfident = idx == 0 && topConfident,
            )
        }
    }

    /**
     * Picks the best YouTube search match, favoring exact duration proximity when known.
     * Results are ALWAYS labelled "matched by search" — never guaranteed exact.
     */
    fun selectBestYouTubeCandidate(
        candidates: List<YouTubeCandidate>,
        targetTitle: String,
        targetChannel: String?,
        targetDurationMs: Long?,
    ): Pair<YouTubeCandidate, String>? {
        val top = rankYouTubeCandidates(candidates, targetTitle, targetChannel, targetDurationMs, limit = 1)
            .firstOrNull() ?: return null
        return top.candidate to top.note
    }

    /**
     * Fix: a captured "account" can be the app's own stylized display name (e.g. Instagram
     * showing "POLO FOREST" instead of the real @handle), not the literal handle. The old code
     * silently deleted the space and guessed "POLOFOREST" as a URL - a profile that is very
     * likely someone else's, or no one's. That breaks "never guess a link" for accounts even
     * though it was already followed for posts. Now: if the captured text contains anything
     * outside what a real handle can contain (spaces included), it is not trustworthy enough to
     * build a link from, so this returns null instead of fabricating one.
     */
    fun buildOpenAccountUrl(
        appLabel: String,
        accountOrChannel: String?,
        contentType: String? = null,
    ): String? {
        val raw = accountOrChannel?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() } ?: return null
        val safeHandle = raw.replace(Regex("""[^A-Za-z0-9._-]"""), "")
        if (safeHandle.isBlank()) return null
        if (safeHandle != raw) return null
        return when (appLabel) {
            "Instagram" -> if (contentType == "story") {
                "https://www.instagram.com/stories/$safeHandle/"
            } else {
                "https://www.instagram.com/$safeHandle/"
            }
            "Pinterest" -> "https://www.pinterest.com/$safeHandle/"
            "X" -> "https://x.com/$safeHandle"
            "YouTube" -> "https://www.youtube.com/@$safeHandle"
            else -> null
        }
    }

    fun buildSearchUrl(appLabel: String, queryText: String?): String? {
        val q = queryText?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val encoded = URLEncoder.encode(q, StandardCharsets.UTF_8.name())
        return when (appLabel) {
            "YouTube" -> "https://www.youtube.com/results?search_query=$encoded"
            "Pinterest" -> "https://www.pinterest.com/search/pins/?q=$encoded"
            "Instagram" -> "https://www.google.com/search?q=site%3Ainstagram.com+$encoded"
            "Reddit" -> "https://www.reddit.com/search/?q=$encoded"
            "X" -> "https://x.com/search?q=$encoded"
            else -> "https://www.google.com/search?q=$encoded"
        }
    }
}

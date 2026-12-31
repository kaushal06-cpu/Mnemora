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

/**
 * Pure JVM helpers for Phase 3 URL classification, ISO-8601 YouTube duration parsing,
 * candidate ranking against observed video length, and honest external action URLs.
 */
object BrowserAndLinkRules {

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
     * Picks the best YouTube search match, favoring exact duration proximity when known.
     * Results are ALWAYS labelled "matched by search" — never guaranteed exact.
     */
    fun selectBestYouTubeCandidate(
        candidates: List<YouTubeCandidate>,
        targetTitle: String,
        targetChannel: String?,
        targetDurationMs: Long?,
    ): Pair<YouTubeCandidate, String>? {
        if (candidates.isEmpty()) return null
        val normTitle = targetTitle.lowercase().trim()
        val normChannel = targetChannel?.lowercase()?.trim().orEmpty()

        val scored = candidates.map { c ->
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
        }.maxByOrNull { it.second } ?: return null

        val note = when {
            scored.third == null -> "matched by search (length not compared)"
            scored.third!! <= 2_000L -> "matched by search (length within 2 s)"
            else -> "matched by search (length off by ${AppSwitchFormatter.formatDuration(scored.third!!)})"
        }
        return scored.first to note
    }

    fun buildOpenAccountUrl(appLabel: String, accountOrChannel: String?): String? {
        val raw = accountOrChannel?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() } ?: return null
        val safeHandle = raw.replace(Regex("""[^A-Za-z0-9._-]"""), "")
        if (safeHandle.isBlank()) return null
        return when (appLabel) {
            "Instagram" -> "https://www.instagram.com/$safeHandle/"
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

package app.mnemora.domain

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure JVM helpers for URL classification, honest link badges, strict handle-only profile URLs,
 * and exact-text search queries/URLs across YouTube, Instagram, WhatsApp, LinkedIn, and other apps.
 * Never fabricates video/post/reel/ad IDs or phone numbers.
 */
object BrowserAndLinkRules {

    private val handleRegex = Regex("""^[A-Za-z0-9._-]{2,40}$""")

    /**
     * Standardized link labels: exact, matched, profile, partial, or not available.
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
            lower.contains("linkedin.com/posts/") || lower.contains("linkedin.com/feed/update/") -> "post"
            lower.contains("/search") && (lower.contains("q=") || lower.contains("search_query=") || lower.contains("keywords=")) -> "search"
            else -> "page"
        }
    }

    fun isSafeWebUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }

    /**
     * Extracts a clean shareable social/content web URL from a shared text payload.
     * Supports Instagram, Pinterest, YouTube, and LinkedIn links.
     */
    fun extractShareableSocialUrl(rawText: String?): Pair<String, String>? {
        if (rawText.isNullOrBlank()) return null
        val match = Regex("""https?://[^\s"'<>]+""").find(rawText) ?: return null
        val url = match.value.trimEnd('.', ',', ';', ')', ']', '!')
        val lower = url.lowercase()
        return when {
            lower.contains("instagram.com/") -> url to "Instagram"
            lower.contains("pinterest.com/") || lower.contains("pin.it/") -> url to "Pinterest"
            lower.contains("youtube.com/") || lower.contains("youtu.be/") -> url to "YouTube"
            lower.contains("linkedin.com/") -> url to "LinkedIn"
            else -> null
        }
    }

    /**
     * Returns a sanitized handle ONLY when [raw] is a real space-free handle.
     * Display names (e.g. "POLO FOREST" or "My Channel!") return null so no link is guessed.
     */
    fun strictHandleOrNull(raw: String?): String? {
        val cleaned = raw?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() } ?: return null
        if (!handleRegex.matches(cleaned)) return null
        if (!cleaned.any { it.isLetter() }) return null
        return cleaned
    }

    /**
     * Builds an exact profile/story/channel URL ONLY from a real space-free handle.
     */
    fun buildOpenAccountUrl(
        appLabel: String,
        accountOrChannel: String?,
        contentType: String? = null,
    ): String? {
        val safeHandle = strictHandleOrNull(accountOrChannel) ?: return null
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

    /**
     * Combines the exact captured fields (title, channel/author/contact, caption snippet, search words)
     * into the most specific search query for jumping straight back to the same content in its app.
     */
    fun buildExactContentQuery(
        appLabel: String,
        contentType: String?,
        title: String?,
        accountOrChannel: String?,
        caption: String?,
        searchWords: String?,
    ): String? {
        val cleanSearch = searchWords?.trim()?.takeIf { it.isNotBlank() }
        if (!cleanSearch.isNullOrBlank()) return cleanSearch.take(140)

        val cleanTitle = title?.trim()?.takeIf { it.isNotBlank() && it.lowercase() !in setOf("null", "undefined") }
        val cleanAccount = accountOrChannel?.trim()?.takeIf { it.isNotBlank() && it.lowercase() !in setOf("null", "undefined") }
        val cleanCaption = caption?.trim()?.takeIf { it.isNotBlank() && it.lowercase() !in setOf("null", "undefined") }

        val parts = when (appLabel) {
            "YouTube" -> {
                val base = listOfNotNull(cleanTitle, cleanAccount?.removePrefix("@"))
                if (base.isEmpty()) listOfNotNull(cleanCaption?.take(80)) else base
            }
            "WhatsApp" -> {
                // Prioritize contact/group name; append short snippet when distinct so user can find exact message.
                listOfNotNull(cleanAccount ?: cleanTitle)
            }
            "LinkedIn" -> {
                val snippet = cleanCaption?.take(70) ?: cleanTitle?.take(70)
                listOfNotNull(cleanAccount, snippet).distinct()
            }
            "Instagram" -> {
                val author = cleanAccount?.removePrefix("@")
                val snippet = if (contentType == "story" || contentType == "profile") null else cleanCaption?.take(70)
                listOfNotNull(author, snippet ?: cleanTitle?.takeIf { !it.startsWith("Story by ", true) && !it.endsWith(" profile", true) })
            }
            else -> listOfNotNull(cleanTitle?.take(90), cleanAccount?.removePrefix("@")).distinct()
        }

        val joined = parts
            .flatMap { listOf(it) }
            .distinctBy { it.lowercase() }
            .joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return joined.takeIf { it.isNotBlank() }?.take(140)
    }

    /**
     * Honest search URL for apps that support URL-based search routes (or web search fallback).
     * Never fabricates a direct post/video/reel ID.
     */
    fun buildSearchUrl(appLabel: String, queryText: String?): String? {
        val q = queryText?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val encoded = URLEncoder.encode(q, StandardCharsets.UTF_8.name())
        return when (appLabel) {
            "YouTube" -> "https://www.youtube.com/results?search_query=$encoded"
            "Pinterest" -> "https://www.pinterest.com/search/pins/?q=$encoded"
            "LinkedIn" -> "https://www.linkedin.com/search/results/all/?keywords=$encoded"
            "Instagram" -> "https://www.google.com/search?q=site%3Ainstagram.com+$encoded"
            "Reddit" -> "https://www.reddit.com/search/?q=$encoded"
            "X" -> "https://x.com/search?q=$encoded"
            "WhatsApp" -> null // WhatsApp does not expose a public URL search route
            else -> "https://www.google.com/search?q=$encoded"
        }
    }

    /**
     * Clear, honest button label describing how Mnemora will jump to the exact captured content.
     */
    fun findActionLabel(appLabel: String, contentType: String?): String = when (appLabel) {
        "YouTube" -> if (contentType == "reel") "Find exact Short in YouTube" else "Find exact video in YouTube"
        "WhatsApp" -> "Find exact chat in WhatsApp"
        "LinkedIn" -> if (contentType == "profile") "Find profile on LinkedIn" else "Find exact post on LinkedIn"
        "Instagram" -> when (contentType) {
            "reel" -> "Find exact reel in Instagram"
            "story" -> "Find exact story in Instagram"
            "ad" -> "Find ad in Instagram"
            else -> "Find exact post in Instagram"
        }
        "Pinterest" -> if (contentType == "story") "Find story in Pinterest" else "Find exact pin in Pinterest"
        else -> "Find in $appLabel"
    }
}

package app.mnemora.domain

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure JVM helpers for URL canonicalization, tracking-param stripping, video ID extraction,
 * honest link badges, strict handle-only profile URLs, and clean exact-text search queries
 * across YouTube, Instagram, Facebook, LinkedIn, Pinterest, Reddit, X, Threads, TikTok, and Spotify.
 * Never fabricates video/post/reel/ad IDs or phone numbers.
 */
object BrowserAndLinkRules {

    private val handleRegex = Regex("""^[A-Za-z0-9._-]{2,40}$""")
    private val httpUrlRegex = Regex("""https?://[^\s"'<>]+""")
    private val bareDomainUrlRegex = Regex(
        """(?<![@\w])(?:www\.|m\.)?(youtube\.com|youtu\.be|instagram\.com|facebook\.com|fb\.watch|linkedin\.com|lnkd\.in|pinterest\.[a-z.]+|pin\.it|reddit\.com|redd\.it|x\.com|twitter\.com|threads\.net|tiktok\.com|open\.spotify\.com)/[^\s"'<>]+""",
        RegexOption.IGNORE_CASE,
    )
    private val ytWatchIdRegex = Regex("""[?&]v=([A-Za-z0-9_-]{11})""")
    private val ytShortIdRegex = Regex("""youtu\.be/([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE)
    private val ytShortsPathRegex = Regex("""youtube\.com/(?:shorts|live|embed)/([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE)
    private val viewCountNoiseRegex = Regex("""\b\d+(?:\.\d+)?[kKmMbB]?\s*(?:views?|likes?|comments?|reposts?|shares?|watching)\b""", RegexOption.IGNORE_CASE)
    private val relativeAgeNoiseRegex = Regex("""\b\d+\s*(?:sec(?:ond)?s?|min(?:ute)?s?|hrs?|hours?|days?|weeks?|months?|years?)\s+ago\b""", RegexOption.IGNORE_CASE)
    private val trailingAppSuffixRegex = Regex("""\s*[-–|·•]\s*(?:YouTube|Shorts|Instagram|LinkedIn|Facebook|Pinterest|Reddit|X|Twitter|TikTok|Threads)\s*$""", RegexOption.IGNORE_CASE)

    private val trackingParams = setOf(
        "si", "feature", "pp", "igsh", "igshid", "fbclid", "mibextid", "ref", "ref_src", "ref_url",
        "rdid", "share_id", "s", "t_id", "utm_source", "utm_medium", "utm_campaign", "utm_term",
        "utm_content", "utm_id", "rcm", "trackingid", "lipi", "licu", "trk", "originalsubdomain",
        "invite_code", "sender_device", "is_from_webapp", "web_id", "_r",
    )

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
            else -> "not available"
        }
    }

    fun classifyVisitedUrlContentType(url: String): String {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return "page"
        val host = urlHost(url) ?: return "page"
        val path = uri.rawPath.orEmpty().lowercase()
        val query = uri.rawQuery.orEmpty().lowercase()
        return when {
            isHostOrSubdomain(host, "youtube.com") && Regex("""^/(?:shorts|live)/""").containsMatchIn(path) -> "reel"
            isHostOrSubdomain(host, "instagram.com") && Regex("""^/reels?/""").containsMatchIn(path) -> "reel"
            (isHostOrSubdomain(host, "facebook.com") && path.startsWith("/reel/")) || host == "fb.watch" -> "reel"
            isHostOrSubdomain(host, "tiktok.com") && path.contains("/video/") -> "reel"
            (isHostOrSubdomain(host, "youtube.com") && (path == "/watch" || path.startsWith("/live/"))) ||
                host == "youtu.be" -> "video"
            isHostOrSubdomain(host, "facebook.com") && (path == "/watch" || path.contains("/videos/")) -> "video"
            isPinterestHost(host) && path.contains("/pin/") || host == "pin.it" -> "pin"
            isHostOrSubdomain(host, "instagram.com") && path.startsWith("/stories/") -> "story"
            isHostOrSubdomain(host, "instagram.com") && path.startsWith("/p/") -> "post"
            isHostOrSubdomain(host, "linkedin.com") && (path.startsWith("/posts/") || path.startsWith("/feed/update/")) -> "post"
            (isHostOrSubdomain(host, "reddit.com") && path.startsWith("/r/") && path.contains("/comments/")) ||
                host == "redd.it" -> "post"
            (isHostOrSubdomain(host, "x.com") || isHostOrSubdomain(host, "twitter.com")) && path.contains("/status/") -> "post"
            isHostOrSubdomain(host, "threads.net") && path.contains("/post/") -> "post"
            isHostOrSubdomain(host, "facebook.com") &&
                (path.contains("/posts/") || query.contains("story_fbid=") || path.contains("/permalink/")) -> "post"
            isHostOrSubdomain(host, "open.spotify.com") -> "video"
            path.endsWith("/search") && (query.contains("q=") || query.contains("search_query=") || query.contains("keywords=")) -> "search"
            else -> "page"
        }
    }

    /** Returns the platform only for a genuine social-service hostname, never a lookalike suffix. */
    fun appLabelForUrl(url: String): String? {
        val host = urlHost(url) ?: return null
        return when {
            isHostOrSubdomain(host, "youtube.com") || host == "youtu.be" -> "YouTube"
            isHostOrSubdomain(host, "instagram.com") -> "Instagram"
            isHostOrSubdomain(host, "facebook.com") || host == "fb.watch" -> "Facebook"
            isHostOrSubdomain(host, "linkedin.com") || host == "lnkd.in" -> "LinkedIn"
            isPinterestHost(host) || host == "pin.it" -> "Pinterest"
            isHostOrSubdomain(host, "reddit.com") || host == "redd.it" -> "Reddit"
            isHostOrSubdomain(host, "x.com") || isHostOrSubdomain(host, "twitter.com") -> "X"
            isHostOrSubdomain(host, "threads.net") -> "Threads"
            isHostOrSubdomain(host, "tiktok.com") -> "TikTok"
            isHostOrSubdomain(host, "open.spotify.com") -> "Spotify"
            else -> null
        }
    }

    private fun urlHost(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || !uri.rawUserInfo.isNullOrEmpty()) return null
        return uri.host?.lowercase()?.trimEnd('.')
    }

    private fun isHostOrSubdomain(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")

    private fun isPinterestHost(host: String): Boolean =
        Regex("""(?:[a-z0-9-]+\.)*pinterest\.(?:com|co\.[a-z]{2}|[a-z]{2,3})""").matches(host)

    fun isSafeWebUrl(url: String): Boolean = urlHost(url) != null

    /**
     * Normalizes a safe http/https URL into its canonical deep-linkable form while stripping
     * noisy tracking parameters and preserving all content IDs (v, list, t, story_fbid, fbid, id).
     */
    fun cleanCanonicalUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.trimEnd('.', ',', ';', ')', ']', '!')?.takeIf { it.isNotBlank() } ?: return null
        val withScheme = when {
            isSafeWebUrl(trimmed) -> trimmed
            bareDomainUrlRegex.matches(trimmed) -> "https://$trimmed"
            else -> return null
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return withScheme
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return withScheme
        val path = uri.rawPath.orEmpty()
        val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()

        // Canonicalize YouTube mobile/short links directly to exact watch/shorts URLs.
        if (host == "youtu.be") {
            val vid = ytShortIdRegex.find(withScheme)?.groupValues?.getOrNull(1)
            if (!vid.isNullOrBlank()) {
                val timeParam = extractQueryParam(uri.rawQuery, "t")?.let { "&t=${encodeQueryValue(it)}" }.orEmpty()
                return "https://www.youtube.com/watch?v=$vid$timeParam"
            }
        }
        if (host in setOf("youtube.com", "m.youtube.com", "music.youtube.com")) {
            val canonicalHost = if (host == "music.youtube.com") "music.youtube.com" else "www.youtube.com"
            val cleanedQuery = stripTrackingQuery(uri.rawQuery, host)
            return "https://$canonicalHost$path$cleanedQuery$fragment"
        }

        val canonicalHost = when (host) {
            "m.facebook.com", "mbasic.facebook.com", "web.facebook.com" -> "www.facebook.com"
            "old.reddit.com", "np.reddit.com", "m.reddit.com" -> "www.reddit.com"
            "mobile.twitter.com", "twitter.com" -> "x.com"
            "instagram.com" -> "www.instagram.com"
            "linkedin.com" -> "www.linkedin.com"
            "pinterest.com" -> "www.pinterest.com"
            else -> uri.host ?: host
        }
        val cleanedQuery = stripTrackingQuery(uri.rawQuery, host)
        val scheme = if (canonicalHost == uri.host && uri.scheme.equals("http", true)) "http" else "https"
        return "$scheme://$canonicalHost$path$cleanedQuery$fragment"
    }

    /**
     * Extracts an exact 11-character YouTube video ID from watch, shorts, live, embed, or youtu.be URLs.
     */
    fun extractYouTubeVideoId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return ytWatchIdRegex.find(url)?.groupValues?.getOrNull(1)
            ?: ytShortIdRegex.find(url)?.groupValues?.getOrNull(1)
            ?: ytShortsPathRegex.find(url)?.groupValues?.getOrNull(1)
    }

    /**
     * Extracts a real exact URL ONLY if it is genuinely visible on screen (never guesses an ID).
     */
    fun extractFirstVisibleUrl(texts: List<String>, requiredDomainHint: String? = null): String? {
        val hint = requiredDomainHint?.lowercase()?.removePrefix("www.")
        for (raw in texts) {
            val httpMatch = httpUrlRegex.find(raw)?.value
            val candidate = httpMatch ?: bareDomainUrlRegex.find(raw)?.value?.let { "https://$it" } ?: continue
            if (candidate.contains("…") || candidate.endsWith("...")) continue
            val cleaned = cleanCanonicalUrl(candidate) ?: continue
            val host = urlHost(cleaned) ?: continue
            if (hint != null && !isHostOrSubdomain(host, hint)) continue
            if (isSafeWebUrl(cleaned)) return cleaned
        }
        return null
    }

    /**
     * Extracts any safe web URL for the one-tap Paste Exact Link action inside item detail sheets.
     */
    fun extractExactAttachableUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = httpUrlRegex.find(rawText)?.value
            ?: bareDomainUrlRegex.find(rawText)?.value?.let { "https://$it" }
            ?: return null
        return cleanCanonicalUrl(match)
    }

    /**
     * Extracts a clean shareable social/content web URL from a shared text payload.
     * Supports YouTube, Instagram, Facebook, LinkedIn, Pinterest, Reddit, X, Threads, TikTok, and Spotify.
     */
    fun extractShareableSocialUrl(rawText: String?): Pair<String, String>? {
        if (rawText.isNullOrBlank()) return null
        val match = httpUrlRegex.find(rawText)?.value
            ?: bareDomainUrlRegex.find(rawText)?.value?.let { "https://$it" }
            ?: return null
        val url = cleanCanonicalUrl(match) ?: return null
        val appLabel = appLabelForUrl(url) ?: return null
        return url to appLabel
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
     * Builds an exact profile/story/channel/subreddit URL ONLY from a real space-free handle.
     */
    fun buildOpenAccountUrl(
        appLabel: String,
        accountOrChannel: String?,
        contentType: String? = null,
    ): String? {
        val trimmedRaw = accountOrChannel?.trim().orEmpty()
        if (appLabel == "Reddit" && (trimmedRaw.startsWith("r/", true) || trimmedRaw.startsWith("u/", true))) {
            val prefix = trimmedRaw.take(2).lowercase()
            val name = strictHandleOrNull(trimmedRaw.drop(2)) ?: return null
            return "https://www.reddit.com/$prefix/$name/"
        }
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
            "Threads" -> "https://www.threads.net/@$safeHandle"
            "TikTok" -> "https://www.tiktok.com/@$safeHandle"
            else -> null
        }
    }

    private fun cleanQueryFragment(raw: String?): String? {
        val v = raw?.trim()?.takeIf { it.isNotBlank() && it.lowercase() !in setOf("null", "undefined") } ?: return null
        return v
            .replace(trailingAppSuffixRegex, "")
            .replace(viewCountNoiseRegex, "")
            .replace(relativeAgeNoiseRegex, "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '·', '•', '-', '|')
            .takeIf { it.length >= 2 }
    }

    /**
     * Combines the exact captured fields (title, channel/author/contact, caption snippet, search words)
     * into the cleanest, most specific search query for jumping straight back to the same content.
     */
    fun buildExactContentQuery(
        appLabel: String,
        contentType: String?,
        title: String?,
        accountOrChannel: String?,
        caption: String?,
        searchWords: String?,
    ): String? {
        val cleanSearch = cleanQueryFragment(searchWords)
        val cleanTitle = cleanQueryFragment(title)
        val cleanAccount = cleanQueryFragment(accountOrChannel)
        val cleanCaption = cleanQueryFragment(caption)

        val parts = when (appLabel) {
            "YouTube" -> {
                val base = listOfNotNull(cleanTitle, cleanAccount?.removePrefix("@"))
                if (base.isEmpty()) listOfNotNull(cleanCaption?.take(80)) else base
            }
            "WhatsApp" -> {
                // Include profile/group name AND exact written message snippet so the exact chat is unmistakable.
                listOfNotNull(cleanAccount ?: cleanTitle, cleanCaption?.take(70))
            }
            "LinkedIn" -> {
                val snippet = cleanCaption?.take(85) ?: cleanTitle?.take(85)
                listOfNotNull(cleanAccount, snippet).distinct()
            }
            "Instagram", "Threads" -> {
                val author = cleanAccount?.removePrefix("@")
                val snippet = if (contentType == "profile") null else cleanCaption?.take(80)
                val titleFallback = cleanTitle?.takeIf {
                    !it.startsWith("Story by ", true) &&
                        !it.startsWith("Ad by ", true) &&
                        !it.startsWith("Post by ", true) &&
                        !it.startsWith("Reel by ", true) &&
                        !it.endsWith(" profile", true)
                }?.take(80)
                listOfNotNull(author, snippet ?: titleFallback)
            }
            "Facebook" -> listOfNotNull(cleanAccount, (cleanCaption ?: cleanTitle)?.take(85))
            "Reddit" -> listOfNotNull(cleanTitle?.take(90), cleanAccount)
            "TikTok" -> listOfNotNull(cleanAccount?.removePrefix("@"), (cleanCaption ?: cleanTitle)?.take(75))
            "Spotify" -> listOfNotNull(cleanTitle, cleanAccount)
            "Pinterest" -> listOfNotNull(cleanTitle?.take(85), cleanAccount?.removePrefix("@"), cleanCaption?.take(55))
            else -> listOfNotNull(cleanTitle?.take(90), cleanAccount?.removePrefix("@"), cleanCaption?.take(60)).distinct()
        }

        // Search words supplement structured capture; they must never hide the author/title/caption.
        val joined = (parts + listOfNotNull(cleanSearch?.take(100)))
            .distinctBy { it.lowercase() }
            .joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return joined.takeIf { it.isNotBlank() }?.take(200)
    }

    /**
     * Builds a clean copyable summary containing exact app, author/channel/contact, title/caption,
     * and verified URL (when captured) for one-tap clipboard sharing or searching.
     */
    fun formatCopyableSummary(
        appLabel: String,
        accountOrChannel: String?,
        title: String?,
        caption: String?,
        url: String?,
    ): String = listOfNotNull(
        appLabel.trim().takeIf { it.isNotBlank() },
        accountOrChannel?.trim()?.takeIf { it.isNotBlank() },
        title?.trim()?.takeIf { it.isNotBlank() },
        caption?.trim()?.takeIf { it.isNotBlank() && it != title?.trim() },
        url?.trim()?.takeIf { it.isNotBlank() && isSafeWebUrl(it) },
    ).joinToString(" — ")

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
            "Facebook" -> "https://www.facebook.com/search/top/?q=$encoded"
            "Reddit" -> "https://www.reddit.com/search/?q=$encoded"
            "X" -> "https://x.com/search?q=$encoded"
            "Threads" -> "https://www.threads.net/search?q=$encoded"
            "TikTok" -> "https://www.tiktok.com/search?q=$encoded"
            "Spotify" -> "https://open.spotify.com/search/$encoded"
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
        "Facebook" -> when (contentType) {
            "reel" -> "Find exact reel in Facebook"
            "video" -> "Find exact video in Facebook"
            else -> "Find exact post in Facebook"
        }
        "Pinterest" -> if (contentType == "story") "Find story in Pinterest" else "Find exact pin in Pinterest"
        "Reddit" -> "Find exact post in Reddit"
        "Threads" -> "Find exact post in Threads"
        "TikTok" -> "Find exact video in TikTok"
        "Spotify" -> "Find exact track in Spotify"
        else -> "Find in $appLabel"
    }

    private fun stripTrackingQuery(rawQuery: String?, host: String): String {
        if (rawQuery.isNullOrBlank()) return ""
        val hostExtraTracking = if (host in setOf("x.com", "twitter.com", "mobile.twitter.com")) {
            setOf("t")
        } else {
            emptySet()
        }
        val kept = rawQuery.split('&')
            .filter { it.isNotBlank() }
            .filter { pair ->
                val key = pair.substringBefore('=').lowercase()
                key !in trackingParams && key !in hostExtraTracking && !key.startsWith("utm_")
            }
        return if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
    }

    private fun extractQueryParam(rawQuery: String?, name: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        return rawQuery.split('&')
            .firstOrNull { it.substringBefore('=').equals(name, ignoreCase = true) }
            ?.substringAfter('=', "")
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }.getOrDefault(it) }
    }

    private fun encodeQueryValue(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}

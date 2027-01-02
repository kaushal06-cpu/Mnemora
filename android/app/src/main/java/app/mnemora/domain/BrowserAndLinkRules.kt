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
enum class NavigationTier {
    EXACT_DESTINATION,
    TARGETED_SEARCH,
    NOT_CAPTURED,
}

object BrowserAndLinkRules {

    private val handleRegex = Regex("""^[A-Za-z0-9._-]{2,40}$""")
    private val httpUrlRegex = Regex("""https?://[^\s"'<>]+""")
    private val bareDomainUrlRegex = Regex(
        """(?<![@\w])(?:www\.|m\.)?(youtube\.com|youtu\.be|instagram\.com|facebook\.com|fb\.watch|linkedin\.com|lnkd\.in|pinterest\.[a-z.]+|pin\.it|reddit\.com|redd\.it|x\.com|twitter\.com|threads\.net|tiktok\.com|open\.spotify\.com)/[^\s"'<>]+""",
        RegexOption.IGNORE_CASE,
    )
    private val genericBareHostRegex = Regex(
        """^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:com|org|net|edu|gov|io|ai|dev|app|co|in|uk|de|fr|jp|me|tv|gg|new|so|sh|xyz|info|biz|studio|google|cloud|pages|site)(?:/[^\s"'<>]*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val genericBareHostInTextRegex = Regex(
        """(?<![@\w/])(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:com|org|net|edu|gov|io|ai|dev|app|co|in|uk|de|fr|jp|me|tv|gg|new|so|sh|xyz|info|biz|studio|google|cloud|pages|site)/[^\s"'<>]+""",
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
     * Standardized link labels: exact, matched, profile, partial, unverified, or not available.
     * Unknown origins NEVER claim to be "exact".
     */
    fun linkBadgeLabel(url: String?, linkOrigin: String?): String {
        if (url.isNullOrBlank() || linkOrigin == "not_captured") return "not available"
        return when (linkOrigin) {
            "browser", "default_browser", "exact_share", "mediastore", "chrome_bar" -> "exact"
            "youtube_search" -> "matched"
            "profile_handle" -> "profile"
            "chrome_bar_partial" -> "partial"
            else -> "unverified"
        }
    }

    /**
     * Three-tier honest navigation classification:
     * 1. EXACT_DESTINATION — verified safe web URL from a trusted capture origin.
     * 2. TARGETED_SEARCH — no direct post/video URL, but enough captured details to search in-app.
     * 3. NOT_CAPTURED — neither a verified link nor usable search details were captured.
     */
    fun navigationTier(
        url: String?,
        linkOrigin: String?,
        hasSearchableContent: Boolean,
    ): NavigationTier {
        val badge = linkBadgeLabel(url, linkOrigin)
        if (!url.isNullOrBlank() && isSafeWebUrl(url) && badge in setOf("exact", "matched")) {
            return NavigationTier.EXACT_DESTINATION
        }
        if (hasSearchableContent || badge == "profile" || badge == "partial") {
            return NavigationTier.TARGETED_SEARCH
        }
        return NavigationTier.NOT_CAPTURED
    }

    fun navigationTierLabel(tier: NavigationTier): String = when (tier) {
        NavigationTier.EXACT_DESTINATION -> "Exact destination"
        NavigationTier.TARGETED_SEARCH -> "Targeted search"
        NavigationTier.NOT_CAPTURED -> "Not captured"
    }

    /** Extracts the normalized lowercase hostname (without leading "www.") from a safe http/https URL. */
    fun parsedHostOrNull(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank() || !isSafeWebUrl(rawUrl)) return null
        val host = runCatching { URI(rawUrl.trim()).host }.getOrNull()?.lowercase()?.trimEnd('.') ?: return null
        return host.removePrefix("www.").takeIf { it.isNotBlank() }
    }

    /** True only when [host] equals [domain] or is a strict subdomain of [domain]. */
    fun hostMatches(host: String?, domain: String): Boolean {
        if (host.isNullOrBlank()) return false
        val d = domain.lowercase().removePrefix("www.").trimEnd('.')
        return host == d || host.endsWith(".$d")
    }

    fun hostMatchesUrl(rawUrl: String?, domain: String): Boolean =
        hostMatches(parsedHostOrNull(rawUrl), domain)

    fun classifyVisitedUrlContentType(url: String): String {
        val host = parsedHostOrNull(url)
        val uri = runCatching { URI(url.trim()) }.getOrNull()
        val path = uri?.rawPath.orEmpty().lowercase()
        val query = uri?.rawQuery.orEmpty().lowercase()
        return when {
            hostMatches(host, "youtube.com") && path.startsWith("/shorts/") -> "reel"
            hostMatches(host, "instagram.com") && (path.startsWith("/reel/") || path.startsWith("/reels/")) -> "reel"
            hostMatches(host, "facebook.com") && path.startsWith("/reel/") || hostMatches(host, "fb.watch") -> "reel"
            hostMatches(host, "tiktok.com") && path.contains("/video/") -> "reel"
            hostMatches(host, "youtube.com") && (path.startsWith("/watch") || path.startsWith("/live/")) || hostMatches(host, "youtu.be") -> "video"
            hostMatches(host, "facebook.com") && (path.startsWith("/watch") || path.contains("/videos/")) -> "video"
            hostMatches(host, "pinterest.com") && path.contains("/pin/") ||
                (host != null && host.startsWith("pinterest.")) && path.contains("/pin/") ||
                hostMatches(host, "pin.it") -> "pin"
            hostMatches(host, "instagram.com") && path.startsWith("/stories/") -> "story"
            hostMatches(host, "instagram.com") && path.startsWith("/p/") -> "post"
            hostMatches(host, "linkedin.com") && (path.startsWith("/posts/") || path.startsWith("/feed/update/")) -> "post"
            hostMatches(host, "reddit.com") && path.startsWith("/r/") && path.contains("/comments/") || hostMatches(host, "redd.it") -> "post"
            (hostMatches(host, "x.com") || hostMatches(host, "twitter.com")) && path.contains("/status/") -> "post"
            hostMatches(host, "threads.net") && path.contains("/post/") -> "post"
            hostMatches(host, "facebook.com") && (path.contains("/posts/") || query.contains("story_fbid=") || path.contains("/permalink/")) -> "post"
            hostMatches(host, "open.spotify.com") -> "video"
            path.contains("/search") && (query.contains("q=") || query.contains("search_query=") || query.contains("keywords=")) -> "search"
            else -> "page"
        }
    }

    fun isSafeWebUrl(url: String): Boolean {
        val lower = url.trim().lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }

    /**
     * True when [url] points directly to a specific post, reel, Short, video, pin, story,
     * document, prompt, or web page — NOT a bare homepage, search results page, or profile root.
     */
    fun isDirectContentUrl(url: String?): Boolean {
        val clean = url?.trim()?.takeIf { it.isNotBlank() && isSafeWebUrl(it) } ?: return false
        if (clean.contains("…") || clean.endsWith("...")) return false
        val uri = runCatching { URI(clean) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        val path = uri.rawPath.orEmpty().lowercase()
        val query = uri.rawQuery.orEmpty().lowercase()
        val segments = path.split('/').filter { it.isNotBlank() }

        // Never treat search engine / in-app search result pages as exact content destinations.
        if (path.contains("/search") && (query.contains("q=") || query.contains("search_query=") || query.contains("keywords="))) {
            return false
        }
        if (path == "/results" && query.contains("search_query=")) return false

        // Social/video platform exact content patterns.
        return when {
            hostMatches(host, "youtube.com") ->
                path.startsWith("/shorts/") || path.startsWith("/live/") ||
                    (path.startsWith("/watch") && query.contains("v="))
            hostMatches(host, "youtu.be") -> segments.isNotEmpty()
            hostMatches(host, "instagram.com") ->
                path.startsWith("/reel/") || path.startsWith("/reels/") ||
                    path.startsWith("/p/") || path.startsWith("/stories/")
            hostMatches(host, "facebook.com") ->
                path.startsWith("/reel/") || path.contains("/videos/") ||
                    path.contains("/posts/") || path.contains("/permalink/") ||
                    query.contains("story_fbid=") || (path.startsWith("/watch") && query.contains("v="))
            hostMatches(host, "fb.watch") -> segments.isNotEmpty()
            hostMatches(host, "linkedin.com") ->
                path.startsWith("/posts/") || path.startsWith("/feed/update/") || path.startsWith("/pulse/")
            hostMatches(host, "lnkd.in") -> segments.isNotEmpty()
            hostMatches(host, "pinterest.com") || host.startsWith("pinterest.") -> path.contains("/pin/")
            hostMatches(host, "pin.it") -> segments.isNotEmpty()
            hostMatches(host, "reddit.com") -> path.contains("/comments/")
            hostMatches(host, "redd.it") -> segments.isNotEmpty()
            hostMatches(host, "x.com") || hostMatches(host, "twitter.com") -> path.contains("/status/")
            hostMatches(host, "threads.net") -> path.contains("/post/")
            hostMatches(host, "tiktok.com") -> path.contains("/video/")
            hostMatches(host, "open.spotify.com") -> segments.size >= 2
            // Google Docs/Slides/Sheets/Forms/Drive/AI Studio/Gemini specific items & generic deep web pages.
            else -> segments.isNotEmpty() || (query.isNotBlank() && query.contains("="))
        }
    }

    /**
     * Normalizes a safe http/https URL into its canonical deep-linkable form while stripping
     * noisy tracking parameters and preserving all content IDs (v, list, t, story_fbid, fbid, id).
     */
    fun cleanCanonicalUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.trimEnd('.', ',', ';', ')', ']', '!')?.takeIf { it.isNotBlank() } ?: return null
        if (trimmed.contains("…") || trimmed.endsWith("...")) return null
        val withScheme = when {
            isSafeWebUrl(trimmed) -> trimmed
            bareDomainUrlRegex.matches(trimmed) -> "https://$trimmed"
            !trimmed.contains(' ') && genericBareHostRegex.matches(trimmed) -> "https://$trimmed"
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
        val hint = requiredDomainHint?.lowercase()
        for (raw in texts) {
            val httpMatch = httpUrlRegex.find(raw)?.value
            val candidate = httpMatch
                ?: bareDomainUrlRegex.find(raw)?.value?.let { "https://$it" }
                ?: genericBareHostInTextRegex.find(raw)?.value?.let { "https://$it" }
                ?: continue
            val lower = candidate.lowercase()
            if (hint != null && !lower.contains(hint)) continue
            if (lower.contains("…") || lower.endsWith("...")) continue
            val cleaned = cleanCanonicalUrl(candidate) ?: continue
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
            ?: genericBareHostInTextRegex.find(rawText)?.value?.let { "https://$it" }
            ?: return null
        return cleanCanonicalUrl(match)
    }

    /**
     * Extracts ANY safe web URL and maps known social/Google hosts to their exact app label.
     * For general websites (blogs, docs, GitHub, etc.), the returned label is null so callers
     * can attach it to the most recent browser/page item.
     */
    fun extractShareableAnyUrl(rawText: String?): Pair<String, String?>? {
        val url = extractExactAttachableUrl(rawText) ?: return null
        val social = extractShareableSocialUrl(url)
        if (social != null) return social.first to social.second
        val googleLabel = GoogleAppNameResolver.resolveFromUrl(url)
        return url to googleLabel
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
        val host = parsedHostOrNull(url) ?: return null
        return when {
            hostMatches(host, "instagram.com") -> url to "Instagram"
            hostMatches(host, "pinterest.com") || Regex("""^(?:[a-z]{2}\.)?pinterest\.[a-z.]+$""").matches(host) || hostMatches(host, "pin.it") -> url to "Pinterest"
            hostMatches(host, "youtube.com") || hostMatches(host, "youtu.be") -> url to "YouTube"
            hostMatches(host, "linkedin.com") || hostMatches(host, "lnkd.in") -> url to "LinkedIn"
            hostMatches(host, "facebook.com") || hostMatches(host, "fb.watch") || hostMatches(host, "fb.com") -> url to "Facebook"
            hostMatches(host, "reddit.com") || hostMatches(host, "redd.it") -> url to "Reddit"
            hostMatches(host, "x.com") || hostMatches(host, "twitter.com") -> url to "X"
            hostMatches(host, "threads.net") -> url to "Threads"
            hostMatches(host, "tiktok.com") -> url to "TikTok"
            hostMatches(host, "open.spotify.com") -> url to "Spotify"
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

        val contentParts = when (appLabel) {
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

        // Preserve BOTH typed searchWords and captured title/author/caption instead of returning early.
        val parts = (listOfNotNull(cleanSearch?.take(90)) + contentParts)
            .filter { it.isNotBlank() }

        val deduped = mutableListOf<String>()
        for (part in parts) {
            val lowerPart = part.lowercase()
            if (deduped.any { it.lowercase() == lowerPart || it.lowercase().contains(lowerPart) }) continue
            deduped.add(part)
        }

        val joined = deduped
            .joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return joined.takeIf { it.isNotBlank() }?.take(160)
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

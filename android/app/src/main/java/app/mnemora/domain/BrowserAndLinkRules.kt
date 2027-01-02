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

data class StreamingMediaInfo(
    val cleanTitle: String,
    val mediaType: String, // "movie" | "series"
    val season: Int? = null,
    val episode: Int? = null,
    val year: Int? = null,
    val displaySubtitle: String? = null,
)

object BrowserAndLinkRules {

    private val handleRegex = Regex("""^[A-Za-z0-9._-]{2,40}$""")
    private val httpUrlRegex = Regex("""https?://[^\s"'<>]+""")
    private val bareDomainUrlRegex = Regex(
        """(?<![@\w])(?:www\.|m\.)?(youtube\.com|youtu\.be|instagram\.com|facebook\.com|fb\.watch|linkedin\.com|lnkd\.in|pinterest\.[a-z.]+|pin\.it|reddit\.com|redd\.it|x\.com|twitter\.com|threads\.net|tiktok\.com|open\.spotify\.com)/[^\s"'<>]+""",
        RegexOption.IGNORE_CASE,
    )
    private val genericBareHostRegex = Regex(
        """^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:com|org|net|edu|gov|io|ai|dev|app|co|in|uk|de|fr|jp|me|tv|gg|new|so|sh|xyz|info|biz|studio|google|cloud|pages|site|cc|ws|to|pro|live|watch|stream|club|online|video|mov|plus)(?:/[^\s"'<>]*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val genericBareHostInTextRegex = Regex(
        """(?<![@\w/])(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:com|org|net|edu|gov|io|ai|dev|app|co|in|uk|de|fr|jp|me|tv|gg|new|so|sh|xyz|info|biz|studio|google|cloud|pages|site|cc|ws|to|pro|live|watch|stream|club|online|video|mov|plus)/[^\s"'<>]+""",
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

    /** Returns a compact readable domain label (e.g. "youtube.com", "aistudio.google.com"). */
    fun extractDomainLabel(rawUrl: String?): String? = parsedHostOrNull(rawUrl)

    /**
     * Breaks an exact URL into searchable tokens (host, path slugs, IDs, video ID, query IDs)
     * so users can search by link, domain, slug, or video/post ID.
     */
    fun extractSearchTokensFromUrl(rawUrl: String?): String {
        val clean = rawUrl?.trim()?.takeIf { it.isNotBlank() && isSafeWebUrl(it) } ?: return ""
        val uri = runCatching { URI(clean) }.getOrNull() ?: return clean.lowercase()
        val parts = mutableListOf<String>()
        uri.host?.lowercase()?.removePrefix("www.")?.let { host ->
            parts += host
            parts.addAll(host.split('.').filter { it.length >= 2 && it !in setOf("com", "org", "net", "www", "in", "co", "io") })
        }
        uri.rawPath.orEmpty()
            .split('/', '-', '_', '.')
            .map { it.lowercase().trim() }
            .filter { it.length >= 2 && it !in setOf("watch", "reel", "reels", "shorts", "posts", "comments", "status", "pin", "www") }
            .let { parts.addAll(it) }
        extractYouTubeVideoId(clean)?.let { parts += it.lowercase() }
        uri.rawQuery.orEmpty().split('&').forEach { pair ->
            val key = pair.substringBefore('=').lowercase()
            val value = pair.substringAfter('=', "")
            if (key in setOf("v", "list", "id", "fbid", "story_fbid", "q", "search_query", "keywords") && value.length >= 2) {
                val decoded = runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)
                parts += decoded.lowercase()
            }
        }
        return parts.distinct().joinToString(" ")
    }

    private val streamingKeywords = listOf(
        "netmirror", "netflix", "primevideo", "prime video", "amazon.avod",
        "hotstar", "jiohotstar", "jiocinema", "zee5", "sonyliv", "crunchyroll",
        "stremio", "mxtech.videoplayer", "mx player", "videolan.vlc", "vlc",
        "plex", "appletv", "apple tv", "hulu", "max", "hbomax", "peacock",
        "paramountplus", "tubi", "mubi", "moviebox", "castle", "pikashow",
        "cinema", "movie", "movies", "filmy", "ottplay",
    )

    private val streamingNoiseExact = setOf(
        "play", "pause", "resume", "watch now", "watch", "trailer", "trailers",
        "trailers & more", "more like this", "episodes", "episodes & more",
        "my list", "watchlist", "add to watchlist", "added to watchlist",
        "download", "downloaded", "share", "rate", "like", "dislike",
        "skip intro", "skip recap", "next episode", "audio & subtitles",
        "audio and subtitles", "subtitles", "captions", "settings", "quality",
        "speed", "lock", "unlock", "fullscreen", "cast", "back", "close",
        "search", "home", "movies", "series", "tv shows", "shows", "new & hot",
        "profile", "account", "more", "menu", "hd", "fhd", "uhd", "4k",
        "1080p", "720p", "480p", "hdr", "dolby", "atmos", "multi audio",
        "hindi", "english", "tamil", "telugu", "malayalam", "korean", "japanese",
        "dual audio", "dubbed", "sub", "dub", "overview", "cast & crew", "details",
        "continue watching", "trending now", "top 10", "recently added",
        "you may also like", "similar", "seasons", "season", "info",
    )

    private val seasonEpisodeRegex = Regex(
        """(?:\bS(\d{1,2})\s*[.:·-]?\s*E(\d{1,3})\b|\bSeason\s*(\d{1,2})\s*[,·:\-\s]*Ep(?:isode)?\.?\s*(\d{1,3})\b)""",
        RegexOption.IGNORE_CASE,
    )
    private val episodeOnlyRegex = Regex("""\b(?:Ep(?:isode)?\.?\s*)(\d{1,3})\b""", RegexOption.IGNORE_CASE)
    private val yearRegex = Regex("""\b(19\d{2}|20[0-3]\d)\b""")
    private val clockTimeRegex = Regex("""^\d{1,2}:\d{2}(?::\d{2})?(?:\s*/\s*\d{1,2}:\d{2}(?::\d{2})?)?$""")
    private val technicalBadgeRegex = Regex("""^(?:\d{3,4}p|4k|uhd|fhd|hd|hdr\d*|dolby(?:\s+atmos)?|u/a(?:\s+\d+\+)?|pg-?13|tv-?[a-z0-9]+|\d+\+)$""", RegexOption.IGNORE_CASE)

    fun isStreamingPackageOrLabel(packageName: String?, appLabel: String?): Boolean {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        val label = appLabel?.trim()?.lowercase().orEmpty()
        if (pkg.isBlank() && label.isBlank()) return false
        // Avoid matching unrelated packages containing generic "max"
        if (pkg.contains("netmirror") || label.contains("netmirror")) return true
        val exactOrStrong = listOf(
            "netflix", "primevideo", "prime video", "amazon.avod", "hotstar",
            "jiohotstar", "jiocinema", "zee5", "sonyliv", "crunchyroll",
            "stremio", "mxtech.videoplayer", "mx player", "videolan.vlc",
            "plexapp", "appletv", "apple tv", "hulu", "hbomax", "peacock",
            "paramountplus", "tubi", "mubi", "moviebox", "pikashow", "ottplay",
        )
        if (exactOrStrong.any { pkg.contains(it) || label.contains(it) }) return true
        return label in setOf("vlc", "max", "plex") || streamingKeywords.any { kw ->
            kw != "max" && kw != "cinema" && kw != "movie" && kw != "movies" && (pkg.contains(kw) || label.contains(kw))
        }
    }

    /**
     * Extracts clean movie or series title, season/episode, and year from visible streaming-app lines
     * while stripping player controls, resolution badges, and clock timestamps.
     */
    fun parseMovieOrSeriesDetails(
        rawLines: List<String>,
        fallbackTitle: String? = null,
        url: String? = null,
        appLabel: String? = null,
    ): StreamingMediaInfo? {
        val lines = rawLines
            .flatMap { it.lines() }
            .map { it.trim() }
            .filter { it.isNotBlank() }

        var season: Int? = null
        var episode: Int? = null
        var year: Int? = null
        val appLower = appLabel?.trim()?.lowercase().orEmpty()

        for (line in lines.take(40)) {
            if (season == null && episode == null) {
                val se = seasonEpisodeRegex.find(line)
                if (se != null) {
                    season = (se.groupValues[1].ifBlank { se.groupValues[3] }).toIntOrNull()
                    episode = (se.groupValues[2].ifBlank { se.groupValues[4] }).toIntOrNull()
                }
            }
            if (episode == null) {
                val ep = episodeOnlyRegex.find(line)
                if (ep != null) {
                    episode = ep.groupValues[1].toIntOrNull()
                }
            }
            if (year == null) {
                val ym = yearRegex.find(line)
                if (ym != null && !clockTimeRegex.matches(line)) {
                    year = ym.groupValues[1].toIntOrNull()
                }
            }
        }

        val cleanedCandidates = (lines + listOfNotNull(fallbackTitle))
            .map { it.trim() }
            .filter { line ->
                val lower = line.lowercase()
                line.length in 2..90 &&
                    lower !in streamingNoiseExact &&
                    lower != appLower &&
                    !lower.startsWith("watch ") &&
                    !lower.startsWith("playing ") &&
                    !lower.startsWith("skip ") &&
                    !lower.contains("http://") &&
                    !lower.contains("https://") &&
                    !clockTimeRegex.matches(line) &&
                    !technicalBadgeRegex.matches(line) &&
                    !lower.matches(Regex("""^\d+\s*(?:h|hr|hrs|m|min|mins|s|sec)\b.*""")) &&
                    !lower.matches(Regex("""^(?:season|episode|ep\.?)\s*\d+$""")) &&
                    !lower.matches(Regex("""^s\d+\s*e\d+$""")) &&
                    !lower.matches(Regex("""^\d{4}$""")) &&
                    !lower.contains("subtitles") &&
                    !lower.contains("audio track") &&
                    !lower.contains("tap to ")
            }
            .map { line ->
                line.replace(seasonEpisodeRegex, " ")
                    .replace(Regex("""\s*\((?:19|20)\d{2}\)\s*"""), " ")
                    .replace(Regex("""\s*[-–|·•]\s*(?:NetMirror|Netflix|Prime Video|Hotstar|JioHotstar|JioCinema|Zee5|SonyLIV|Crunchyroll|Stremio|IMDb)\s*$""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s*\|\s*(?:HD|FHD|4K|1080p|720p|Hindi|English|Dual Audio).*$""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s+"""), " ")
                    .trim(' ', '-', '–', '|', '·', '•', ':')
            }
            .filter { it.length >= 2 && it.lowercase() !in streamingNoiseExact && it.lowercase() != appLower }

        val bestTitle = cleanedCandidates.firstOrNull()
            ?: url?.let { extractSlugTitleFromUrl(it) }
            ?: fallbackTitle?.trim()?.takeIf { it.length >= 2 }
            ?: return null

        val lowerAll = lines.joinToString(" ").lowercase()
        val isSeries = season != null || episode != null ||
            lowerAll.contains("episodes") || lowerAll.contains("seasons") ||
            lowerAll.contains("tv series") || lowerAll.contains("web series") ||
            lowerAll.contains("next episode")
        val mediaType = if (isSeries) "series" else "movie"

        val subtitle = buildList {
            if (season != null && episode != null) {
                add("S%02dE%02d".format(season, episode))
            } else if (episode != null) {
                add("Ep $episode")
            }
            year?.let { add(it.toString()) }
        }.joinToString(" · ").takeIf { it.isNotBlank() }

        return StreamingMediaInfo(
            cleanTitle = bestTitle.take(100),
            mediaType = mediaType,
            season = season,
            episode = episode,
            year = year,
            displaySubtitle = subtitle,
        )
    }

    private fun extractSlugTitleFromUrl(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val lastSeg = uri.rawPath.orEmpty().split('/').lastOrNull { it.length >= 3 && !it.all { c -> c.isDigit() } } ?: return null
        return lastSeg.replace('-', ' ').replace('_', ' ').trim().takeIf { it.length >= 3 }
    }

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
            hostMatches(host, "imdb.com") && path.contains("/title/") -> "movie"
            hostMatches(host, "netflix.com") && (path.contains("/title/") || path.contains("/watch/")) -> "movie"
            hostMatches(host, "primevideo.com") && path.contains("/detail/") -> "movie"
            hostMatches(host, "hotstar.com") && (path.contains("/movies/") || path.contains("/shows/")) ->
                if (path.contains("/shows/")) "series" else "movie"
            hostMatches(host, "jiocinema.com") && (path.contains("/movies/") || path.contains("/tv-shows/")) ->
                if (path.contains("/tv-shows/")) "series" else "movie"
            hostMatches(host, "zee5.com") && (path.contains("/movies/") || path.contains("/web-series/")) ->
                if (path.contains("/web-series/")) "series" else "movie"
            hostMatches(host, "sonyliv.com") && (path.contains("/movies/") || path.contains("/shows/")) ->
                if (path.contains("/shows/")) "series" else "movie"
            hostMatches(host, "crunchyroll.com") && path.contains("/watch/") -> "series"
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
    fun buildSearchUrl(appLabel: String, queryText: String?, contentType: String? = null): String? {
        val q = queryText?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val encoded = URLEncoder.encode(q, StandardCharsets.UTF_8.name())
        val isMovieOrSeries = contentType in setOf("movie", "series") || isStreamingPackageOrLabel(null, appLabel)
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
            else -> if (isMovieOrSeries) {
                val mediaHint = if (contentType == "series") "+series" else "+movie"
                "https://www.imdb.com/find/?q=$encoded"
                    .takeIf { q.length <= 80 }
                    ?: "https://www.google.com/search?q=$encoded$mediaHint"
            } else {
                "https://www.google.com/search?q=$encoded"
            }
        }
    }

    /** JustWatch / Google streaming lookup fallback URL for movies & series. */
    fun buildStreamingLookupUrl(queryText: String?, contentType: String? = null): String? {
        val q = queryText?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val suffix = when (contentType) {
            "series" -> " web series where to watch"
            "movie" -> " movie where to watch"
            else -> " watch online"
        }
        val encoded = URLEncoder.encode(q + suffix, StandardCharsets.UTF_8.name())
        return "https://www.google.com/search?q=$encoded"
    }

    /**
     * Clear, honest button label describing how Mnemora will jump to the exact captured content.
     */
    fun findActionLabel(appLabel: String, contentType: String?): String = when {
        contentType == "movie" -> "Find exact movie in $appLabel"
        contentType == "series" -> "Find exact series in $appLabel"
        appLabel == "YouTube" -> if (contentType == "reel") "Find exact Short in YouTube" else "Find exact video in YouTube"
        appLabel == "WhatsApp" -> "Find exact chat in WhatsApp"
        appLabel == "LinkedIn" -> if (contentType == "profile") "Find profile on LinkedIn" else "Find exact post on LinkedIn"
        appLabel == "Instagram" -> when (contentType) {
            "reel" -> "Find exact reel in Instagram"
            "story" -> "Find exact story in Instagram"
            "ad" -> "Find ad in Instagram"
            else -> "Find exact post in Instagram"
        }
        appLabel == "Facebook" -> when (contentType) {
            "reel" -> "Find exact reel in Facebook"
            "video" -> "Find exact video in Facebook"
            else -> "Find exact post in Facebook"
        }
        appLabel == "Pinterest" -> if (contentType == "story") "Find story in Pinterest" else "Find exact pin in Pinterest"
        appLabel == "Reddit" -> "Find exact post in Reddit"
        appLabel == "Threads" -> "Find exact post in Threads"
        appLabel == "TikTok" -> "Find exact video in TikTok"
        appLabel == "Spotify" -> "Find exact track in Spotify"
        isStreamingPackageOrLabel(null, appLabel) -> "Find exact title in $appLabel"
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

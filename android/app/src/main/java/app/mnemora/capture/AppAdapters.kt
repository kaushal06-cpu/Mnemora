package app.mnemora.capture

import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.EngagementMetrics
import app.mnemora.domain.EngagementMetricsRules
import app.mnemora.domain.GoogleAppNameResolver
import app.mnemora.domain.ScreenItemRules

data class AdapterExtraction(
    val appLabel: String,
    val contentType: String, // "video" | "reel" | "story" | "post" | "ad" | "profile" | "pin" | "page" | "search" | "chat" | "photo" | "item"
    val title: String?,
    val caption: String?,
    val folder: String?,
    val accountOrChat: String?,
    val urlOrDeepLink: String?,
    val linkOrigin: String?, // "chrome_bar" | "chrome_bar_partial" | "profile_handle" | "not_captured" | null
    val searchQuery: String?,
    val isIncognito: Boolean = false,
    val uncertain: Boolean = false,
    val engagement: EngagementMetrics? = null,
)

interface AppAdapter {
    val packageNames: Set<String>
    val appLabel: String
    fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction
    fun extract(
        visibleTexts: List<String>,
        viewIds: Map<String, String>,
        activityClassName: String?,
    ): AdapterExtraction = extract(visibleTexts, viewIds)
}

object AppAdapterRegistry {
    private val defaultExcludedPackages = setOf(
        // PhonePe
        "com.phonepe.app",
        "com.phonepe.app.business",
        // Google Pay (India / Tez) and Google Wallet
        "com.google.android.apps.nbu.paisa.user",
        "com.google.android.apps.walletnfcrel",
        // SBI YONO & YONO Lite
        "com.sbi.lotusintouch",
        "com.sbi.sbifreedomplus",
    )

    private val defaultExcludedSubstrings = listOf(
        "bank", "pay", "wallet", "upi", "keepass", "bitwarden", "1password",
        "lastpass", "auth", "authenticator", "otp", "totp"
    )

    private val boilerplateLabels = setOf(
        "home", "search", "profile", "back", "share", "like", "comment",
        "comments", "save", "follow", "following", "subscribe", "subscribed",
        "more", "menu", "close", "done", "ok", "cancel", "notifications",
        "reels", "shorts", "explore", "shop", "inbox", "create",
        "null", "undefined", "none", "true", "false", "n/a",
        "original audio", "audio", "send", "repost", "reply", "next", "prev",
        "go back", "navigate up", "more options", "double tap to like",
        "type a message", "message", "voice message", "attach", "camera",
        "call", "video call", "status", "updates", "communities", "chats",
        "connect", "network", "jobs", "post", "my network",
        "today", "yesterday", "unread", "pinned", "archived", "muted",
        "encrypted", "end-to-end encrypted", "forwarded", "edited", "deleted",
        "missed voice call", "missed video call", "typing", "typing...", "typing…",
        "online", "last seen", "suggested for you", "public", "see more", "...more",
        "write a comment...", "write a comment…", "add a comment...", "add a comment…",
        "see translation", "reposted", "visible to anyone", "1st", "2nd", "3rd", "3rd+",
        "remix", "clip", "download", "thanks", "add to queue", "live", "mix",
        "reels and short videos",
    )

    private val noisyScreenItemSubstrings = listOf(
        "launcher", "trebuchet", "nexuslauncher", "miui.home", "oneplus.launcher",
        "oppo.launcher", "coloros.launcher", "smartsidebar", "systemuiplugin",
        "superscreenshot", "screenshot", "com.google.android.tts",
    )

    private val pointerNoiseRegex = Regex("""^pointer\s*,\s*page\s+\d+\s+of\s+\d+$""", RegexOption.IGNORE_CASE)
    private val pureCounterRegex = Regex("""^[\d.,kKmMbB+:\s/•·|-]+$""")
    private val clockLineRegex = Regex("""^\d{1,2}:\d{2}\s*(am|pm)?$""", RegexOption.IGNORE_CASE)

    fun isHomeScreenPackage(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return lower.contains("launcher") || lower.contains("trebuchet") ||
            lower.contains("miui.home") || lower.contains("quickstep")
    }

    fun isNoisyScreenItemPackage(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return noisyScreenItemSubstrings.any { lower.contains(it) }
    }

    private val androidPkgRegex = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$""")

    fun isValidAndroidPackageName(raw: String): Boolean =
        androidPkgRegex.matches(raw.trim())

    fun isAlwaysExcludedPackage(packageName: String): Boolean {
        val lower = packageName.lowercase()
        if (lower in defaultExcludedPackages) return true
        return defaultExcludedSubstrings.any { lower.contains(it) }
    }

    fun isExcludedPackage(packageName: String, userExcluded: Set<String>): Boolean {
        val lower = packageName.lowercase()
        if (lower in defaultExcludedPackages) return true
        if (lower in userExcluded) return true
        return defaultExcludedSubstrings.any { lower.contains(it) }
    }

    val adapters: List<AppAdapter> = listOf(
        galleryAdapter("Gallery", setOf("com.sec.android.gallery3d", "com.miui.gallery", "com.oneplus.gallery", "com.android.gallery3d")),
        galleryAdapter("Google Photos", setOf("com.google.android.apps.photos")),
        chromeAdapter("Chrome", setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")),
        chromeAdapter("Brave", setOf("com.brave.browser")),
        chromeAdapter("Firefox", setOf("org.mozilla.firefox")),
        chromeAdapter("Edge", setOf("com.microsoft.emmx")),
        chromeAdapter("Samsung Internet", setOf("com.sec.android.app.sbrowser")),
        chromeAdapter("Opera", setOf("com.opera.browser")),
        chromeAdapter("DuckDuckGo", setOf("com.duckduckgo.mobile.android")),
        googleSearchAdapter("Google", setOf("com.google.android.googlequicksearchbox")),
        generalAdapter("Gemini", setOf("com.google.android.apps.bard", "com.google.android.apps.gemini")),
        generalAdapter("Google Assistant", setOf("com.google.android.apps.googleassistant")),
        generalAdapter("NotebookLM", setOf("com.google.android.apps.labs.language.tailwind")),
        generalAdapter("Google Go", setOf("com.google.android.apps.searchlite")),
        generalAdapter("Google Slides", setOf("com.google.android.apps.docs.editors.slides", "com.google.android.apps.docs.editors.punch")),
        generalAdapter("Google Docs", setOf("com.google.android.apps.docs.editors.docs", "com.google.android.apps.docs.editors.kix")),
        generalAdapter("Google Sheets", setOf("com.google.android.apps.docs.editors.sheets", "com.google.android.apps.docs.editors.trix")),
        generalAdapter("Google Forms", setOf("com.google.android.apps.docs.editors.forms")),
        generalAdapter("Google Drive", setOf("com.google.android.apps.docs")),
        generalAdapter("Gmail", setOf("com.google.android.gm")),
        generalAdapter("Google Chat", setOf("com.google.android.apps.dynamite")),
        generalAdapter("Google Maps", setOf("com.google.android.apps.maps")),
        generalAdapter("Google Keep", setOf("com.google.android.keep")),
        generalAdapter("Google Calendar", setOf("com.google.android.calendar")),
        generalAdapter("Google Meet", setOf("com.google.android.apps.tachyon", "com.google.android.apps.meetings")),
        generalAdapter("Google Classroom", setOf("com.google.android.apps.classroom")),
        generalAdapter("Google Tasks", setOf("com.google.android.apps.tasks")),
        generalAdapter("Google Fit", setOf("com.google.android.apps.fitness")),
        generalAdapter("Google Home", setOf("com.google.android.apps.chromecast.app")),
        generalAdapter("Google One", setOf("com.google.android.apps.subscriptions.red", "com.google.android.apps.googleone")),
        generalAdapter("Google Cloud", setOf("com.google.android.apps.cloudconsole")),
        generalAdapter("Google TV", setOf("com.google.android.videos")),
        generalAdapter("Files by Google", setOf("com.google.android.apps.nbu.files")),
        generalAdapter("Google Translate", setOf("com.google.android.apps.translate")),
        generalAdapter("Digital Wellbeing", setOf("com.google.android.apps.wellbeing")),
        generalAdapter("Pixel Screenshots", setOf("com.google.android.apps.pixel.agent")),
        generalAdapter("YouTube Music", setOf("com.google.android.apps.youtube.music")),
        generalAdapter("YouTube Studio", setOf("com.google.android.apps.youtube.creator")),
        generalAdapter("YouTube Kids", setOf("com.google.android.apps.youtube.kids")),
        youtubeAdapter("YouTube", setOf("com.google.android.youtube")),
        instagramAdapter("Instagram", setOf("com.instagram.android")),
        threadsAdapter("Threads", setOf("com.instagram.barcelona")),
        facebookAdapter("Facebook", setOf("com.facebook.katana", "com.facebook.lite")),
        pinterestAdapter("Pinterest", setOf("com.pinterest")),
        linkedinAdapter("LinkedIn", setOf("com.linkedin.android")),
        whatsappAdapter("WhatsApp", setOf("com.whatsapp", "com.whatsapp.w4b")),
        chatAdapter("Telegram", setOf("org.telegram.messenger", "org.telegram.messenger.web")),
        redditAdapter("Reddit", setOf("com.reddit.frontpage")),
        xAdapter("X", setOf("com.twitter.android")),
        tiktokAdapter("TikTok", setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")),
        spotifyAdapter("Spotify", setOf("com.spotify.music")),
        chatAdapter("Messenger", setOf("com.facebook.orca")),
        generalAdapter("Google Lens", setOf("com.google.ar.lens", "com.google.android.apps.lens")),
        generalAdapter("Google Earth", setOf("com.google.android.apps.earth")),
        generalAdapter("Google Play Games", setOf("com.google.android.play.games")),
        generalAdapter("Google Arts & Culture", setOf("com.google.android.apps.culturalinstitute")),
        generalAdapter("Chrome Remote Desktop", setOf("com.google.android.apps.chromeremotedesktop")),
        generalAdapter("Snapseed", setOf("com.niksoftware.snapseed")),
        streamingAdapter("Netflix", setOf("com.netflix.mediaclient")),
        streamingAdapter("Prime Video", setOf("com.amazon.avod.thirdpartyclient")),
        streamingAdapter("Hotstar", setOf("in.startv.hotstar")),
        streamingAdapter("JioCinema", setOf("com.jio.media.ondemand")),
        streamingAdapter("Zee5", setOf("com.graymatrix.did")),
        streamingAdapter("SonyLIV", setOf("com.sonyliv")),
        streamingAdapter("Crunchyroll", setOf("com.crunchyroll.crunchyroid")),
        streamingAdapter("Stremio", setOf("com.stremio.one")),
        streamingAdapter("MX Player", setOf("com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.pro")),
        streamingAdapter("VLC", setOf("org.videolan.vlc")),
        generalAdapter("Snapchat", setOf("com.snapchat.android")),
        generalAdapter("Discord", setOf("com.discord")),
        generalAdapter("GitHub", setOf("com.github.android")),
        generalAdapter("Notion", setOf("notion.id")),
        generalAdapter("Quora", setOf("com.quora.android")),
    )

    fun hasCuratedAdapter(packageName: String): Boolean =
        adapters.any { packageName in it.packageNames } ||
            BrowserAndLinkRules.isStreamingPackageOrLabel(packageName, null)

    fun forPackage(packageName: String): AppAdapter {
        adapters.firstOrNull { packageName in it.packageNames }?.let { return it }
        val fallbackLabel = GoogleAppNameResolver.labelForPackage(packageName)
            ?: packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }.ifBlank { "Other" }
        if (BrowserAndLinkRules.isStreamingPackageOrLabel(packageName, fallbackLabel)) {
            val niceLabel = if (packageName.lowercase().contains("netmirror")) "NetMirror" else fallbackLabel
            return streamingAdapter(niceLabel, setOf(packageName))
        }
        return generalAdapter(fallbackLabel, setOf(packageName))
    }

    private fun cleanTexts(texts: List<String>): List<String> = texts
        .map { it.trim() }
        .filter { value ->
            value.length >= 2 &&
                value.lowercase() !in boilerplateLabels &&
                !pointerNoiseRegex.matches(value) &&
                !pureCounterRegex.matches(value) &&
                !clockLineRegex.matches(value) &&
                !EngagementMetricsRules.isEngagementOrUiNoise(value)
        }
        .distinct()

    private fun findByIdContains(
        viewIds: Map<String, String>,
        vararg fragments: String,
        ignoreKeysContaining: List<String> = emptyList(),
    ): String? {
        for (fragment in fragments) {
            val hit = viewIds.entries.firstOrNull { (id, v) ->
                val lowerId = id.lowercase()
                lowerId.contains(fragment.lowercase()) &&
                    ignoreKeysContaining.none { bad -> lowerId.contains(bad) } &&
                    v.isNotBlank() &&
                    v.trim().lowercase() != "null"
            }?.value?.trim()
            if (!hit.isNullOrBlank()) return hit
        }
        return null
    }

    private fun chromeAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction =
            extract(visibleTexts, viewIds, activityClassName = null)

        override fun extract(
            visibleTexts: List<String>,
            viewIds: Map<String, String>,
            activityClassName: String?,
        ): AdapterExtraction {
            val incognito = visibleTexts.any {
                it.contains("you've gone incognito", ignoreCase = true) ||
                    it.contains("incognito tab", ignoreCase = true)
            } || viewIds.keys.any { it.contains("incognito", ignoreCase = true) }
            if (incognito) {
                return AdapterExtraction(
                    appLabel = label,
                    contentType = "page",
                    title = null,
                    caption = null,
                    folder = null,
                    accountOrChat = null,
                    urlOrDeepLink = null,
                    linkOrigin = null,
                    searchQuery = null,
                    isIncognito = true,
                    uncertain = false,
                )
            }
            val rawUrl = findByIdContains(viewIds, "url_bar", "location_bar", "address_bar", "url_field", "mozac_browser_toolbar_url_view")
            val search = if (rawUrl != null && !rawUrl.contains('.') && !rawUrl.contains('/')) rawUrl else null
            val clean = cleanTexts(visibleTexts).filter { it != rawUrl }
            val title = findByIdContains(viewIds, "title") ?: clean.firstOrNull()
            val rawLinkOrigin = rawUrl?.let { ScreenItemRules.classifyChromeUrl(it) } ?: "not_captured"
            val canonicalUrl = if (search != null || rawUrl == null) {
                null
            } else if (rawLinkOrigin == "chrome_bar_partial") {
                rawUrl
            } else {
                BrowserAndLinkRules.cleanCanonicalUrl(rawUrl) ?: rawUrl
            }
            val titleCues = buildList {
                if (!title.isNullOrBlank()) add(title)
                addAll(clean.filter { it != title })
            }
            val exactLabel = GoogleAppNameResolver.resolveExactLabel(
                packageName = pkgs.firstOrNull(),
                fallbackLabel = label,
                url = canonicalUrl,
                visibleTexts = titleCues,
                activityClassName = activityClassName,
            )
            val driveFolder = if (exactLabel == "Google Drive Folder") {
                GoogleAppNameResolver.extractFolderName(clean)
            } else null
            return AdapterExtraction(
                appLabel = exactLabel,
                contentType = if (search != null) "search" else "page",
                title = title,
                caption = null,
                folder = driveFolder,
                accountOrChat = null,
                urlOrDeepLink = canonicalUrl,
                linkOrigin = rawLinkOrigin,
                searchQuery = search,
                uncertain = canonicalUrl == null && title == null,
            )
        }
    }

    private fun googleSearchAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction =
            extract(visibleTexts, viewIds, activityClassName = null)

        override fun extract(
            visibleTexts: List<String>,
            viewIds: Map<String, String>,
            activityClassName: String?,
        ): AdapterExtraction {
            val rawUrl = findByIdContains(viewIds, "url_bar", "location_bar", "address_bar")
            val visibleUrl = rawUrl?.let { BrowserAndLinkRules.cleanCanonicalUrl(it) ?: it }
                ?: BrowserAndLinkRules.extractFirstVisibleUrl(visibleTexts + viewIds.values)
            val search = findByIdContains(viewIds, "search_box", "search_src_text", "googleapp_search_box")
            val clean = cleanTexts(visibleTexts).filter { it != search && it != rawUrl }
            val title = clean.firstOrNull()
            val exactLabel = GoogleAppNameResolver.resolveExactLabel(
                packageName = pkgs.firstOrNull(),
                fallbackLabel = label,
                url = visibleUrl,
                visibleTexts = clean,
                activityClassName = activityClassName,
            )
            val driveFolder = if (exactLabel == "Google Drive Folder") {
                GoogleAppNameResolver.extractFolderName(clean)
            } else null
            return AdapterExtraction(
                appLabel = exactLabel,
                contentType = if (!search.isNullOrBlank()) "search" else "page",
                title = title ?: search,
                caption = clean.getOrNull(1),
                folder = driveFolder,
                accountOrChat = null,
                urlOrDeepLink = visibleUrl,
                linkOrigin = if (visibleUrl != null) "chrome_bar" else "not_captured",
                searchQuery = search,
                uncertain = search == null && title == null,
            )
        }
    }

    private fun youtubeAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_edit_text", "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val keySet = viewIds.keys.map { it.lowercase() }
            val isAd = keySet.any { it.contains("ad_badge") || it.contains("sponsored") } ||
                clean.any { it.equals("Sponsored", ignoreCase = true) || it.equals("Ad", ignoreCase = true) }
            val hasRegularVideoPlayerId = keySet.any {
                it.contains("player_video_title") || it.contains("watch_player") || it.contains("video_player")
            }
            val isShort = !isAd && !hasRegularVideoPlayerId && (
                keySet.any { it.contains("reel") || it.contains("shorts_player") } ||
                    (clean.any { it.equals("Shorts", ignoreCase = true) } && !clean.any { it.endsWith("views", ignoreCase = true) })
                )
            val account = findByIdContains(
                viewIds,
                "reel_player_channel",
                "channel_name",
                "owner_text",
                "channel_handle",
                "byline",
                ignoreKeysContaining = listOf("timestamp", "views", "subscribe"),
            ) ?: clean.firstOrNull { it.startsWith("@") && BrowserAndLinkRules.strictHandleOrNull(it) != null }
            val title = findByIdContains(
                viewIds,
                "reel_player_overlay_title",
                "reel_main_title",
                "reel_player_title",
                "player_video_title",
                "video_title_view",
                "video_title",
                "player_title",
                "title",
                ignoreKeysContaining = listOf("channel", "toolbar", "tab", "timestamp", "subscribe"),
            ) ?: clean.firstOrNull {
                it != account &&
                    it.length >= 6 &&
                    !it.equals("Sponsored", ignoreCase = true) &&
                    !it.equals("Shorts", ignoreCase = true) &&
                    !it.endsWith("views", ignoreCase = true) &&
                    !it.endsWith("ago", ignoreCase = true)
            }
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "youtu",
            )
            val channelUrl = BrowserAndLinkRules.buildOpenAccountUrl("YouTube", account)
            return AdapterExtraction(
                appLabel = label,
                contentType = when {
                    !search.isNullOrBlank() -> "search"
                    isAd -> "ad"
                    isShort -> "reel"
                    else -> "video"
                },
                title = title,
                caption = null,
                folder = null,
                accountOrChat = account,
                urlOrDeepLink = visibleUrl, // Never guess a YouTube video ID; channel handle opens via Open account
                linkOrigin = if (visibleUrl != null) "chrome_bar" else if (channelUrl != null) "not_captured" else "not_captured",
                searchQuery = search, // ONLY real typed search box words; exact open query is built dynamically
                uncertain = title == null && account == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private val igByAuthorRegex = Regex(
        """(?:\d+\s+photos?|photo|video|reel|clip|story|post|carousel)\s+by\s+(@?[A-Za-z0-9._ ]+?)(?:\s+at\s+row\b|\s+on\s+\w+|\s*[,•·]|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val igStoryRegex = Regex(
        """^(@?[A-Za-z0-9._ ]+?)'s\s+story\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun isLikelyInstagramHandle(candidate: String?): Boolean {
        val raw = candidate?.trim()?.removePrefix("@") ?: return false
        if (raw.lowercase() in boilerplateLabels) return false
        if (raw.contains(' ')) return false
        return BrowserAndLinkRules.strictHandleOrNull(raw) != null
    }

    private fun instagramAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "action_bar_search_edit_text", "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != search }

            val keySet = viewIds.keys.map { it.lowercase() }
            val isAd = keySet.any {
                it.contains("sponsored") || it.contains("ad_tag") || it.contains("ad_label")
            } || clean.any {
                it.equals("Sponsored", ignoreCase = true) ||
                    it.startsWith("Paid partnership", ignoreCase = true)
            }
            val isStory = !isAd && (
                keySet.any {
                    it.contains("reel_viewer") ||
                        it.contains("story_") ||
                        it.contains("story_viewer") ||
                        it.contains("reply_composer") ||
                        it.contains("direct_reply")
                } || clean.any {
                    igStoryRegex.containsMatchIn(it) ||
                        it.contains("Send message", ignoreCase = true) ||
                        it.startsWith("Reply to ", ignoreCase = true) ||
                        it.equals("Your story", ignoreCase = true)
                }
                )
            val isReel = !isStory && !isAd && (
                keySet.any { it.contains("clips") || it.contains("reel_player") || it.contains("clips_author") } ||
                    visibleTexts.any { it.startsWith("Reel by ", ignoreCase = true) }
                )
            val isVideo = !isStory && !isReel && visibleTexts.any {
                it.startsWith("Video by ", ignoreCase = true)
            }
            val isProfile = !isStory && !isReel && !isAd && keySet.any {
                it.contains("profile_header") || it.contains("action_bar_title")
            } && clean.any { it.equals("Posts", ignoreCase = true) || it.equals("Followers", ignoreCase = true) }
            val isPost = !isStory && !isReel && !isVideo && !isProfile && !isAd && visibleTexts.any {
                igByAuthorRegex.containsMatchIn(it)
            }

            // 1. Prefer explicit username view IDs (ignoring location / secondary tags like "POLO FOREST").
            val idUsername = findByIdContains(
                viewIds,
                "clips_author_username",
                "profile_header_username",
                "reel_viewer_title",
                "row_feed_photo_profile_name",
                "username",
                ignoreKeysContaining = listOf("location", "secondary", "subtitle", "timestamp", "music"),
            )

            // 2. Parse author name/handle from accessibility labels ("10 photos by Pravin Mali at row 1, column 1").
            val byAuthor = clean.firstNotNullOfOrNull { line ->
                igByAuthorRegex.find(line)?.groupValues?.getOrNull(1)?.trim()
            }
            val storyAuthor = clean.firstNotNullOfOrNull { line ->
                igStoryRegex.find(line)?.groupValues?.getOrNull(1)?.trim()
            }

            // 3. Explicit @handle anywhere in visible text.
            val atHandle = clean.firstOrNull { it.startsWith("@") && isLikelyInstagramHandle(it) }

            val account = when {
                isLikelyInstagramHandle(idUsername) -> idUsername!!.trim()
                atHandle != null -> atHandle.trim()
                isLikelyInstagramHandle(storyAuthor) -> storyAuthor!!.trim()
                isLikelyInstagramHandle(byAuthor) -> byAuthor!!.trim()
                !byAuthor.isNullOrBlank() -> byAuthor
                !storyAuthor.isNullOrBlank() -> storyAuthor
                !idUsername.isNullOrBlank() -> idUsername
                else -> clean.firstOrNull {
                    isLikelyInstagramHandle(it) && (it.contains('_') || it.contains('.') || it.all { ch -> ch.isLowerCase() || ch.isDigit() })
                }
            }?.removePrefix("@")?.takeIf { it.isNotBlank() }

            val handleForUrl = account?.takeIf { isLikelyInstagramHandle(it) }

            val caption = findByIdContains(
                viewIds,
                "clips_caption",
                "caption_text",
                "post_caption",
                "row_feed_comment_textview_layout",
                "caption",
                ignoreKeysContaining = listOf("location", "timestamp", "toggle", "button", "switch", "count"),
            )?.takeUnless { EngagementMetricsRules.isEngagementOrUiNoise(it) } ?: clean.firstOrNull {
                it != account &&
                    it != "@$account" &&
                    !it.equals("Sponsored", ignoreCase = true) &&
                    !it.startsWith("Paid partnership", ignoreCase = true) &&
                    it.length >= 8 &&
                    !it.endsWith("ago", ignoreCase = true) &&
                    !it.contains("at row ", ignoreCase = true)
            }

            val contentType = when {
                !search.isNullOrBlank() -> "search"
                isAd -> "ad"
                isStory -> "story"
                isReel -> "reel"
                isVideo -> "video"
                isProfile -> "profile"
                isPost -> "post"
                else -> "post"
            }

            // Prefer a genuine visible exact Instagram URL; otherwise fall back to strict handle-only profile URL.
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "instagram.com/",
            )
            val profileUrl = handleForUrl?.let { handle ->
                BrowserAndLinkRules.buildOpenAccountUrl("Instagram", handle, contentType)
            }
            val resolvedUrl = visibleUrl ?: profileUrl
            val resolvedOrigin = when {
                visibleUrl != null -> "chrome_bar"
                profileUrl != null -> "profile_handle"
                else -> "not_captured"
            }

            val displayAccount = account?.let { if (isLikelyInstagramHandle(it)) "@$it" else it }

            val titleText = when {
                !search.isNullOrBlank() -> search
                isStory && displayAccount != null -> "Story by $displayAccount"
                isAd && displayAccount != null -> "Ad by $displayAccount"
                isProfile && displayAccount != null -> "$displayAccount profile"
                !caption.isNullOrBlank() -> caption.take(90)
                displayAccount != null -> "${contentType.replaceFirstChar { it.uppercase() }} by $displayAccount"
                else -> clean.firstOrNull()
            }

            return AdapterExtraction(
                appLabel = label,
                contentType = contentType,
                title = titleText,
                caption = caption,
                folder = null,
                accountOrChat = displayAccount,
                urlOrDeepLink = resolvedUrl,
                linkOrigin = resolvedOrigin,
                searchQuery = search,
                uncertain = account == null && caption == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun pinterestAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_src_text", "search_tv")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val keySet = viewIds.keys.map { it.lowercase() }
            val isStory = keySet.any {
                it.contains("story_pin") ||
                    it.contains("idea_pin") ||
                    it.contains("closeup_story") ||
                    it.contains("story_page")
            } || clean.any {
                it.equals("Idea Pin", ignoreCase = true) ||
                    it.equals("Story Pin", ignoreCase = true) ||
                    it.contains("tap to see more", ignoreCase = true)
            }
            val account = findByIdContains(
                viewIds,
                "story_pin_header",
                "pinner_name",
                "creator_name",
                "attribution",
                ignoreKeysContaining = listOf("timestamp", "subtitle"),
            ) ?: clean.firstOrNull { it.startsWith("@") }
            val title = findByIdContains(viewIds, "story_pin_title", "pin_title", "closeup_title", "title")
                ?: clean.firstOrNull { it != account && it.length >= 4 }
            val caption = clean.firstOrNull { it != title && it != account && it.length >= 10 }
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "pin",
            )?.takeIf { it.contains("pinterest.", true) || it.contains("pin.it/", true) }
            val contentType = when {
                !search.isNullOrBlank() -> "search"
                isStory -> "story"
                else -> "pin"
            }
            return AdapterExtraction(
                appLabel = label,
                contentType = contentType,
                title = title,
                caption = caption,
                folder = null,
                accountOrChat = account,
                urlOrDeepLink = visibleUrl, // Never guess Pinterest pin or story links
                linkOrigin = if (visibleUrl != null) "chrome_bar" else "not_captured",
                searchQuery = search,
                uncertain = title == null && caption == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun linkedinAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_bar_text", "search_src_text", "search_box")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val keySet = viewIds.keys.map { it.lowercase() }
            val isAd = clean.any { it.equals("Promoted", ignoreCase = true) }
            val isProfile = keySet.any {
                it.contains("profile_top_card") || it.contains("member_name")
            } && !isAd
            val author = findByIdContains(
                viewIds,
                "feed_render_item_actor_name",
                "actor_name",
                "profile_name",
                "entity_title",
                ignoreKeysContaining = listOf("timestamp", "subtitle", "headline"),
            ) ?: clean.firstOrNull {
                !it.equals("Promoted", ignoreCase = true) &&
                    !it.equals("Follow", ignoreCase = true) &&
                    !it.endsWith("ago", ignoreCase = true) &&
                    it.length in 2..60
            }
            val postText = findByIdContains(
                viewIds,
                "feed_render_item_text",
                "commentary",
                "post_text",
                "description",
                ignoreKeysContaining = listOf("timestamp", "subtitle"),
            ) ?: clean.firstOrNull {
                it != author &&
                    !it.equals("Promoted", ignoreCase = true) &&
                    !it.endsWith("connections", ignoreCase = true) &&
                    !it.endsWith("followers", ignoreCase = true) &&
                    it.length >= 12
            }
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "linkedin.com/",
            ) ?: BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "lnkd.in/",
            )
            val isVideo = !isAd && !isProfile && keySet.any {
                it.contains("video_player") || it.contains("feed_video") || it.contains("media_video")
            }
            val contentType = when {
                !search.isNullOrBlank() -> "search"
                isAd -> "ad"
                isProfile -> "profile"
                isVideo -> "video"
                else -> "post"
            }
            return AdapterExtraction(
                appLabel = label,
                contentType = contentType,
                title = postText?.take(90) ?: author,
                caption = postText,
                folder = null,
                accountOrChat = author,
                urlOrDeepLink = visibleUrl, // Never guess LinkedIn post IDs
                linkOrigin = if (visibleUrl != null) "chrome_bar" else "not_captured",
                searchQuery = search,
                uncertain = author == null && postText == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun whatsappAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_src_text", "search_input", "search_field")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val keySet = viewIds.keys.map { it.lowercase() }
            val lowerClean = clean.map { it.lowercase() }
            val isCommunity = keySet.any {
                it.contains("community") || it.contains("subgroup") || it.contains("announcement")
            } || lowerClean.any {
                it == "communities" || it == "announcements" || it.contains("community announcement")
            }
            val isChannel = !isCommunity && (
                keySet.any { it.contains("newsletter") || it.contains("channel_") } ||
                    lowerClean.any { it == "channels" || it == "following" || it == "find channels" }
                )
            val isStatus = !isCommunity && !isChannel && (
                keySet.any { it.contains("status_list") || it.contains("updates_tab") || it.contains("status_playback") } ||
                    lowerClean.any { it == "status" || it == "updates" }
                )
            val contact = findByIdContains(
                viewIds,
                "conversation_contact_name",
                "conversations_row_contact_name",
                "newsletter_name",
                "channel_name",
                "community_name",
                "group_name",
                "toolbar_title",
                "chat_title",
                ignoreKeysContaining = listOf("status", "subtitle", "date", "time"),
            ) ?: clean.firstOrNull {
                it.length in 2..60 &&
                    !it.startsWith("last seen ", ignoreCase = true) &&
                    !it.endsWith(" messages", ignoreCase = true) &&
                    it.lowercase() !in setOf("whatsapp", "communities", "updates", "channels", "following", "chats", "calls")
            }

            val messageSnippet = findByIdContains(
                viewIds,
                "message_text",
                "single_msg_tv",
                "conversations_row_message",
                ignoreKeysContaining = listOf("date", "time", "status", "count"),
            ) ?: clean.lastOrNull {
                it != contact &&
                    it.length >= 3 &&
                    !it.equals("last seen", ignoreCase = true) &&
                    !it.startsWith("last seen ", ignoreCase = true) &&
                    !it.equals("online", ignoreCase = true) &&
                    !it.equals("typing…", ignoreCase = true) &&
                    !it.equals("typing...", ignoreCase = true) &&
                    !it.equals("reacted", ignoreCase = true) &&
                    it != "✓" && it != "✓✓"
            }

            val contentType = when {
                !search.isNullOrBlank() -> "search"
                isCommunity -> "community"
                isChannel -> "channel"
                isStatus -> "status"
                else -> "chat"
            }
            return AdapterExtraction(
                appLabel = label,
                contentType = contentType,
                title = contact,
                caption = messageSnippet?.take(200),
                folder = if (isCommunity) "Communities" else if (isChannel || isStatus) "Updates" else null,
                accountOrChat = contact,
                urlOrDeepLink = null, // Never guess a phone number or wa.me link
                linkOrigin = "not_captured",
                searchQuery = search,
                uncertain = contact == null,
            )
        }
    }

    private fun chatAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_src_text", "search_field")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val chatName = findByIdContains(viewIds, "conversation_contact_name", "toolbar_title", "chat_title")
                ?: clean.firstOrNull()
            val snippet = clean.lastOrNull { it != chatName && it.length >= 4 }
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "chat",
                title = chatName,
                caption = snippet?.take(200),
                folder = null,
                accountOrChat = chatName,
                urlOrDeepLink = null,
                linkOrigin = "not_captured",
                searchQuery = search,
                uncertain = chatName == null,
            )
        }
    }

    private fun redditAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_src_text", "search")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val subreddit = clean.firstOrNull { it.startsWith("r/", ignoreCase = true) || it.startsWith("u/", ignoreCase = true) }
            val title = findByIdContains(viewIds, "post_title", "title")
                ?: clean.firstOrNull { it != subreddit && it.length >= 6 }
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "reddit.com/",
            ) ?: BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "redd.it/",
            )
            val keySet = viewIds.keys.map { it.lowercase() }
            val isVideo = keySet.any { it.contains("video_player") || it.contains("media_video") || it.contains("player_view") }
            return AdapterExtraction(
                appLabel = label,
                contentType = when {
                    !search.isNullOrBlank() -> "search"
                    isVideo -> "video"
                    subreddit != null -> "post"
                    else -> "page"
                },
                title = title,
                caption = clean.firstOrNull { it != title && it != subreddit && it.length >= 12 },
                folder = null,
                accountOrChat = subreddit,
                urlOrDeepLink = visibleUrl,
                linkOrigin = if (visibleUrl != null) "chrome_bar" else "not_captured",
                searchQuery = search,
                uncertain = title == null && subreddit == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun xAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "query_view", "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val handle = clean.firstOrNull { it.startsWith("@") }
            val caption = findByIdContains(viewIds, "tweet_text", "text")
                ?: clean.firstOrNull { it != handle && it.length >= 8 }
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "x.com/",
            ) ?: BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "twitter.com/",
            )
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "post",
                title = caption?.take(90),
                caption = caption,
                folder = null,
                accountOrChat = handle,
                urlOrDeepLink = visibleUrl,
                linkOrigin = if (visibleUrl != null) "chrome_bar" else "not_captured",
                searchQuery = search,
                uncertain = handle == null && caption == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun facebookAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_src_text", "search_edit_text", "search_box")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val keySet = viewIds.keys.map { it.lowercase() }
            val isAd = clean.any { it.equals("Sponsored", ignoreCase = true) }
            val isStory = !isAd && keySet.any { it.contains("story_viewer") || it.contains("stories_viewer") }
            val isReel = !isAd && !isStory && (
                keySet.any { it.contains("reel_player") || it.contains("reels_viewer") || it.contains("clips") } ||
                    visibleTexts.any { it.startsWith("Reel by ", ignoreCase = true) }
                )
            val isVideo = !isAd && !isStory && !isReel && keySet.any {
                it.contains("video_player") || it.contains("watch_player")
            }
            val author = findByIdContains(viewIds, "author_name", "actor_name", "profile_name", ignoreKeysContaining = listOf("timestamp", "subtitle"))
                ?: clean.firstOrNull { it.length in 2..60 && !it.equals("Sponsored", true) && !it.endsWith("ago", true) }
            val caption = findByIdContains(viewIds, "story_message", "post_text", "caption", "description")
                ?: clean.firstOrNull { it != author && it.length >= 12 && !it.equals("Sponsored", true) }
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "facebook.com/",
            ) ?: BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "fb.watch/",
            )
            val contentType = when {
                !search.isNullOrBlank() -> "search"
                isAd -> "ad"
                isStory -> "story"
                isReel -> "reel"
                isVideo -> "video"
                else -> "post"
            }
            return AdapterExtraction(
                appLabel = label,
                contentType = contentType,
                title = caption?.take(90) ?: author,
                caption = caption,
                folder = null,
                accountOrChat = author,
                urlOrDeepLink = visibleUrl,
                linkOrigin = if (visibleUrl != null) "chrome_bar" else "not_captured",
                searchQuery = search,
                uncertain = author == null && caption == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun threadsAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_edit_text", "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val handle = clean.firstOrNull { it.startsWith("@") && BrowserAndLinkRules.strictHandleOrNull(it) != null }
                ?: findByIdContains(viewIds, "username", "author_name")
            val caption = findByIdContains(viewIds, "text_post", "caption", "post_text")
                ?: clean.firstOrNull { it != handle && it.length >= 8 }
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "threads.net/",
            )
            val profileUrl = handle?.let { BrowserAndLinkRules.buildOpenAccountUrl("Threads", it) }
            val resolvedUrl = visibleUrl ?: profileUrl
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "post",
                title = caption?.take(90) ?: handle,
                caption = caption,
                folder = null,
                accountOrChat = handle,
                urlOrDeepLink = resolvedUrl,
                linkOrigin = when {
                    visibleUrl != null -> "chrome_bar"
                    profileUrl != null -> "profile_handle"
                    else -> "not_captured"
                },
                searchQuery = search,
                uncertain = handle == null && caption == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun tiktokAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_edit_text", "search_src_text", "et_search_kw")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val handle = clean.firstOrNull { it.startsWith("@") && BrowserAndLinkRules.strictHandleOrNull(it) != null }
                ?: findByIdContains(viewIds, "title", "author", "nickname")
            val caption = findByIdContains(viewIds, "desc", "caption")
                ?: clean.firstOrNull { it != handle && it.length >= 8 }
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "tiktok.com/",
            )
            val profileUrl = handle?.takeIf { BrowserAndLinkRules.strictHandleOrNull(it) != null }
                ?.let { BrowserAndLinkRules.buildOpenAccountUrl("TikTok", it) }
            val resolvedUrl = visibleUrl ?: profileUrl
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "reel",
                title = caption?.take(90) ?: handle,
                caption = caption,
                folder = null,
                accountOrChat = handle,
                urlOrDeepLink = resolvedUrl,
                linkOrigin = when {
                    visibleUrl != null -> "chrome_bar"
                    profileUrl != null -> "profile_handle"
                    else -> "not_captured"
                },
                searchQuery = search,
                uncertain = handle == null && caption == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun spotifyAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "query", "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val title = findByIdContains(viewIds, "track_title", "title", "song_title")
                ?: clean.firstOrNull { it.length >= 2 }
            val artist = findByIdContains(viewIds, "subtitle", "artist", "creator")
                ?: clean.getOrNull(1)
            val visibleUrl = BrowserAndLinkRules.extractFirstVisibleUrl(
                texts = visibleTexts + viewIds.values,
                requiredDomainHint = "open.spotify.com/",
            )
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "video",
                title = title,
                caption = null,
                folder = null,
                accountOrChat = artist,
                urlOrDeepLink = visibleUrl,
                linkOrigin = if (visibleUrl != null) "chrome_bar" else "not_captured",
                searchQuery = search,
                uncertain = title == null && artist == null,
            )
        }
    }

    private fun galleryAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val clean = cleanTexts(visibleTexts)
            val filenameHint = clean.firstOrNull {
                it.endsWith(".jpg", true) || it.endsWith(".jpeg", true) ||
                    it.endsWith(".png", true) || it.endsWith(".webp", true) ||
                    it.endsWith(".mp4", true)
            }
            val title = filenameHint ?: clean.firstOrNull()
            return AdapterExtraction(
                appLabel = label,
                contentType = "photo",
                title = title,
                caption = null,
                folder = null, // Filled by MediaStore matcher in AccessibilityService
                accountOrChat = null,
                urlOrDeepLink = null,
                linkOrigin = null,
                searchQuery = null,
                uncertain = title == null,
            )
        }
    }

    private fun generalAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction =
            extract(visibleTexts, viewIds, activityClassName = null)

        override fun extract(
            visibleTexts: List<String>,
            viewIds: Map<String, String>,
            activityClassName: String?,
        ): AdapterExtraction {
            val rawUrl = findByIdContains(viewIds, "url_bar", "location_bar", "address_bar")
            val visibleUrl = rawUrl?.let { BrowserAndLinkRules.cleanCanonicalUrl(it) ?: it }
                ?: BrowserAndLinkRules.extractFirstVisibleUrl(visibleTexts + viewIds.values)
            val search = findByIdContains(viewIds, "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != rawUrl && it != search }
            val title = clean.firstOrNull()
            val linkOrigin = when {
                rawUrl != null -> ScreenItemRules.classifyChromeUrl(rawUrl)
                visibleUrl != null -> "chrome_bar"
                else -> null
            }
            val exactLabel = GoogleAppNameResolver.resolveExactLabel(
                packageName = pkgs.firstOrNull(),
                fallbackLabel = label,
                url = visibleUrl,
                visibleTexts = clean,
                activityClassName = activityClassName,
            )
            val driveFolder = if (exactLabel == "Google Drive Folder") {
                GoogleAppNameResolver.extractFolderName(clean)
            } else null
            return AdapterExtraction(
                appLabel = exactLabel,
                contentType = if (!search.isNullOrBlank()) "search" else "item",
                title = title,
                caption = clean.getOrNull(1),
                folder = driveFolder,
                accountOrChat = null,
                urlOrDeepLink = visibleUrl,
                linkOrigin = linkOrigin,
                searchQuery = search,
                uncertain = visibleUrl == null && title == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }

    private fun streamingAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val rawUrl = findByIdContains(viewIds, "url_bar", "location_bar", "address_bar")
            val visibleUrl = rawUrl?.let { BrowserAndLinkRules.cleanCanonicalUrl(it) ?: it }
                ?: BrowserAndLinkRules.extractFirstVisibleUrl(visibleTexts + viewIds.values)
            val search = findByIdContains(viewIds, "search_src_text", "search_edit", "search_box")
            val parsed = BrowserAndLinkRules.parseMovieOrSeriesDetails(
                rawLines = visibleTexts,
                fallbackTitle = cleanTexts(visibleTexts).firstOrNull { it != search && it != rawUrl },
                url = visibleUrl,
                appLabel = label,
            )
            val linkOrigin = when {
                rawUrl != null -> ScreenItemRules.classifyChromeUrl(rawUrl)
                visibleUrl != null -> "chrome_bar"
                else -> "not_captured"
            }
            val title = parsed?.cleanTitle
            val subtitle = parsed?.displaySubtitle
            val contentType = when {
                !search.isNullOrBlank() && title.isNullOrBlank() -> "search"
                parsed != null -> parsed.mediaType
                else -> "movie"
            }
            return AdapterExtraction(
                appLabel = label,
                contentType = contentType,
                title = title,
                caption = subtitle,
                folder = null,
                accountOrChat = null,
                urlOrDeepLink = visibleUrl,
                linkOrigin = linkOrigin,
                searchQuery = search ?: title,
                uncertain = title == null && visibleUrl == null,
                engagement = EngagementMetricsRules.extractFromLinesAndViewIds(visibleTexts, viewIds).takeUnless { it.isEmpty() },
            )
        }
    }
}

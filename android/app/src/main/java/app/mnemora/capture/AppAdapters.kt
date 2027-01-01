package app.mnemora.capture

import app.mnemora.domain.BrowserAndLinkRules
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
)

interface AppAdapter {
    val packageNames: Set<String>
    val appLabel: String
    fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction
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
        chromeAdapter("Chrome", setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev")),
        googleSearchAdapter("Google", setOf("com.google.android.googlequicksearchbox")),
        youtubeAdapter("YouTube", setOf("com.google.android.youtube")),
        instagramAdapter("Instagram", setOf("com.instagram.android")),
        pinterestAdapter("Pinterest", setOf("com.pinterest")),
        linkedinAdapter("LinkedIn", setOf("com.linkedin.android")),
        whatsappAdapter("WhatsApp", setOf("com.whatsapp", "com.whatsapp.w4b")),
        chatAdapter("Telegram", setOf("org.telegram.messenger", "org.telegram.messenger.web")),
        redditAdapter("Reddit", setOf("com.reddit.frontpage")),
        xAdapter("X", setOf("com.twitter.android")),
    )

    fun forPackage(packageName: String): AppAdapter =
        adapters.firstOrNull { packageName in it.packageNames }
            ?: generalAdapter(packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }.ifBlank { "Other" }, setOf(packageName))

    private fun cleanTexts(texts: List<String>): List<String> = texts
        .map { it.trim() }
        .filter { value ->
            value.length >= 2 &&
                value.lowercase() !in boilerplateLabels &&
                !pointerNoiseRegex.matches(value) &&
                !pureCounterRegex.matches(value) &&
                !clockLineRegex.matches(value)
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
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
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
            val url = findByIdContains(viewIds, "url_bar", "location_bar")
            val search = if (url != null && !url.contains('.') && !url.contains('/')) url else null
            val clean = cleanTexts(visibleTexts).filter { it != url }
            val title = findByIdContains(viewIds, "title") ?: clean.firstOrNull()
            val linkOrigin = url?.let { ScreenItemRules.classifyChromeUrl(it) } ?: "not_captured"
            return AdapterExtraction(
                appLabel = label,
                contentType = if (search != null) "search" else "page",
                title = title,
                caption = null,
                folder = null,
                accountOrChat = null,
                urlOrDeepLink = if (search != null) null else url,
                linkOrigin = linkOrigin,
                searchQuery = search,
                uncertain = url == null && title == null,
            )
        }
    }

    private fun googleSearchAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_box", "search_src_text", "googleapp_search_box")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val title = clean.firstOrNull()
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "page",
                title = title ?: search,
                caption = clean.getOrNull(1),
                folder = null,
                accountOrChat = null,
                urlOrDeepLink = null,
                linkOrigin = "not_captured",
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
            val isShort = !isAd && (
                clean.any { it.equals("Shorts", ignoreCase = true) } ||
                    keySet.any { it.contains("reel") }
                )
            val account = findByIdContains(
                viewIds,
                "reel_player_channel",
                "channel_name",
                "owner_text",
                "channel_handle",
                ignoreKeysContaining = listOf("timestamp", "views", "subscribe"),
            ) ?: clean.firstOrNull { it.startsWith("@") && BrowserAndLinkRules.strictHandleOrNull(it) != null }
            val title = findByIdContains(
                viewIds,
                "reel_player_title",
                "video_title",
                "player_title",
                "title",
                ignoreKeysContaining = listOf("channel", "toolbar", "tab", "timestamp"),
            ) ?: clean.firstOrNull {
                it != account &&
                    it.length >= 6 &&
                    !it.equals("Sponsored", ignoreCase = true) &&
                    !it.endsWith("views", ignoreCase = true)
            }
            val channelUrl = BrowserAndLinkRules.buildOpenAccountUrl("YouTube", account)
            val combinedSearch = search ?: BrowserAndLinkRules.buildExactContentQuery(
                appLabel = label,
                contentType = if (isShort) "reel" else "video",
                title = title,
                accountOrChannel = account,
                caption = null,
                searchWords = null,
            )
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
                urlOrDeepLink = null, // Never guess a YouTube video ID; channel handle opens via Open account
                linkOrigin = if (channelUrl != null) "not_captured" else "not_captured",
                searchQuery = if (!search.isNullOrBlank()) search else combinedSearch,
                uncertain = title == null && account == null,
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
            val isReel = !isStory && (
                keySet.any { it.contains("clips") || it.contains("reel_player") || it.contains("clips_author") } ||
                    visibleTexts.any { it.contains("Original audio", ignoreCase = true) || it.startsWith("Reel by ", ignoreCase = true) }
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
                "row_feed_comment_textview_layout",
                "caption",
                ignoreKeysContaining = listOf("location", "timestamp"),
            ) ?: clean.firstOrNull {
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

            // Build an exact profile/story URL ONLY when we have a real, space-free Instagram handle.
            val profileUrl = handleForUrl?.let { handle ->
                BrowserAndLinkRules.buildOpenAccountUrl("Instagram", handle, contentType)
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
                urlOrDeepLink = profileUrl,
                linkOrigin = if (profileUrl != null) "profile_handle" else "not_captured",
                searchQuery = search,
                uncertain = account == null && caption == null,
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
                urlOrDeepLink = null, // Never guess Pinterest pin or story links
                linkOrigin = "not_captured",
                searchQuery = search,
                uncertain = title == null && caption == null,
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
            val visibleUrl = clean.firstOrNull {
                it.contains("linkedin.com/", ignoreCase = true) && BrowserAndLinkRules.isSafeWebUrl(it)
            }
            val contentType = when {
                !search.isNullOrBlank() -> "search"
                isAd -> "ad"
                isProfile -> "profile"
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
            )
        }
    }

    private fun whatsappAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_src_text", "search_input", "search_field")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val contact = findByIdContains(
                viewIds,
                "conversation_contact_name",
                "conversations_row_contact_name",
                "toolbar_title",
                "chat_title",
                ignoreKeysContaining = listOf("status", "subtitle", "date", "time"),
            ) ?: clean.firstOrNull { it.length in 2..60 }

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
                    !it.equals("typing...", ignoreCase = true)
            }

            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "chat",
                title = contact,
                caption = messageSnippet?.take(200),
                folder = null,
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
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "page",
                title = title,
                caption = clean.firstOrNull { it != title && it != subreddit && it.length >= 12 },
                folder = null,
                accountOrChat = subreddit,
                urlOrDeepLink = null,
                linkOrigin = "not_captured",
                searchQuery = search,
                uncertain = title == null && subreddit == null,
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
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "page",
                title = caption?.take(90),
                caption = caption,
                folder = null,
                accountOrChat = handle,
                urlOrDeepLink = null,
                linkOrigin = "not_captured",
                searchQuery = search,
                uncertain = handle == null && caption == null,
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
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val url = findByIdContains(viewIds, "url_bar")
            val search = findByIdContains(viewIds, "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != url && it != search }
            val title = clean.firstOrNull()
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "item",
                title = title,
                caption = clean.getOrNull(1),
                folder = null,
                accountOrChat = null,
                urlOrDeepLink = url,
                linkOrigin = if (url != null) ScreenItemRules.classifyChromeUrl(url) else null,
                searchQuery = search,
                uncertain = url == null && title == null,
            )
        }
    }
}

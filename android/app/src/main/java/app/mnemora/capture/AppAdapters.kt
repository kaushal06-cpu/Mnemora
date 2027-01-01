package app.mnemora.capture

import app.mnemora.domain.ScreenItemRules

data class AdapterExtraction(
    val appLabel: String,
    val contentType: String, // "video" | "reel" | "pin" | "photo" | "page" | "search" | "chat" | "item"
    val title: String?,
    val caption: String?,
    val folder: String?,
    val accountOrChat: String?,
    val urlOrDeepLink: String?,
    val linkOrigin: String?, // "chrome_bar" | "chrome_bar_partial" | "not_captured" | null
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
    )

    private val noisyScreenItemSubstrings = listOf(
        "launcher", "trebuchet", "nexuslauncher", "miui.home", "oneplus.launcher",
        "oppo.launcher", "coloros.launcher", "smartsidebar", "systemuiplugin",
        "superscreenshot", "screenshot", "com.google.android.tts",
    )

    private val pointerNoiseRegex = Regex("""^pointer\s*,\s*page\s+\d+\s+of\s+\d+$""", RegexOption.IGNORE_CASE)
    private val pureCounterRegex = Regex("""^[\d.,kKmMbB+:\s/•·|-]+$""")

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
        chatAdapter("Telegram", setOf("org.telegram.messenger", "org.telegram.messenger.web")),
        chatAdapter("WhatsApp", setOf("com.whatsapp", "com.whatsapp.w4b")),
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
                !pureCounterRegex.matches(value)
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
            val isShort = clean.any { it.equals("Shorts", ignoreCase = true) } ||
                viewIds.keys.any { it.contains("reel", ignoreCase = true) }
            val account = findByIdContains(viewIds, "channel_name", "owner_text", "reel_player_channel")
                ?: clean.firstOrNull { it.startsWith("@") }
            val title = findByIdContains(viewIds, "title", "reel_player_title")
                ?: clean.firstOrNull { it != account && it.length >= 6 }
            return AdapterExtraction(
                appLabel = label,
                contentType = when {
                    !search.isNullOrBlank() -> "search"
                    isShort -> "reel"
                    else -> "video"
                },
                title = title,
                caption = null,
                folder = null,
                accountOrChat = account,
                urlOrDeepLink = null,
                linkOrigin = "not_captured", // Phase 3 optional YouTube Data API search
                searchQuery = search,
                uncertain = title == null && account == null,
            )
        }
    }

    private val igHandleRegex = Regex("""^[A-Za-z0-9._]{2,30}$""")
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
        return igHandleRegex.matches(raw) && raw.any { it.isLetter() }
    }

    private fun instagramAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "action_bar_search_edit_text", "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != search }

            val keySet = viewIds.keys.map { it.lowercase() }
            val isStory = keySet.any {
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
            val isReel = !isStory && (
                keySet.any { it.contains("clips") || it.contains("reel_player") || it.contains("clips_author") } ||
                    visibleTexts.any { it.contains("Original audio", ignoreCase = true) || it.startsWith("Reel by ", ignoreCase = true) }
                )
            val isVideo = !isStory && !isReel && visibleTexts.any {
                it.startsWith("Video by ", ignoreCase = true)
            }
            val isProfile = !isStory && !isReel && keySet.any {
                it.contains("profile_header") || it.contains("action_bar_title")
            } && clean.any { it.equals("Posts", ignoreCase = true) || it.equals("Followers", ignoreCase = true) }
            val isPost = !isStory && !isReel && !isVideo && !isProfile && visibleTexts.any {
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

            // 2. Also parse author name/handle from accessibility labels ("10 photos by Pravin Mali at row 1, column 1").
            val byAuthor = clean.firstNotNullOfOrNull { line ->
                igByAuthorRegex.find(line)?.groupValues?.getOrNull(1)?.trim()
            }
            val storyAuthor = clean.firstNotNullOfOrNull { line ->
                igStoryRegex.find(line)?.groupValues?.getOrNull(1)?.trim()
            }

            // 3. Explicit @handle anywhere in visible text.
            val atHandle = clean.firstOrNull { it.startsWith("@") && isLikelyInstagramHandle(it) }

            // Choose the most trustworthy creator identifier: exact handle beats plain display name.
            val account = when {
                isLikelyInstagramHandle(idUsername) -> idUsername!!.trim()
                atHandle != null -> atHandle.trim()
                isLikelyInstagramHandle(storyAuthor) -> storyAuthor!!.trim()
                isLikelyInstagramHandle(byAuthor) -> byAuthor!!.trim()
                !byAuthor.isNullOrBlank() -> byAuthor
                !storyAuthor.isNullOrBlank() -> storyAuthor
                !idUsername.isNullOrBlank() -> idUsername
                else -> clean.firstOrNull { isLikelyInstagramHandle(it) && (it.contains('_') || it.contains('.') || it.all { ch -> ch.isLowerCase() || ch.isDigit() }) }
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
                    it.length >= 8 &&
                    !it.endsWith("ago", ignoreCase = true) &&
                    !it.contains("at row ", ignoreCase = true)
            }

            val contentType = when {
                !search.isNullOrBlank() -> "search"
                isStory -> "story"
                isReel -> "reel"
                isVideo -> "video"
                isProfile -> "profile"
                isPost -> "post"
                else -> "post"
            }

            // Build an exact profile/story URL ONLY when we have a real, space-free Instagram handle.
            val profileUrl = handleForUrl?.let { handle ->
                if (contentType == "story") "https://www.instagram.com/stories/$handle/"
                else "https://www.instagram.com/$handle/"
            }

            val displayAccount = account?.let { if (isLikelyInstagramHandle(it)) "@$it" else it }

            val titleText = when {
                !search.isNullOrBlank() -> search
                isStory && displayAccount != null -> "Story by $displayAccount"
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

    private fun chatAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "search_src_text", "search_field")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val chatName = findByIdContains(viewIds, "conversation_contact_name", "toolbar_title", "chat_title")
                ?: clean.firstOrNull()
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "chat",
                title = chatName,
                caption = null,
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

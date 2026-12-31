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
    )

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
        .filter { it.length >= 2 && it.lowercase() !in boilerplateLabels }
        .distinct()

    private fun findByIdContains(viewIds: Map<String, String>, vararg fragments: String): String? {
        for (fragment in fragments) {
            val hit = viewIds.entries.firstOrNull { (id, v) ->
                id.contains(fragment, ignoreCase = true) && v.isNotBlank()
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

    private fun instagramAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val search = findByIdContains(viewIds, "action_bar_search_edit_text", "search_src_text")
            val clean = cleanTexts(visibleTexts).filter { it != search }
            val isReel = viewIds.keys.any { it.contains("clips", ignoreCase = true) || it.contains("reel", ignoreCase = true) } ||
                clean.any { it.contains("Original audio", ignoreCase = true) }
            val account = findByIdContains(viewIds, "row_feed_photo_profile_name", "clips_author_username", "username")
                ?: clean.firstOrNull { it.startsWith("@") || (!it.contains(' ') && it.length in 3..30) }
            val caption = findByIdContains(viewIds, "clips_caption", "row_feed_comment_textview_layout", "caption")
                ?: clean.firstOrNull { it != account && it.length >= 8 }
            return AdapterExtraction(
                appLabel = label,
                contentType = when {
                    !search.isNullOrBlank() -> "search"
                    isReel -> "reel"
                    else -> "photo"
                },
                title = caption?.take(90) ?: account,
                caption = caption,
                folder = null,
                accountOrChat = account,
                urlOrDeepLink = null, // Never guess Instagram links
                linkOrigin = "not_captured",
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
            val account = findByIdContains(viewIds, "pinner_name", "creator_name", "attribution")
                ?: clean.firstOrNull { it.startsWith("@") }
            val title = findByIdContains(viewIds, "pin_title", "closeup_title", "title")
                ?: clean.firstOrNull { it != account && it.length >= 4 }
            val caption = clean.firstOrNull { it != title && it != account && it.length >= 10 }
            return AdapterExtraction(
                appLabel = label,
                contentType = if (!search.isNullOrBlank()) "search" else "pin",
                title = title,
                caption = caption,
                folder = null,
                accountOrChat = account,
                urlOrDeepLink = null, // Never guess Pinterest links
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

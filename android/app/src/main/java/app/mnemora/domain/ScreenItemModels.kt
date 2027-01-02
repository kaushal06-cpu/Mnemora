package app.mnemora.domain

/**
 * Pure JVM model representing an automatically captured screen item
 * (video, reel, pin, photo, page, search, chat, or changed file).
 */
data class ScreenItemRecord(
    val id: String,
    val eventKind: String, // "screen_item" | "file_change"
    val contentType: String, // "video" | "reel" | "pin" | "photo" | "page" | "search" | "chat" | "file" | "item"
    val packageName: String,
    val appLabel: String,
    val title: String?,
    val caption: String?,
    val accountOrChannel: String?,
    val folder: String?,
    val fileName: String?,
    val urlOrDeepLink: String?,
    val linkOrigin: String?, // "chrome_bar" | "chrome_bar_partial" | "browser" | "default_browser" | "youtube_search" | "not_captured"
    val searchWords: String?,
    val startTimeMs: Long,
    val endTimeMs: Long?,
    val timezoneId: String,
    val sourceOrigin: String, // "accessibility" | "media_session" | "mediastore"
    val uniqueImageId: String?,
    val encryptedSnapshotPath: String?,
    val mediaDurationMs: Long?,
    val mediaPositionMs: Long?,
    val skimmed: Boolean,
    val uncertain: Boolean,
    val engagement: EngagementMetrics? = null,
    val postedDateText: String? = null,
) {
    fun durationMs(): Long? {
        val end = endTimeMs ?: return null
        return (end - startTimeMs).coerceAtLeast(0L)
    }
}

object ScreenItemRules {
    const val SKIMMED_THRESHOLD_MS = 3_000L

    fun isSkimmed(startTimeMs: Long, endTimeMs: Long): Boolean =
        (endTimeMs - startTimeMs) in 0L until SKIMMED_THRESHOLD_MS

    /**
     * Starts a new feed/reel/pin item whenever the app, account, caption, title, or URL changes.
     */
    fun isNewItem(
        previousPkg: String?,
        previousSignature: String?,
        newPkg: String,
        newSignature: String,
    ): Boolean {
        if (newSignature.isBlank()) return false
        if (previousPkg != newPkg) return true
        return previousSignature != newSignature
    }

    /**
     * Detects Chrome address-bar partial URLs (missing scheme, ellipsis, or no host dot).
     */
    fun classifyChromeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val hasScheme = trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        val isTruncated = trimmed.contains("…") || trimmed.endsWith("...")
        return if (hasScheme && !isTruncated && trimmed.contains('/')) {
            "chrome_bar"
        } else {
            "chrome_bar_partial"
        }
    }

    fun buildItemSignature(
        appLabel: String,
        title: String?,
        account: String?,
        caption: String?,
        url: String?,
        searchWords: String?,
    ): String = listOf(
        appLabel.trim().lowercase(),
        title.orEmpty().trim().lowercase().take(80),
        account.orEmpty().trim().lowercase().take(48),
        caption.orEmpty().trim().lowercase().take(80),
        url.orEmpty().trim().lowercase().take(120),
        searchWords.orEmpty().trim().lowercase().take(80),
    ).joinToString("|")

    /**
     * Privacy guard: only inspect a window when its own package matches the event package
     * and neither is excluded, system UI, the active keyboard, or Mnemora itself.
     */
    fun shouldInspectWindow(
        eventPackage: String?,
        windowPackage: String?,
        ownPackage: String,
        keyboardPackage: String?,
        isExcluded: (String) -> Boolean,
    ): Boolean {
        if (eventPackage.isNullOrBlank() || windowPackage.isNullOrBlank()) return false
        if (windowPackage != eventPackage) return false
        if (windowPackage == ownPackage || windowPackage == "com.android.systemui") return false
        if (!keyboardPackage.isNullOrBlank() && windowPackage == keyboardPackage) return false
        if (isExcluded(windowPackage)) return false
        return true
    }

    /**
     * Ends the currently open screen item on every app switch, including switches to excluded apps
     * and to Mnemora itself. Ignores transient soft-keyboard popups and systemui overlays.
     */
    fun shouldCloseActiveItemOnAppChange(
        activeItemPackage: String?,
        incomingPackage: String?,
        keyboardPackage: String?,
    ): Boolean {
        if (activeItemPackage.isNullOrBlank() || incomingPackage.isNullOrBlank()) return false
        if (incomingPackage == activeItemPackage) return false
        if (incomingPackage == "com.android.systemui") return false
        if (!keyboardPackage.isNullOrBlank() && incomingPackage == keyboardPackage) return false
        return true
    }

    /**
     * Ranks Accessibility nodes so media areas and primary content are read before small UI chrome
     * within MAX_NODES_PER_PASS.
     */
    fun nodePriorityScore(
        className: String,
        widthPx: Int,
        heightPx: Int,
        hasText: Boolean,
        hasViewId: Boolean,
        hasContentDesc: Boolean,
    ): Int {
        var score = 0
        val area = widthPx.coerceAtLeast(0).toLong() * heightPx.coerceAtLeast(0).toLong()
        val isMediaView = className.contains("VideoView", ignoreCase = true) ||
            className.contains("TextureView", ignoreCase = true) ||
            className.contains("SurfaceView", ignoreCase = true) ||
            className.contains("ImageView", ignoreCase = true)
        val isContainer = className.contains("RecyclerView", ignoreCase = true) ||
            className.contains("ViewPager", ignoreCase = true) ||
            className.contains("WebView", ignoreCase = true) ||
            className.contains("ScrollView", ignoreCase = true)
        if (isMediaView && widthPx >= 120 && heightPx >= 120) score += 100
        if (isContainer) score += 60
        if (hasViewId) score += 25
        if (hasText || hasContentDesc) score += 20
        if (area >= 48_000L) score += 15
        return score
    }
}

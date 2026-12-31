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
}

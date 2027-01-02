package app.mnemora.domain

import java.util.Locale

/**
 * Strict 6-step Exact-Find pipeline shared across all supported apps:
 * 1. OPEN_APP_AND_ACCOUNT — open the app and verify the exact saved account/channel/chat.
 * 2. READ_CONTENT_TYPE — resolve the single allowed section for the saved content type.
 * 3. OPEN_SECTION — navigate strictly to that section only (never search other sections).
 * 4. SHORTLIST_ITEMS — scroll the section and shortlist items (views first where visible).
 * 5. COMPARE_METRICS — compare views, likes, shares, comments, reposts (unknown skipped,
 *    positive growth & K/M/B/lakh/crore accepted) with caption and date tie-breakers.
 * 6. OPEN_AND_VERIFY — open the item and verify account + counts again on the open screen.
 */
enum class ExactFindStep(val stepNumber: Int, val label: String) {
    OPEN_APP_AND_ACCOUNT(1, "Open app and verify account"),
    READ_CONTENT_TYPE(2, "Read saved content type"),
    OPEN_SECTION(3, "Open matching section"),
    SHORTLIST_ITEMS(4, "Shortlist items in section"),
    COMPARE_METRICS(5, "Compare engagement counts"),
    OPEN_AND_VERIFY(6, "Open and verify exact item"),
}

enum class MetricCompareStatus {
    MATCH,
    NEAR_GROWTH,
    MISMATCH,
    UNKNOWN,
}

data class ExactFindScreenSnapshot(
    val visibleTexts: List<String>,
    val orderedLines: List<String> = visibleTexts,
    val viewIds: Map<String, String> = emptyMap(),
    val activityClassName: String? = null,
    val isProfileGrid: Boolean = false,
    val isOpenContentScreen: Boolean = false,
    val isDialogOverlay: Boolean = false,
    val liveEngagement: EngagementMetrics? = null,
    val postedDateText: String? = null,
    val fingerprint: String = "",
)

data class ExactFindMetricComparison(
    val viewsStatus: MetricCompareStatus,
    val likesStatus: MetricCompareStatus,
    val sharesStatus: MetricCompareStatus,
    val commentsStatus: MetricCompareStatus,
    val repostsStatus: MetricCompareStatus,
    val matchedCount: Int,
    val nearGrowthCount: Int,
    val mismatchCount: Int,
    val unknownCount: Int,
    val comparedCount: Int,
    val captionOverlap: Double,
    val captionTokenHits: Int,
    val dateMatched: Boolean,
    val accountVerified: Boolean,
    val score: Double,
    val isCandidateFit: Boolean,
    val rejectionReason: String?,
    val matchedFields: List<String>,
) {
    fun orderedStatuses(): List<Pair<String, MetricCompareStatus>> = listOf(
        "views" to viewsStatus,
        "likes" to likesStatus,
        "shares" to sharesStatus,
        "comments" to commentsStatus,
        "reposts" to repostsStatus,
    )
}

data class ExactFindShortlistItem(
    val fingerprint: String,
    val label: String,
    val captionSnippet: String?,
    val engagement: EngagementMetrics?,
    val postedDateText: String?,
    val rankScore: Double,
)

data class ExactFindLogEntry(
    val timestampMs: Long,
    val step: ExactFindStep,
    val event: String,
    val detail: String,
    val rejectionReason: String? = null,
)

class ExactFindSessionLog(private val maxEntries: Int = 200) {
    private val entries = mutableListOf<ExactFindLogEntry>()

    @Synchronized
    fun record(
        step: ExactFindStep,
        event: String,
        detail: String,
        rejectionReason: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
    ): ExactFindLogEntry {
        val entry = ExactFindLogEntry(
            timestampMs = timestampMs,
            step = step,
            event = event,
            detail = detail,
            rejectionReason = rejectionReason,
        )
        entries.add(entry)
        if (entries.size > maxEntries) {
            entries.removeAt(0)
        }
        return entry
    }

    @Synchronized
    fun snapshot(): List<ExactFindLogEntry> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
    }
}

sealed class ExactFindOutcome {
    data class ExactMatch(
        val candidate: AutoFindCandidateChoice,
        val comparison: ExactFindMetricComparison,
        val verifiedStep: ExactFindStep = ExactFindStep.OPEN_AND_VERIFY,
    ) : ExactFindOutcome()

    data class AmbiguousMatches(
        val candidates: List<AutoFindCandidateChoice>,
        val reason: String,
    ) : ExactFindOutcome()

    data class Failed(
        val step: ExactFindStep,
        val reason: String,
        val closest: AutoFindCandidateChoice? = null,
    ) : ExactFindOutcome()
}

/**
 * Hard safety guard ensuring Auto-Find never likes, comments, shares, follows, subscribes,
 * reposts, reacts, sends, or taps WhatsApp profile photos.
 */
object ExactFindActionSafety {
    private val forbiddenExactLabels = setOf(
        "like", "liked", "unlike", "love", "heart",
        "upvote", "downvote", "react", "reaction", "reactions",
        "comment", "comments", "add comment", "reply", "replies",
        "share", "shares", "send", "forward", "copy link",
        "repost", "reposts", "reshare", "retweet", "reblog",
        "follow", "following", "follow back", "unfollow",
        "subscribe", "subscribed", "unsubscribe",
        "add friend", "connect", "join", "join group",
        "save", "saved", "bookmark", "pin",
        "message", "voice call", "video call", "call",
        "block", "report", "mute", "delete", "remove", "edit",
        "profile photo", "profile picture", "view photo",
    )

    private val forbiddenIdFragments = listOf(
        "like_button", "like_btn", "clips_like", "reel_like", "row_feed_button_like",
        "upvote", "downvote", "reaction_button",
        "comment_button", "comment_btn", "clips_comment", "reel_comment", "row_feed_button_comment",
        "share_button", "share_btn", "direct_share", "clips_share", "reel_share", "send_button", "send_btn",
        "repost_button", "repost_btn", "retweet_button", "reshare_button",
        "follow_button", "follow_btn", "subscribe_button", "subscribe_btn", "join_button",
        "save_button", "bookmark_button", "voice_note_btn",
        "contact_photo", "profile_pic", "quick_contact", "avatar", "photo_preview",
        "composer", "reply_composer", "entry", "comment_composer",
    )

    private val forbiddenTextPrefixes = listOf(
        "like this ", "unlike ", "upvote ", "downvote ",
        "comment on ", "reply to ", "add a comment", "write a comment",
        "share this ", "send to ", "forward to ",
        "repost ", "retweet ", "reshare ",
        "follow ", "subscribe to ", "join ",
        "message ", "call ", "video call ",
    )

    fun isForbiddenInteraction(text: String, desc: String, viewId: String): Boolean {
        val t = text.trim().lowercase(Locale.US)
        val d = desc.trim().lowercase(Locale.US)
        val id = viewId.trim().lowercase(Locale.US)

        if (t in forbiddenExactLabels || d in forbiddenExactLabels) return true
        if (forbiddenTextPrefixes.any { p -> t.startsWith(p) || d.startsWith(p) }) return true
        if (forbiddenIdFragments.any { frag -> id.contains(frag) }) return true
        if (d.contains("profile photo") || d.contains("profile picture")) return true
        return false
    }
}

/**
 * Per-app adapter contract plugged into the shared 6-step pipeline.
 * All view IDs reused here come strictly from identifiers already present in this repo;
 * any layout specifics not yet confirmed via real `adb shell uiautomator dump` XML are listed
 * openly inside [knownLimits].
 */
interface ExactFindAppAdapter {
    val appId: String
    val appLabel: String
    val packageNames: Set<String>
    val usesConversationNavigation: Boolean get() = false
    val knownLimits: List<String>

    /** Returns the SINGLE allowed section for [contentType], or null if this app lacks one. */
    fun strictSectionFor(contentType: String): String?

    fun normalizeAccountName(raw: String?): String?

    fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean

    fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean

    fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean

    fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean
}

object ExactFindAdapterRegistry {
    val instagram: ExactFindAppAdapter = InstagramExactAdapter
    val facebook: ExactFindAppAdapter = FacebookExactAdapter
    val youtube: ExactFindAppAdapter = YouTubeExactAdapter
    val linkedin: ExactFindAppAdapter = LinkedInExactAdapter
    val pinterest: ExactFindAppAdapter = PinterestExactAdapter
    val reddit: ExactFindAppAdapter = RedditExactAdapter
    val whatsapp: ExactFindAppAdapter = WhatsAppExactAdapter

    val all: List<ExactFindAppAdapter> = listOf(
        instagram,
        facebook,
        youtube,
        linkedin,
        pinterest,
        reddit,
        whatsapp,
    )

    fun forApp(packageName: String?, appLabel: String?): ExactFindAppAdapter? {
        val pkg = packageName?.trim()?.lowercase(Locale.US)
        if (!pkg.isNullOrBlank()) {
            all.firstOrNull { adapter -> adapter.packageNames.any { it.lowercase(Locale.US) == pkg } }
                ?.let { return it }
        }
        val label = appLabel?.trim()?.lowercase(Locale.US)
        if (!label.isNullOrBlank()) {
            all.firstOrNull { it.appLabel.equals(label, ignoreCase = true) || it.appId == label }
                ?.let { return it }
        }
        return null
    }
}

private fun defaultNormalizeAccount(raw: String?): String? =
    AutoFindMatcher.normalizeHandle(raw)?.removePrefix("@")?.takeIf { it.length >= 2 }

private fun defaultVerifyAccountHeader(
    targetAccount: String,
    snapshot: ExactFindScreenSnapshot,
    headerIdHints: List<String>,
): Boolean {
    val normTarget = defaultNormalizeAccount(targetAccount) ?: return false
    val compactTarget = normTarget.replace(Regex("""[^a-z0-9]"""), "")

    val headerValues = snapshot.viewIds.entries
        .filter { (id, v) ->
            val lowerId = id.lowercase(Locale.US)
            v.isNotBlank() && headerIdHints.any { lowerId.contains(it) }
        }
        .map { it.value }

    for (raw in headerValues) {
        if (AutoFindMatcher.accountMatchesLabel(targetAccount, raw)) return true
        val normGot = defaultNormalizeAccount(raw)?.replace(Regex("""[^a-z0-9]"""), "").orEmpty()
        if (compactTarget.length >= 3 && normGot == compactTarget) return true
    }

    // Fallback strictly to the top lines (profile toolbar/header area), never deep feed comments.
    val topLines = snapshot.orderedLines.take(8)
    val conflictingHandle = topLines.firstOrNull { line ->
        val m = Regex("""(?<![a-zA-Z0-9._%+-])@[a-zA-Z0-9._]{2,40}""").find(line)?.value
        val clean = m?.removePrefix("@")?.lowercase(Locale.US)
        clean != null && clean != normTarget
    }
    if (conflictingHandle != null && headerValues.isEmpty()) return false

    return topLines.any { line ->
        val cleanLine = line.trim().lowercase(Locale.US)
        cleanLine == normTarget ||
            cleanLine == "@$normTarget" ||
            cleanLine.startsWith("$normTarget ") ||
            cleanLine.startsWith("@$normTarget ")
    }
}

object InstagramExactAdapter : ExactFindAppAdapter {
    override val appId = "instagram"
    override val appLabel = "Instagram"
    override val packageNames = setOf("com.instagram.android")
    override val knownLimits = listOf(
        "Stories are ephemeral and have no profile archive section to reopen reliably.",
        "Some creators hide like counts, and share/repost counts may be hidden depending on app version.",
        "Posts grid shows thumbnails without view counts; Reels grid may show views depending on Instagram build.",
        "View IDs should be re-verified against live adb uiautomator dumps for your installed Instagram version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "reel", "video", "short" -> "Reels"
        "post", "photo", "carousel" -> "Posts"
        "story" -> null
        else -> null
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(
            targetAccount = targetAccount,
            snapshot = snapshot,
            headerIdHints = listOf("profile_header_username", "action_bar_title", "clips_author_username", "row_feed_photo_profile_name"),
        )

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isTabNodeMatchingName(sectionName, text, desc, viewId)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        val keys = snapshot.viewIds.keys.map { it.lowercase(Locale.US) }
        return when (contentType.lowercase(Locale.US)) {
            "reel", "video", "short" -> keys.any { it.contains("clips") || it.contains("reel_player") } ||
                (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
            "post", "photo", "carousel" -> keys.any { it.contains("row_feed") || it.contains("caption") } ||
                (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
            else -> false
        }
    }
}

object FacebookExactAdapter : ExactFindAppAdapter {
    override val appId = "facebook"
    override val appLabel = "Facebook"
    override val packageNames = setOf("com.facebook.katana", "com.facebook.lite")
    override val knownLimits = listOf(
        "Facebook Stories are ephemeral and cannot be reopened from a permanent section.",
        "Page/profile tab order and visibility vary by Page type and Facebook Lite vs full app.",
        "Share and view counts are often hidden on non-video posts.",
        "View IDs should be verified via live adb uiautomator dumps for your installed Facebook version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "reel", "short" -> "Reels"
        "video" -> "Videos"
        "post", "photo", "carousel" -> "Posts"
        "story" -> null
        else -> null
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(
            targetAccount = targetAccount,
            snapshot = snapshot,
            headerIdHints = listOf("profile_name", "actor_name", "author_name", "toolbar_title"),
        )

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isTabNodeMatchingName(sectionName, text, desc, viewId)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        return snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty() ||
            snapshot.viewIds.keys.any {
                val id = it.lowercase(Locale.US)
                id.contains("story_message") || id.contains("post_text") || id.contains("feedback")
            }
    }
}

object YouTubeExactAdapter : ExactFindAppAdapter {
    override val appId = "youtube"
    override val appLabel = "YouTube"
    override val packageNames = setOf("com.google.android.youtube")
    override val knownLimits = listOf(
        "Share and repost counts are not always displayed numerically on YouTube players.",
        "Regular videos show view counts in the Videos list; Shorts show view counts in the Shorts grid.",
        "Channel handles with spaces or display-name changes may require confirming the exact handle.",
        "View IDs should be verified via live adb uiautomator dumps for your installed YouTube version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "short", "reel" -> "Shorts"
        "video" -> "Videos"
        "post" -> "Posts"
        else -> null
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(
            targetAccount = targetAccount,
            snapshot = snapshot,
            headerIdHints = listOf("channel_name", "channel_handle", "reel_player_channel", "owner_text", "byline"),
        )

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isTabNodeMatchingName(sectionName, text, desc, viewId)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        if (contentType.equals("video", ignoreCase = true)) {
            val combined = "$text $desc".lowercase(Locale.US)
            return combined.contains("views") || combined.contains("ago") ||
                AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
        }
        return AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        val keys = snapshot.viewIds.keys.map { it.lowercase(Locale.US) }
        return when (contentType.lowercase(Locale.US)) {
            "short", "reel" -> keys.any { it.contains("reel_player") || it.contains("shorts") } ||
                (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
            "video" -> keys.any { it.contains("player_video_title") || it.contains("video_title") || it.contains("watch_player") } ||
                (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
            else -> snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty()
        }
    }
}

object LinkedInExactAdapter : ExactFindAppAdapter {
    override val appId = "linkedin"
    override val appLabel = "LinkedIn"
    override val packageNames = setOf("com.linkedin.android")
    override val knownLimits = listOf(
        "LinkedIn profiles do not always separate Videos from Posts into a dedicated Videos tab.",
        "Share counts are frequently hidden on LinkedIn posts; reaction/comment/repost counts are primary.",
        "View counts are usually visible only to the post author.",
        "View IDs should be verified via live adb uiautomator dumps for your installed LinkedIn version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "post", "video", "article", "document" -> "Posts"
        else -> null
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(
            targetAccount = targetAccount,
            snapshot = snapshot,
            headerIdHints = listOf("actor_name", "profile_name", "member_name", "entity_title", "feed_render_item_actor_name"),
        )

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isTabNodeMatchingName(sectionName, text, desc, viewId)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        val id = viewId.lowercase(Locale.US)
        return id.contains("feed_render_item") || id.contains("commentary") ||
            AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        return snapshot.viewIds.keys.any {
            val id = it.lowercase(Locale.US)
            id.contains("commentary") || id.contains("post_text") || id.contains("feed_render_item_text")
        } || (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
    }
}

object PinterestExactAdapter : ExactFindAppAdapter {
    override val appId = "pinterest"
    override val appLabel = "Pinterest"
    override val packageNames = setOf("com.pinterest")
    override val knownLimits = listOf(
        "Standard pins usually hide view, share, and repost counts; title and caption are key tie-breakers.",
        "Some creator profiles show Created vs Saved sections instead of Posts/Videos.",
        "Ephemeral or private boards cannot be reopened unless visible on the account.",
        "View IDs should be verified via live adb uiautomator dumps for your installed Pinterest version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "pin", "story", "photo", "video" -> "Created"
        "board" -> "Saved"
        else -> null
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(
            targetAccount = targetAccount,
            snapshot = snapshot,
            headerIdHints = listOf("pinner_name", "creator_name", "story_pin_header", "attribution"),
        )

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isTabNodeMatchingName(sectionName, text, desc, viewId)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        val id = viewId.lowercase(Locale.US)
        return id.contains("pin_title") || id.contains("closeup") ||
            AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        return snapshot.viewIds.keys.any {
            val id = it.lowercase(Locale.US)
            id.contains("closeup") || id.contains("pin_title") || id.contains("story_pin")
        }
    }
}

object RedditExactAdapter : ExactFindAppAdapter {
    override val appId = "reddit"
    override val appLabel = "Reddit"
    override val packageNames = setOf("com.reddit.frontpage")
    override val knownLimits = listOf(
        "Reddit does not have a dedicated Videos tab inside subreddits or user profiles.",
        "Upvote scores are fuzzed by Reddit and may fluctuate up or down slightly between reads.",
        "Share and repost (crosspost) counts are often hidden on mobile screens.",
        "View IDs should be verified via live adb uiautomator dumps for your installed Reddit version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "post", "video", "photo" -> "Posts"
        else -> null
    }

    override fun normalizeAccountName(raw: String?): String? {
        val cleaned = raw?.trim()?.lowercase(Locale.US) ?: return null
        return cleaned.removePrefix("r/").removePrefix("u/").removePrefix("@").takeIf { it.length >= 2 }
    }

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean {
        val normTarget = normalizeAccountName(targetAccount) ?: return false
        val prefix = targetAccount.trim().lowercase(Locale.US).let {
            if (it.startsWith("r/")) "r/" else if (it.startsWith("u/")) "u/" else ""
        }
        return snapshot.orderedLines.take(10).any { line ->
            val l = line.trim().lowercase(Locale.US)
            if (prefix.isNotEmpty()) {
                l == "$prefix$normTarget" || l.startsWith("$prefix$normTarget ")
            } else {
                l == "r/$normTarget" || l == "u/$normTarget" || l == normTarget
            }
        }
    }

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isTabNodeMatchingName(sectionName, text, desc, viewId)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        val id = viewId.lowercase(Locale.US)
        return id.contains("post_title") || AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        return snapshot.viewIds.keys.any { it.lowercase(Locale.US).contains("post_title") } ||
            (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
    }
}

object WhatsAppExactAdapter : ExactFindAppAdapter {
    override val appId = "whatsapp"
    override val appLabel = "WhatsApp"
    override val packageNames = setOf("com.whatsapp", "com.whatsapp.w4b")
    override val usesConversationNavigation = true
    override val knownLimits = listOf(
        "WhatsApp chats, channels, and communities have no public likes/views/shares/comments/reposts counts.",
        "Status updates are ephemeral and expire after 24 hours.",
        "Avatars/profile photos are strictly blocked; rows with ambiguous bounds are skipped rather than tapped blindly.",
        "Tab labels and IDs (Chats, Updates/Status, Communities) vary by WhatsApp build and should be verified with live adb dumps.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "chat" -> "Chats"
        "channel", "status", "story", "update" -> "Updates"
        "community" -> "Communities"
        else -> null
    }

    override fun normalizeAccountName(raw: String?): String? =
        raw?.trim()?.lowercase(Locale.US)?.replace(Regex("""\s+"""), " ")?.takeIf { it.length >= 2 }

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        AutoFindMatcher.isWhatsAppConversationOpen(targetAccount, snapshot.visibleTexts, snapshot.viewIds)

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return when (sectionName.lowercase(Locale.US)) {
            "updates" -> AutoFindMatcher.isWhatsAppUpdatesTabNode(text, desc, viewId)
            "communities" -> AutoFindMatcher.isWhatsAppCommunitiesTabNode(text, desc, viewId)
            "chats" -> {
                val t = text.trim().lowercase(Locale.US)
                val d = desc.trim().lowercase(Locale.US)
                val id = viewId.lowercase(Locale.US)
                id.contains("conversations_tab") || id.contains("chats_tab") ||
                    t == "chats" || d == "chats" || d.startsWith("chats,") || d.contains("chats tab")
            }
            else -> false
        }
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        val id = viewId.lowercase(Locale.US)
        return id.contains("conversations_row_contact_name") ||
            id.contains("newsletter_name") ||
            id.contains("channel_name") ||
            id.contains("community_name") ||
            id.contains("group_name") ||
            id.contains("subgroup")
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean =
        snapshot.viewIds.keys.any {
            val id = it.lowercase(Locale.US)
            id.contains("conversation_contact_name") || id.contains("toolbar_title") || id.contains("entry")
        }
}

object ExactFindPipeline {
    private val relativeDateRegex = Regex(
        """\b(\d+\s*(?:s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours|d|day|days|w|wk|wks|week|weeks|mo|month|months|y|yr|yrs|year|years)\s+ago)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val calendarDateRegex = Regex(
        """\b(\d{1,2}\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*(?:\s+\d{4})?|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\s+\d{1,2}(?:,?\s+\d{4})?)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Extracts a visible post/video date label without guessing or inventing one. */
    fun extractPostedDateText(lines: List<String>): String? {
        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > 80) continue
            relativeDateRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
            calendarDateRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }

    /**
     * Compares one metric strictly following:
     * - Unknown target OR unknown live value -> UNKNOWN (never treated as 0 or mismatch).
     * - Exact match or abbreviated/Indian rounding match -> MATCH.
     * - Positive growth within tolerance -> NEAR_GROWTH.
     * - Drop or large jump -> MISMATCH.
     */
    fun compareSingleMetric(
        targetValue: Long?,
        targetRaw: String?,
        liveValue: Long?,
        liveRaw: String?,
    ): MetricCompareStatus {
        if (targetValue == null || liveValue == null) return MetricCompareStatus.UNKNOWN
        if (AutoFindMatcher.engagementValueMatches(targetValue, targetRaw, liveValue, liveRaw)) {
            return MetricCompareStatus.MATCH
        }
        if (AutoFindMatcher.engagementValueNearDrift(targetValue, liveValue, targetRaw, liveRaw)) {
            return MetricCompareStatus.NEAR_GROWTH
        }
        return MetricCompareStatus.MISMATCH
    }

    /**
     * Strictly compares a candidate against the saved target in exact priority order:
     * views -> likes -> shares -> comments -> reposts, breaking ties with caption and date.
     */
    fun compareCandidate(
        target: AutoFindTarget,
        snapshot: ExactFindScreenSnapshot,
        accountVerified: Boolean,
    ): ExactFindMetricComparison {
        val want = target.targetEngagement
        val got = snapshot.liveEngagement

        val viewsStatus = compareSingleMetric(want?.views, want?.viewsRaw, got?.views, got?.viewsRaw)
        val likesStatus = compareSingleMetric(want?.likes, want?.likesRaw, got?.likes, got?.likesRaw)
        val sharesStatus = compareSingleMetric(want?.shares, want?.sharesRaw, got?.shares, got?.sharesRaw)
        val commentsStatus = compareSingleMetric(want?.comments, want?.commentsRaw, got?.comments, got?.commentsRaw)
        val repostsStatus = compareSingleMetric(want?.reposts, want?.repostsRaw, got?.reposts, got?.repostsRaw)

        val entries = listOf(
            Triple("views", viewsStatus, 5.0),
            Triple("likes", likesStatus, 4.0),
            Triple("shares", sharesStatus, 3.5),
            Triple("comments", commentsStatus, 3.0),
            Triple("reposts", repostsStatus, 2.5),
        )

        var matched = 0
        var nearGrowth = 0
        var mismatches = 0
        var unknown = 0
        var score = 0.0
        val matchedFields = mutableListOf<String>()

        if (accountVerified) {
            score += 4.0
            matchedFields += "account"
        }

        for ((label, status, weight) in entries) {
            when (status) {
                MetricCompareStatus.MATCH -> {
                    matched++
                    score += weight
                    matchedFields += label
                }
                MetricCompareStatus.NEAR_GROWTH -> {
                    nearGrowth++
                    score += weight * 0.65
                    matchedFields += "$label(~)"
                }
                MetricCompareStatus.MISMATCH -> {
                    mismatches++
                    score -= weight
                }
                MetricCompareStatus.UNKNOWN -> {
                    unknown++
                }
            }
        }

        val compared = matched + nearGrowth + mismatches
        val joined = snapshot.visibleTexts.joinToString(" ").lowercase(Locale.US)
        val targetTokens = AutoFindMatcher.extractMeaningfulTokens(
            listOfNotNull(target.title, target.caption).joinToString(" "),
        )
        val captionHits = if (targetTokens.isEmpty()) 0 else {
            val screenTokens = AutoFindMatcher.extractMeaningfulTokens(joined).toSet()
            targetTokens.count { tok -> tok in screenTokens || joined.contains(tok) }
        }
        val captionOverlap = if (targetTokens.isEmpty()) 0.0 else {
            captionHits.toDouble() / targetTokens.size.toDouble()
        }
        if (captionHits > 0) {
            score += captionOverlap * 3.0
            if (captionOverlap >= 0.45 || captionHits >= 3) {
                matchedFields += "caption"
            }
        }

        val wantDate = target.postedDateText?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
        val gotDate = (snapshot.postedDateText ?: extractPostedDateText(snapshot.orderedLines))
            ?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
        val dateMatched = wantDate != null && gotDate != null && (wantDate == gotDate || gotDate.contains(wantDate) || wantDate.contains(gotDate))
        if (dateMatched) {
            score += 1.5
            matchedFields += "date"
        }

        val targetMetricCount = want?.metricCount() ?: 0
        val rejectionReason = when {
            snapshot.visibleTexts.isEmpty() && (got == null || got.isEmpty()) -> "empty_screen"
            !accountVerified -> "account_not_verified"
            mismatches > 0 -> {
                val firstBad = entries.firstOrNull { it.second == MetricCompareStatus.MISMATCH }?.first ?: "metric"
                "${firstBad}_mismatch"
            }
            targetMetricCount > 0 && (matched + nearGrowth) == 0 -> "no_comparable_counts_visible"
            targetMetricCount == 0 && !(captionOverlap >= 0.65 && captionHits >= 2) -> "insufficient_caption_match"
            else -> null
        }

        val isCandidateFit = rejectionReason == null
        return ExactFindMetricComparison(
            viewsStatus = viewsStatus,
            likesStatus = likesStatus,
            sharesStatus = sharesStatus,
            commentsStatus = commentsStatus,
            repostsStatus = repostsStatus,
            matchedCount = matched,
            nearGrowthCount = nearGrowth,
            mismatchCount = mismatches,
            unknownCount = unknown,
            comparedCount = compared,
            captionOverlap = captionOverlap,
            captionTokenHits = captionHits,
            dateMatched = dateMatched,
            accountVerified = accountVerified,
            score = score.coerceAtLeast(0.0),
            isCandidateFit = isCandidateFit,
            rejectionReason = rejectionReason,
            matchedFields = matchedFields,
        )
    }

    /**
     * Ranks shortlisted grid/list items strictly prioritizing views first (where visible),
     * then likes, then caption overlap.
     */
    fun rankShortlist(
        target: AutoFindTarget,
        items: List<ExactFindShortlistItem>,
    ): List<ExactFindShortlistItem> {
        val targetTokens = AutoFindMatcher.extractMeaningfulTokens(
            listOfNotNull(target.title, target.caption).joinToString(" "),
        )
        return items.map { item ->
            val viewsStatus = compareSingleMetric(
                target.targetEngagement?.views,
                target.targetEngagement?.viewsRaw,
                item.engagement?.views,
                item.engagement?.viewsRaw,
            )
            val likesStatus = compareSingleMetric(
                target.targetEngagement?.likes,
                target.targetEngagement?.likesRaw,
                item.engagement?.likes,
                item.engagement?.likesRaw,
            )
            val textLower = "${item.label} ${item.captionSnippet.orEmpty()}".lowercase(Locale.US)
            val hits = targetTokens.count { textLower.contains(it) }
            val overlap = if (targetTokens.isEmpty()) 0.0 else hits.toDouble() / targetTokens.size.toDouble()
            val rank = buildRank(viewsStatus, likesStatus, overlap)
            item.copy(rankScore = rank)
        }.sortedByDescending { it.rankScore }
    }

    private fun buildRank(
        viewsStatus: MetricCompareStatus,
        likesStatus: MetricCompareStatus,
        captionOverlap: Double,
    ): Double {
        var r = 0.0
        r += when (viewsStatus) {
            MetricCompareStatus.MATCH -> 10.0
            MetricCompareStatus.NEAR_GROWTH -> 7.0
            MetricCompareStatus.UNKNOWN -> 0.0
            MetricCompareStatus.MISMATCH -> -8.0
        }
        r += when (likesStatus) {
            MetricCompareStatus.MATCH -> 5.0
            MetricCompareStatus.NEAR_GROWTH -> 3.0
            MetricCompareStatus.UNKNOWN -> 0.0
            MetricCompareStatus.MISMATCH -> -4.0
        }
        r += captionOverlap * 4.0
        return r
    }

    /**
     * Decides final outcome strictly:
     * - Exactly 1 verified candidate -> ExactMatch
     * - 2 or more verified candidates -> AmbiguousMatches (user chooses; never guess)
     * - 0 verified candidates -> Failed(step, reason)
     */
    fun decideOutcome(
        accountVerified: Boolean,
        verifiedCandidates: List<Pair<AutoFindCandidateChoice, ExactFindMetricComparison>>,
        failedStep: ExactFindStep,
        failureReason: String,
        closest: AutoFindCandidateChoice? = null,
    ): ExactFindOutcome {
        if (!accountVerified) {
            return ExactFindOutcome.Failed(
                step = ExactFindStep.OPEN_APP_AND_ACCOUNT,
                reason = failureReason.ifBlank { "Account header could not be verified." },
                closest = closest,
            )
        }
        return when (verifiedCandidates.size) {
            0 -> ExactFindOutcome.Failed(
                step = failedStep,
                reason = failureReason.ifBlank { "No matching item verified." },
                closest = closest,
            )
            1 -> {
                val (choice, comp) = verifiedCandidates.first()
                ExactFindOutcome.ExactMatch(candidate = choice, comparison = comp)
            }
            else -> {
                val sorted = verifiedCandidates
                    .sortedByDescending { it.second.score }
                    .map { it.first }
                ExactFindOutcome.AmbiguousMatches(
                    candidates = sorted,
                    reason = "${sorted.size} items matched the saved details — pick the exact one.",
                )
            }
        }
    }
}

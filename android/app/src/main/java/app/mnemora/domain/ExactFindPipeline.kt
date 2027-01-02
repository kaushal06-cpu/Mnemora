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
    val savedStatus: MetricCompareStatus = MetricCompareStatus.UNKNOWN,
) {
    fun orderedStatuses(): List<Pair<String, MetricCompareStatus>> = listOf(
        "views" to viewsStatus,
        "likes" to likesStatus,
        "shares" to sharesStatus,
        "comments" to commentsStatus,
        "reposts" to repostsStatus,
    )

    fun allSixStatuses(): List<Pair<String, MetricCompareStatus>> = orderedStatuses() + ("saved" to savedStatus)

    /**
     * True when the open screen has enough verified evidence to accept immediately as the exact item
     * without continuing to scroll past it.
     */
    fun isStrongImmediateMatch(targetMetricCount: Int): Boolean {
        if (!accountVerified || !isCandidateFit || mismatchCount > 0) return false
        return when {
            targetMetricCount >= 2 ->
                matchedCount >= 2 ||
                    (matchedCount >= 1 && nearGrowthCount >= 1) ||
                    (matchedCount + nearGrowthCount >= 2 && (captionOverlap >= 0.40 || dateMatched))
            targetMetricCount == 1 ->
                (matchedCount == 1 && (captionOverlap >= 0.35 || dateMatched)) ||
                    (nearGrowthCount == 1 && captionOverlap >= 0.55 && captionTokenHits >= 2)
            else -> captionOverlap >= 0.70 && captionTokenHits >= 2
        }
    }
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

    private val navigationTabExceptions = setOf("saved")

    fun isForbiddenInteraction(
        text: String,
        desc: String,
        viewId: String,
        allowNavigationTabLabel: Boolean = false,
    ): Boolean {
        val t = text.trim().lowercase(Locale.US)
        val d = desc.trim().lowercase(Locale.US)
        val id = viewId.trim().lowercase(Locale.US)

        if (forbiddenIdFragments.any { frag -> id.contains(frag) }) return true
        if (d.contains("profile photo") || d.contains("profile picture")) return true

        val tAllowed = allowNavigationTabLabel && t in navigationTabExceptions
        val dAllowed = allowNavigationTabLabel && d in navigationTabExceptions
        if (!tAllowed && t in forbiddenExactLabels) return true
        if (!dAllowed && d in forbiddenExactLabels) return true
        if (forbiddenTextPrefixes.any { p -> t.startsWith(p) || d.startsWith(p) }) return true
        return false
    }

    private val storyRingIdHints = listOf(
        "profile_header_avatar",
        "row_profile_header_imageview",
        "story_ring",
        "stories_ring",
        "profile_story_ring",
    )

    private val blockedPhotoIdHints = listOf(
        "contact_photo",
        "quick_contact",
        "photo_preview",
        "profile_pic_preview",
    )

    /**
     * Allows tapping an explicit active Story ring on non-conversation apps (e.g. Instagram /
     * Facebook profile page) ONLY when seeking a saved Story. Strictly blocks conversation apps
     * (WhatsApp/Telegram/Messenger), profile-photo previews, and all social/mutation actions.
     */
    fun isAllowedStoryRingNode(
        text: String,
        desc: String,
        viewId: String,
        isConversationApp: Boolean,
    ): Boolean {
        if (isConversationApp) return false
        val t = text.trim().lowercase(Locale.US)
        val d = desc.trim().lowercase(Locale.US)
        val id = viewId.trim().lowercase(Locale.US)

        if (blockedPhotoIdHints.any { id.contains(it) }) return false
        if (d.contains("profile photo") || d.contains("profile picture") || t.contains("profile photo")) return false
        if (t in forbiddenExactLabels || d in forbiddenExactLabels) return false
        if (forbiddenTextPrefixes.any { p -> t.startsWith(p) || d.startsWith(p) }) return false
        if (forbiddenIdFragments.any { frag -> frag != "avatar" && frag != "profile_pic" && id.contains(frag) }) {
            return false
        }

        val combined = "$t $d"
        val explicitStoryLabel = combined.contains("view story") ||
            combined.contains("'s story") ||
            combined.contains("’s story") ||
            combined.contains("story ring") ||
            combined.contains("active story") ||
            t == "your story" ||
            d == "your story"
        val explicitStoryRingId = storyRingIdHints.any { id.contains(it) }
        return explicitStoryLabel || explicitStoryRingId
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
    val x: ExactFindAppAdapter = XExactAdapter
    val threads: ExactFindAppAdapter = ThreadsExactAdapter
    val tiktok: ExactFindAppAdapter = TikTokExactAdapter
    val telegram: ExactFindAppAdapter = TelegramExactAdapter
    val messenger: ExactFindAppAdapter = MessengerExactAdapter
    val spotify: ExactFindAppAdapter = SpotifyExactAdapter
    val streaming: ExactFindAppAdapter = defaultStreamingExactAdapter

    val all: List<ExactFindAppAdapter> = listOf(
        instagram,
        facebook,
        youtube,
        linkedin,
        pinterest,
        reddit,
        whatsapp,
    )

    val extended: List<ExactFindAppAdapter> = all + listOf(
        x,
        threads,
        tiktok,
        telegram,
        messenger,
        spotify,
        streaming,
    )

    fun forApp(packageName: String?, appLabel: String?): ExactFindAppAdapter? {
        val pkg = packageName?.trim()?.lowercase(Locale.US)
        if (!pkg.isNullOrBlank()) {
            extended.firstOrNull { adapter -> adapter.packageNames.any { it.lowercase(Locale.US) == pkg } }
                ?.let { return it }
        }
        val label = appLabel?.trim()?.lowercase(Locale.US)
        if (!label.isNullOrBlank()) {
            extended.firstOrNull { it.appLabel.equals(label, ignoreCase = true) || it.appId == label }
                ?.let { return it }
        }
        if (BrowserAndLinkRules.isStreamingPackageOrLabel(packageName, appLabel)) {
            return StreamingExactAdapter(
                appLabel = appLabel?.takeIf { it.isNotBlank() } ?: packageName?.substringAfterLast('.') ?: "Streaming",
                packageName = packageName,
            )
        }
        return null
    }

    /** Returns the dedicated adapter when known, or a generic 6-step adapter for any other app. */
    fun forAppOrDefault(packageName: String?, appLabel: String?): ExactFindAppAdapter =
        forApp(packageName, appLabel) ?: GenericExactAdapter(
            appLabel = appLabel?.takeIf { it.isNotBlank() } ?: packageName?.substringAfterLast('.') ?: "App",
            packageName = packageName,
        )
}

private fun defaultNormalizeAccount(raw: String?): String? =
    AutoFindMatcher.normalizeHandle(raw)?.removePrefix("@")?.takeIf { it.length >= 2 }

private val handleAtRegex = Regex("""(?<![a-zA-Z0-9._%+-])@[a-zA-Z0-9._]{2,40}""")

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

    // Scan up to 18 top visible nodes so status bar / back / menu icons / stats never push the
    // profile handle out of range, while still never matching deep comment text.
    val topLines = snapshot.orderedLines.take(18)
    val conflictingHandle = topLines.firstOrNull { line ->
        val m = handleAtRegex.find(line)?.value
        val clean = m?.removePrefix("@")?.lowercase(Locale.US)
        clean != null && clean != normTarget
    }
    if (conflictingHandle != null && headerValues.isEmpty()) return false

    return topLines.any { line ->
        val cleanLine = line.trim().lowercase(Locale.US)
        val compactLine = cleanLine.replace(Regex("""[^a-z0-9._]"""), "")
        cleanLine == normTarget ||
            cleanLine == "@$normTarget" ||
            cleanLine.startsWith("$normTarget ") ||
            cleanLine.startsWith("@$normTarget ") ||
            (compactTarget.length >= 3 && (compactLine == compactTarget || compactLine == "@$compactTarget"))
    }
}

private fun sectionAliasMatch(sectionName: String, text: String, desc: String, viewId: String, extraAliases: List<String> = emptyList()): Boolean {
    if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId, allowNavigationTabLabel = true)) return false
    if (AutoFindMatcher.isTabNodeMatchingName(sectionName, text, desc, viewId)) return true
    return extraAliases.any { alias -> AutoFindMatcher.isTabNodeMatchingName(alias, text, desc, viewId) }
}

object InstagramExactAdapter : ExactFindAppAdapter {
    override val appId = "instagram"
    override val appLabel = "Instagram"
    override val packageNames = setOf("com.instagram.android")
    override val knownLimits = listOf(
        "Active stories can be reopened while live (within 24 hours); expired stories disappear unless saved as a Highlight.",
        "Stories do not expose public likes, shares, comments, or reposts counts to viewers, so caption/account verify active frames.",
        "Some creators hide like counts, and share/repost counts may be hidden depending on app version.",
        "Posts grid shows thumbnails without view counts; Reels grid may show views depending on Instagram build.",
        "View IDs should be re-verified against live adb uiautomator dumps for your installed Instagram version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "reel", "video", "short" -> "Reels"
        "post", "photo", "carousel" -> "Posts"
        "story" -> "Story"
        else -> null
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(
            targetAccount = targetAccount,
            snapshot = snapshot,
            headerIdHints = listOf(
                "profile_header_username",
                "profile_header_full_name",
                "row_profile_header_username",
                "action_bar_textview_title",
                "action_bar_title",
                "clips_author_username",
                "reel_viewer_title",
                "row_feed_photo_profile_name",
            ),
        )

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (sectionName.equals("Story", ignoreCase = true)) {
            return ExactFindActionSafety.isAllowedStoryRingNode(text, desc, viewId, isConversationApp = false)
        }
        val aliases = if (sectionName.equals("Reels", ignoreCase = true)) listOf("Clips") else emptyList()
        return sectionAliasMatch(sectionName, text, desc, viewId, aliases)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        val keys = snapshot.viewIds.keys.map { it.lowercase(Locale.US) }
        return when (contentType.lowercase(Locale.US)) {
            "story" -> keys.any {
                it.contains("reel_viewer") ||
                    it.contains("story_viewer") ||
                    it.contains("story_") ||
                    it.contains("reply_composer") ||
                    it.contains("direct_reply")
            } || snapshot.visibleTexts.any {
                it.contains("Send message", ignoreCase = true) ||
                    it.startsWith("Reply to ", ignoreCase = true) ||
                    it.equals("Your story", ignoreCase = true)
            }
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
        "Active Facebook Stories can be reopened while live (within 24 hours); expired stories disappear.",
        "Page/profile tab order and visibility vary by Page type and Facebook Lite vs full app.",
        "Share and view counts are often hidden on non-video posts.",
        "View IDs should be verified via live adb uiautomator dumps for your installed Facebook version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "reel", "short" -> "Reels"
        "video" -> "Videos"
        "post", "photo", "carousel" -> "Posts"
        "story" -> "Story"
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
        if (sectionName.equals("Story", ignoreCase = true)) {
            return ExactFindActionSafety.isAllowedStoryRingNode(text, desc, viewId, isConversationApp = false)
        }
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isTabNodeMatchingName(sectionName, text, desc, viewId)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        if (contentType.equals("story", ignoreCase = true)) {
            return snapshot.viewIds.keys.any {
                val id = it.lowercase(Locale.US)
                id.contains("story_viewer") || id.contains("stories_viewer") || id.contains("story_message")
            } || snapshot.visibleTexts.any {
                it.contains("Send message", ignoreCase = true) ||
                    it.startsWith("Reply to ", ignoreCase = true) ||
                    it.equals("Your story", ignoreCase = true)
            }
        }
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
        val aliases = if (sectionName.equals("Posts", ignoreCase = true)) listOf("Community") else emptyList()
        return sectionAliasMatch(sectionName, text, desc, viewId, aliases)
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
        val aliases = if (sectionName.equals("Posts", ignoreCase = true)) listOf("Activity", "Show all posts") else emptyList()
        return sectionAliasMatch(sectionName, text, desc, viewId, aliases)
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
        val aliases = when (sectionName.lowercase(Locale.US)) {
            "created" -> listOf("Pins", "All Pins")
            else -> emptyList()
        }
        return sectionAliasMatch(sectionName, text, desc, viewId, aliases)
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

object XExactAdapter : ExactFindAppAdapter {
    override val appId = "x"
    override val appLabel = "X"
    override val packageNames = setOf("com.twitter.android")
    override val knownLimits = listOf(
        "X mixes text, image, and video posts under Posts/Media; counts may be abbreviated (K/M).",
        "View counts are shown on the post detail screen and some feed rows.",
        "View IDs should be verified via live adb uiautomator dumps for your installed X version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "video", "reel", "photo" -> "Media"
        "post", "page", "item" -> "Posts"
        else -> "Posts"
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(targetAccount, snapshot, listOf("user_name", "profile_name", "toolbar_title", "screen_name"))

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean =
        sectionAliasMatch(sectionName, text, desc, viewId)

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        val id = viewId.lowercase(Locale.US)
        return id.contains("tweet") || AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean =
        !snapshot.isProfileGrid && (
            snapshot.viewIds.keys.any { it.lowercase(Locale.US).contains("tweet_text") } ||
                (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
            )
}

object ThreadsExactAdapter : ExactFindAppAdapter {
    override val appId = "threads"
    override val appLabel = "Threads"
    override val packageNames = setOf("com.instagram.barcelona")
    override val knownLimits = listOf(
        "Threads often hides view counts and shows likes, replies, reposts, and quotes.",
        "View IDs should be verified via live adb uiautomator dumps for your installed Threads version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "repost" -> "Reposts"
        "reply" -> "Replies"
        else -> "Threads"
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(targetAccount, snapshot, listOf("username", "profile_header", "author_name"))

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean =
        sectionAliasMatch(sectionName, text, desc, viewId, if (sectionName == "Threads") listOf("Posts") else emptyList())

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId) ||
            viewId.lowercase(Locale.US).contains("text_post")
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean =
        !snapshot.isProfileGrid && (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
}

object TikTokExactAdapter : ExactFindAppAdapter {
    override val appId = "tiktok"
    override val appLabel = "TikTok"
    override val packageNames = setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")
    override val knownLimits = listOf(
        "TikTok profile grids typically show view counts on thumbnails; player screens show likes, comments, bookmarks, and shares.",
        "View IDs should be verified via live adb uiautomator dumps for your installed TikTok version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "repost" -> "Reposts"
        else -> "Videos"
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(targetAccount, snapshot, listOf("title", "author", "nickname", "username"))

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean =
        sectionAliasMatch(sectionName, text, desc, viewId, if (sectionName == "Videos") listOf("Posts") else emptyList())

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean =
        !snapshot.isProfileGrid && (snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty())
}

object TelegramExactAdapter : ExactFindAppAdapter {
    override val appId = "telegram"
    override val appLabel = "Telegram"
    override val packageNames = setOf("org.telegram.messenger", "org.telegram.messenger.web")
    override val usesConversationNavigation = true
    override val knownLimits = listOf(
        "Telegram chats have no public likes/shares/comments/reposts counts; channel posts may show views/reactions.",
        "Avatars/profile photos are skipped strictly.",
        "View IDs should be verified via live adb uiautomator dumps for your installed Telegram version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "channel" -> "Channels"
        else -> "Chats"
    }

    override fun normalizeAccountName(raw: String?): String? =
        raw?.trim()?.lowercase(Locale.US)?.replace(Regex("""\s+"""), " ")?.takeIf { it.length >= 2 }

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        AutoFindMatcher.isWhatsAppConversationOpen(targetAccount, snapshot.visibleTexts, snapshot.viewIds) ||
            defaultVerifyAccountHeader(targetAccount, snapshot, listOf("toolbar_title", "chat_title", "action_bar"))

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean =
        sectionAliasMatch(sectionName, text, desc, viewId)

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean =
        !ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean =
        snapshot.viewIds.keys.any {
            val id = it.lowercase(Locale.US)
            id.contains("chat_list") || id.contains("toolbar_title") || id.contains("message")
        }
}

object MessengerExactAdapter : ExactFindAppAdapter {
    override val appId = "messenger"
    override val appLabel = "Messenger"
    override val packageNames = setOf("com.facebook.orca")
    override val usesConversationNavigation = true
    override val knownLimits = listOf(
        "Messenger chats do not expose public engagement counts.",
        "View IDs should be verified via live adb uiautomator dumps for your installed Messenger version.",
    )

    override fun strictSectionFor(contentType: String): String? = "Chats"

    override fun normalizeAccountName(raw: String?): String? =
        raw?.trim()?.lowercase(Locale.US)?.replace(Regex("""\s+"""), " ")?.takeIf { it.length >= 2 }

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        AutoFindMatcher.isWhatsAppConversationOpen(targetAccount, snapshot.visibleTexts, snapshot.viewIds) ||
            defaultVerifyAccountHeader(targetAccount, snapshot, listOf("toolbar_title", "thread_title"))

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean =
        sectionAliasMatch(sectionName, text, desc, viewId)

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean =
        !ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean =
        !snapshot.isProfileGrid && snapshot.visibleTexts.isNotEmpty()
}

object SpotifyExactAdapter : ExactFindAppAdapter {
    override val appId = "spotify"
    override val appLabel = "Spotify"
    override val packageNames = setOf("com.spotify.music")
    override val knownLimits = listOf(
        "Spotify tracks/episodes expose title, artist, and sometimes play counts instead of likes/comments/shares/reposts.",
        "View IDs should be verified via live adb uiautomator dumps for your installed Spotify version.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "podcast", "episode" -> "Episodes"
        else -> "Tracks"
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(targetAccount, snapshot, listOf("artist", "subtitle", "creator", "header"))

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean =
        sectionAliasMatch(sectionName, text, desc, viewId, listOf("Popular", "Songs", "Releases"))

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean =
        !ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean =
        snapshot.viewIds.keys.any {
            val id = it.lowercase(Locale.US)
            id.contains("track_title") || id.contains("song_title") || id.contains("now_playing")
        }
}

class StreamingExactAdapter(
    override val appLabel: String = "Streaming",
    packageName: String? = null,
) : ExactFindAppAdapter {
    override val appId: String = "streaming"
    override val packageNames: Set<String> = buildSet {
        packageName?.takeIf { it.isNotBlank() }?.let { add(it) }
        addAll(
            listOf(
                "com.netflix.mediaclient",
                "com.amazon.avod.thirdpartyclient",
                "in.startv.hotstar",
                "com.jio.media.ondemand",
                "com.graymatrix.did",
                "com.sonyliv",
                "com.crunchyroll.crunchyroid",
                "com.stremio.one",
                "com.mxtech.videoplayer.ad",
                "com.mxtech.videoplayer.pro",
                "org.videolan.vlc",
            ),
        )
    }
    override val knownLimits = listOf(
        "$appLabel matches movies and series by clean title, season/episode, and year rather than account/Posts tabs.",
        "If an in-app search result isn't accessible, Mnemora also offers a direct IMDb/web watch lookup.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "movie" -> "Movies"
        "series", "show" -> "Series"
        "episode" -> "Episodes"
        else -> "Search"
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean {
        val normTarget = targetAccount.trim().lowercase(Locale.US)
        if (normTarget.isBlank()) return true
        return snapshot.visibleTexts.any { it.lowercase(Locale.US).contains(normTarget) }
    }

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        val aliases = when (sectionName.lowercase(Locale.US)) {
            "movies" -> listOf("Films", "Movie")
            "series" -> listOf("TV Shows", "Shows", "Web Series", "TV Series")
            "episodes" -> listOf("Seasons", "Season")
            else -> listOf("Find", "Explore")
        }
        return sectionAliasMatch(sectionName, text, desc, viewId, aliases)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean =
        !ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId) &&
            (text.trim().length >= 2 || desc.trim().length >= 2)

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        val joined = snapshot.visibleTexts.joinToString(" ").lowercase(Locale.US)
        return joined.contains("play") || joined.contains("resume") ||
            joined.contains("episodes") || joined.contains("trailer") ||
            joined.contains("watchlist") || joined.contains("skip intro")
    }
}

private val defaultStreamingExactAdapter: ExactFindAppAdapter = StreamingExactAdapter()

class GenericExactAdapter(
    override val appLabel: String,
    packageName: String?,
) : ExactFindAppAdapter {
    override val appId: String = appLabel.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "_").ifBlank { "generic" }
    override val packageNames: Set<String> = packageName?.takeIf { it.isNotBlank() }?.let { setOf(it) } ?: emptySet()
    override val knownLimits = listOf(
        "$appLabel uses the shared 6-step exact-find adapter; tab names and count visibility depend on the app's UI.",
        "Share live adb uiautomator dumps for $appLabel if you want dedicated view IDs added.",
    )

    override fun strictSectionFor(contentType: String): String? = when (contentType.lowercase(Locale.US)) {
        "reel", "short" -> "Reels"
        "video" -> "Videos"
        "movie" -> "Movies"
        "series", "show" -> "Series"
        "post", "photo", "carousel", "article", "document", "item", "page" -> "Posts"
        "pin" -> "Created"
        "chat" -> "Chats"
        "channel", "status" -> "Updates"
        "community" -> "Communities"
        "story" -> "Story"
        else -> "Posts"
    }

    override fun normalizeAccountName(raw: String?): String? = defaultNormalizeAccount(raw)

    override fun verifyAccountHeader(targetAccount: String, snapshot: ExactFindScreenSnapshot): Boolean =
        defaultVerifyAccountHeader(targetAccount, snapshot, listOf("username", "profile_name", "author_name", "toolbar_title", "header", "title"))

    override fun isSectionTabNode(sectionName: String, text: String, desc: String, viewId: String): Boolean {
        if (sectionName.equals("Story", ignoreCase = true)) {
            return ExactFindActionSafety.isAllowedStoryRingNode(text, desc, viewId, isConversationApp = false)
        }
        val aliases = when (sectionName.lowercase(Locale.US)) {
            "reels" -> listOf("Shorts", "Clips")
            "posts" -> listOf("Activity", "Feed")
            else -> emptyList()
        }
        return sectionAliasMatch(sectionName, text, desc, viewId, aliases)
    }

    override fun isGridItemNode(contentType: String, text: String, desc: String, viewId: String): Boolean {
        if (ExactFindActionSafety.isForbiddenInteraction(text, desc, viewId)) return false
        return AutoFindMatcher.isGridThumbnailLabel(contentType, text, desc, viewId)
    }

    override fun isOpenContentScreen(contentType: String, snapshot: ExactFindScreenSnapshot): Boolean {
        if (snapshot.isProfileGrid) return false
        if (contentType.equals("story", ignoreCase = true)) {
            return snapshot.viewIds.keys.any {
                val id = it.lowercase(Locale.US)
                id.contains("story_viewer") || id.contains("stories_viewer") || id.contains("reply_composer")
            } || snapshot.visibleTexts.any {
                it.contains("Send message", ignoreCase = true) ||
                    it.startsWith("Reply to ", ignoreCase = true) ||
                    it.equals("Your story", ignoreCase = true)
            }
        }
        return snapshot.liveEngagement != null && !snapshot.liveEngagement.isEmpty()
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

    private val storyUnavailablePhrases = listOf(
        "story unavailable",
        "this story is unavailable",
        "story is no longer available",
        "no longer available",
        "story expired",
        "couldn't load story",
        "could not load story",
        "this content isn't available",
    )

    fun isStoryContentType(contentType: String?): Boolean =
        contentType?.trim().equals("story", ignoreCase = true)

    fun isStoryUnavailableScreen(visibleTexts: List<String>): Boolean =
        visibleTexts.any { line ->
            val l = line.trim().lowercase(Locale.US)
            l.isNotEmpty() && storyUnavailablePhrases.any { phrase -> l.contains(phrase) }
        }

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

    private val durationClockRegex = Regex("""^\d{1,2}:\d{2}(?::\d{2})?$""")
    private val gridViewIdHints = listOf("view_count", "views_count", "play_count", "clips_view", "reel_view", "clips_play", "reel_play", "video_views")

    /**
     * Reads a Reel/Short/Video grid tile's view count from explicit view IDs, inline "X views/plays"
     * text, or a standalone compact/Indian count badge (ignoring clock durations like "0:42").
     */
    fun extractGridViewCount(texts: List<String>, viewIds: Map<String, String> = emptyMap()): Pair<Long, String>? {
        val full = EngagementMetricsRules.extractFromLinesAndViewIds(texts, viewIds, texts)
        if (full.views != null) {
            return full.views to (full.viewsRaw ?: full.views.toString())
        }
        for ((rawId, rawVal) in viewIds) {
            val id = rawId.lowercase(Locale.US)
            if (gridViewIdHints.any { id.contains(it) }) {
                val trimmed = rawVal.trim()
                if (!durationClockRegex.matches(trimmed)) {
                    EngagementMetricsRules.extractBareCount(trimmed)?.let { return it }
                }
            }
        }
        for (raw in texts) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.length > 24 || durationClockRegex.matches(trimmed)) continue
            if (trimmed.contains('%') || trimmed.startsWith('$') || trimmed.startsWith('₹')) continue
            // Bare count on a video/reel thumbnail (e.g. "12.4K", "1.5 lakh", "3M").
            EngagementMetricsRules.extractBareCount(trimmed)?.let { (n, label) ->
                if (n >= 0L) return n to label
            }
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
        val savedStatus = when {
            want?.saved != null && got?.saved != null -> compareSingleMetric(want.saved, want.savedRaw, got.saved, got.savedRaw)
            want?.saved == null && got?.saved == null && want?.isSaved == true && got?.isSaved == true -> MetricCompareStatus.MATCH
            else -> MetricCompareStatus.UNKNOWN
        }

        val entries = listOf(
            Triple("views", viewsStatus, 5.0),
            Triple("likes", likesStatus, 4.0),
            Triple("shares", sharesStatus, 3.5),
            Triple("comments", commentsStatus, 3.0),
            Triple("reposts", repostsStatus, 2.5),
            Triple("saved", savedStatus, 3.0),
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

        val targetMetricCount = (want?.metricCount() ?: 0) +
            if (want?.saved == null && want?.isSaved == true) 1 else 0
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
            savedStatus = savedStatus,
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
            val sharesStatus = compareSingleMetric(
                target.targetEngagement?.shares,
                target.targetEngagement?.sharesRaw,
                item.engagement?.shares,
                item.engagement?.sharesRaw,
            )
            val commentsStatus = compareSingleMetric(
                target.targetEngagement?.comments,
                target.targetEngagement?.commentsRaw,
                item.engagement?.comments,
                item.engagement?.commentsRaw,
            )
            val repostsStatus = compareSingleMetric(
                target.targetEngagement?.reposts,
                target.targetEngagement?.repostsRaw,
                item.engagement?.reposts,
                item.engagement?.repostsRaw,
            )
            val savedStatus = when {
                target.targetEngagement?.saved != null && item.engagement?.saved != null ->
                    compareSingleMetric(
                        target.targetEngagement.saved,
                        target.targetEngagement.savedRaw,
                        item.engagement.saved,
                        item.engagement.savedRaw,
                    )
                target.targetEngagement?.saved == null && target.targetEngagement?.isSaved == true &&
                    item.engagement?.isSaved == true -> MetricCompareStatus.MATCH
                else -> MetricCompareStatus.UNKNOWN
            }
            val textLower = "${item.label} ${item.captionSnippet.orEmpty()}".lowercase(Locale.US)
            val hits = targetTokens.count { textLower.contains(it) }
            val overlap = if (targetTokens.isEmpty()) 0.0 else hits.toDouble() / targetTokens.size.toDouble()
            val rank = buildRank(viewsStatus, likesStatus, sharesStatus, commentsStatus, repostsStatus, savedStatus, overlap)
            item.copy(rankScore = rank)
        }.sortedByDescending { it.rankScore }
    }

    private fun buildRank(
        viewsStatus: MetricCompareStatus,
        likesStatus: MetricCompareStatus,
        sharesStatus: MetricCompareStatus,
        commentsStatus: MetricCompareStatus,
        repostsStatus: MetricCompareStatus,
        savedStatus: MetricCompareStatus,
        captionOverlap: Double,
    ): Double {
        fun metricWeight(status: MetricCompareStatus, match: Double, growth: Double, miss: Double): Double = when (status) {
            MetricCompareStatus.MATCH -> match
            MetricCompareStatus.NEAR_GROWTH -> growth
            MetricCompareStatus.UNKNOWN -> 0.0
            MetricCompareStatus.MISMATCH -> -miss
        }
        return metricWeight(viewsStatus, 10.0, 7.0, 8.0) +
            metricWeight(likesStatus, 5.0, 3.0, 4.0) +
            metricWeight(sharesStatus, 3.0, 2.0, 2.5) +
            metricWeight(commentsStatus, 3.0, 2.0, 2.5) +
            metricWeight(repostsStatus, 2.5, 1.5, 2.0) +
            metricWeight(savedStatus, 3.0, 2.0, 2.5) +
            captionOverlap * 4.0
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

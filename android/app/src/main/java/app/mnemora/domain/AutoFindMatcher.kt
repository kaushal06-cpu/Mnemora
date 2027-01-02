package app.mnemora.domain

import java.util.Locale
import kotlin.math.abs

/**
 * Target specification for Accessibility-guided Auto-Find.
 */
data class AutoFindTarget(
    val packageName: String?,
    val appLabel: String,
    val contentType: String,
    val accountOrChannel: String?,
    val title: String?,
    val caption: String?,
    val targetEngagement: EngagementMetrics?,
    val searchQuery: String?,
    val profileUrl: String? = null,
    val directUrl: String? = null,
    val capturedAtMs: Long? = null,
    val postedDateText: String? = null,
) {
    fun primaryAccountQuery(): String? = accountOrChannel
        ?.trim()
        ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

    fun effectiveSearchQuery(): String? {
        val explicit = searchQuery?.trim()?.takeIf { it.isNotBlank() }
        if (explicit != null) return explicit
        return BrowserAndLinkRules.buildExactContentQuery(
            appLabel = appLabel,
            contentType = contentType,
            title = title,
            accountOrChannel = accountOrChannel,
            caption = caption,
            searchWords = null,
        )
    }
}

data class AutoFindMatchScore(
    val score: Double,
    val isExactMatch: Boolean,
    val matchedFields: List<String>,
    val matchedMetricCount: Int = 0,
    val targetMetricCount: Int = 0,
    val mismatchedMetricCount: Int = 0,
    val rejectionReason: String? = null,
)

data class AutoFindCandidateChoice(
    val label: String,
    val captionSnippet: String? = null,
    val postedDateText: String? = null,
    val comparisonLine: String = "",
    val engagement: EngagementMetrics? = null,
    val matchScore: Double = 0.0,
)

data class AutoFindCandidateSummary(
    val appLabel: String,
    val contentType: String,
    val tabName: String?,
    val matchedFields: List<String>,
    val targetEngagement: EngagementMetrics?,
    val liveEngagement: EngagementMetrics?,
    val comparisonLine: String,
    val score: Double,
    val exactMatch: Boolean,
    val failedStep: String? = null,
    val rejectionReason: String? = null,
    val alternativeCandidates: List<AutoFindCandidateChoice> = emptyList(),
    val adapterLimits: List<String> = emptyList(),
)

/**
 * Pure-JVM scorer for Accessibility-guided Auto-Find. Compares live on-screen account/handle,
 * title/caption tokens, and likes/comments/shares/reposts across Reels, Shorts, Videos, Posts,
 * Reposts, and Tagged sections.
 */
object AutoFindMatcher {

    private val stopWords = setOf(
        "the", "and", "for", "with", "that", "this", "from", "you", "your", "are",
        "was", "were", "have", "has", "had", "not", "but", "out", "about", "into",
        "like", "likes", "comment", "comments", "share", "shares", "repost", "reposts",
        "reel", "reels", "video", "videos", "post", "posts", "short", "shorts", "view", "views",
        "follow", "following", "subscribe", "subscribed", "more", "less",
        "save", "saves", "saved", "bookmark", "bookmarks",
    )

    fun preferredTabLabels(appLabel: String, contentType: String): List<String> {
        val type = contentType.lowercase(Locale.US)
        val app = appLabel.lowercase(Locale.US)
        return when {
            app == "youtube" && type == "reel" -> listOf("Shorts")
            app == "youtube" && type == "video" -> listOf("Videos")
            app == "instagram" && type == "reel" -> listOf("Reels")
            app == "instagram" && (type == "post" || type == "photo") -> listOf("Posts")
            app == "facebook" && type == "reel" -> listOf("Reels")
            app == "facebook" && type == "video" -> listOf("Videos", "Reels")
            app == "linkedin" && type == "post" -> listOf("Posts", "Activity")
            app == "tiktok" -> listOf("Videos")
            type == "reel" -> listOf("Reels", "Shorts")
            type == "video" -> listOf("Videos")
            type == "post" -> listOf("Posts")
            else -> emptyList()
        }
    }

    /**
     * Ordered sequence of profile tabs to scan across when searching for an exact reel/post:
     * starts with the primary content tab (e.g. Reels/Shorts), then checks Posts, Reposts, and Tagged
     * if the exact engagement counts weren't matched in the primary tab.
     */
    fun scanTabOrder(appLabel: String, contentType: String): List<String> {
        val primary = preferredTabLabels(appLabel, contentType)
        val app = appLabel.lowercase(Locale.US)
        val fallbacks = when (app) {
            "instagram" -> listOf("Reels", "Posts", "Reposts", "Tagged")
            "youtube" -> listOf("Shorts", "Videos", "Posts")
            "facebook" -> listOf("Reels", "Videos", "Posts")
            "linkedin" -> listOf("Posts", "Activity")
            "tiktok" -> listOf("Videos", "Reposts")
            else -> listOf("Reels", "Shorts", "Videos", "Posts", "Reposts", "Tagged")
        }
        return (primary + fallbacks).distinctBy { it.lowercase(Locale.US) }
    }

    private val forbiddenTabKeywords = listOf(
        "repost", "reposts", "reshare", "reshares", "retweet", "retweets",
        "tagged", "tags", "tag", "saved", "bookmark", "bookmarks",
        "followers", "following", "highlight", "highlights", "audio",
    )

    fun isForbiddenTabLabel(raw: String): Boolean {
        val cleaned = raw.lowercase(Locale.US).trim()
        if (cleaned.isBlank()) return false
        return forbiddenTabKeywords.any { kw ->
            cleaned == kw || cleaned.startsWith("$kw ") || cleaned.startsWith("$kw,") || cleaned.contains(" $kw tab")
        }
    }

    fun isProfileGridScreen(
        visibleTexts: List<String>,
        viewIds: Map<String, String> = emptyMap(),
    ): Boolean {
        val lowerTexts = visibleTexts.map { it.lowercase(Locale.US).trim() }
        val lowerKeys = viewIds.keys.map { it.lowercase(Locale.US) }
        val hasProfileHeaderId = lowerKeys.any {
            it.contains("profile_header") || it.contains("profile_tab") ||
                it.contains("row_profile_header") || it.contains("profile_viewpager")
        }
        val tabSignals = listOf("posts", "reels", "reposts", "repost", "tagged", "tags", "shorts", "videos")
        val matchedTabs = tabSignals.count { sig ->
            lowerTexts.any { t ->
                t == sig || t.startsWith("$sig tab") || t.startsWith("$sig,") || t.contains("grid of $sig")
            }
        }
        val hasFollowStats = lowerTexts.any { it == "followers" || it == "following" || it == "edit profile" || it == "message" }
        return (hasProfileHeaderId && matchedTabs >= 1) || matchedTabs >= 2 || (hasFollowStats && matchedTabs >= 1)
    }

    fun isTabNodeMatchingName(
        wantedTab: String,
        text: String,
        desc: String,
        viewId: String,
    ): Boolean {
        val w = wantedTab.lowercase(Locale.US).trim()
        val tl = text.trim().lowercase(Locale.US)
        val dl = desc.trim().lowercase(Locale.US)
        val id = viewId.lowercase(Locale.US)
        if (w.isEmpty()) return false

        val labelMatch = tl == w || dl == w ||
            tl.startsWith("$w ") || dl.startsWith("$w ") ||
            tl.startsWith("$w,") || dl.startsWith("$w,") ||
            dl.contains("$w tab") || tl.contains("$w tab")
        if (labelMatch) return true

        return when (w) {
            "reels", "shorts" -> id.contains("profile_tab_clips") || id.contains("clips_tab") || id.contains("reels_tab") || id.contains("shorts_tab")
            "videos" -> id.contains("videos_tab") || id.contains("profile_tab_video")
            "posts" -> id.contains("profile_tab_grid") || id.contains("posts_tab")
            "reposts" -> id.contains("profile_tab_repost") || id.contains("repost_tab") || id.contains("reposts_tab")
            "tagged" -> id.contains("profile_tab_tagged") || id.contains("tagged_tab") || id.contains("tag_tab")
            else -> false
        }
    }

    fun isPreferredTabNode(
        appLabel: String,
        contentType: String,
        text: String,
        desc: String,
        viewId: String,
    ): Boolean {
        val t = text.trim()
        val d = desc.trim()
        val id = viewId.lowercase(Locale.US)
        if (isForbiddenTabLabel(t) || isForbiddenTabLabel(d)) return false
        if (id.contains("repost") || id.contains("tagged") || id.contains("tag_tab")) return false

        val wantedTabs = preferredTabLabels(appLabel, contentType)
        return wantedTabs.any { wanted -> isTabNodeMatchingName(wanted, t, d, id) }
    }

    fun isGridThumbnailLabel(
        contentType: String,
        text: String,
        desc: String,
        viewId: String,
    ): Boolean {
        val combined = "$text $desc".lowercase(Locale.US)
        val id = viewId.lowercase(Locale.US)
        if (isForbiddenTabLabel(text) || isForbiddenTabLabel(desc)) return false
        if (combined.contains("row 1, column 1") || combined.contains("row 1 column 1")) return true
        if (combined.contains("reel by ") || combined.contains("video by ") || combined.contains("post by ") ||
            combined.contains("photo by ") || combined.contains("short by ")
        ) {
            return true
        }
        if (contentType.equals("reel", ignoreCase = true) &&
            (id.contains("clips_grid_item") || id.contains("reel_grid") || id.contains("media_set_row_content_identifier"))
        ) {
            return true
        }
        if ((contentType.equals("post", ignoreCase = true) || contentType.equals("photo", ignoreCase = true)) &&
            (id.contains("image_button") || id.contains("media_set_row_content_identifier"))
        ) {
            return true
        }
        if (id.contains("grid_item") || id.contains("thumbnail_view") || id.contains("preview_image")) {
            return true
        }
        return false
    }

    fun scoreCandidate(
        target: AutoFindTarget,
        visibleTexts: List<String>,
        liveEngagement: EngagementMetrics?,
        allowEngagementOnlyInAccount: Boolean = false,
    ): AutoFindMatchScore {
        val joined = visibleTexts.joinToString(" ").lowercase(Locale.US)
        if (joined.isBlank() && (liveEngagement == null || liveEngagement.isEmpty())) {
            return AutoFindMatchScore(0.0, false, emptyList(), rejectionReason = "empty_screen")
        }

        val matchedFields = mutableListOf<String>()
        var score = 0.0

        val targetAccount = normalizeHandle(target.accountOrChannel)
        var accountMatched = false
        if (targetAccount != null) {
            val bare = targetAccount.removePrefix("@")
            val compactBare = bare.replace(Regex("""[^a-z0-9]"""), "")
            val compactJoined = joined.replace(" ", "")
            val compactAlphaNum = joined.replace(Regex("""[^a-z0-9]"""), "")
            if (joined.contains(targetAccount) ||
                joined.contains(bare) ||
                (bare.length >= 4 && compactJoined.contains(bare)) ||
                (compactBare.length >= 4 && compactAlphaNum.contains(compactBare))
            ) {
                accountMatched = true
                score += 4.0
                matchedFields += "account"
            }
        }

        val textTokens = extractMeaningfulTokens(
            listOfNotNull(target.title, target.caption).joinToString(" ")
        )
        var textOverlapRatio = 0.0
        var textHits = 0
        if (textTokens.isNotEmpty()) {
            val screenTokens = extractMeaningfulTokens(joined).toSet()
            textHits = textTokens.count { tok -> tok in screenTokens || joined.contains(tok) }
            textOverlapRatio = textHits.toDouble() / textTokens.size.toDouble()
            if (textHits > 0) {
                score += (textOverlapRatio * 5.0)
                if (textOverlapRatio >= 0.45 || textHits >= 3) {
                    matchedFields += "caption"
                }
            }
        }

        var targetMetricCount = 0
        var matchedMetricCount = 0
        var closeDriftCount = 0
        var mismatchedMetricCount = 0
        val want = target.targetEngagement
        if (want != null && !want.isEmpty()) {
            val checks = listOf(
                Triple("views", want.views, want.viewsRaw) to (liveEngagement?.views to liveEngagement?.viewsRaw),
                Triple("likes", want.likes, want.likesRaw) to (liveEngagement?.likes to liveEngagement?.likesRaw),
                Triple("shares", want.shares, want.sharesRaw) to (liveEngagement?.shares to liveEngagement?.sharesRaw),
                Triple("comments", want.comments, want.commentsRaw) to (liveEngagement?.comments to liveEngagement?.commentsRaw),
                Triple("reposts", want.reposts, want.repostsRaw) to (liveEngagement?.reposts to liveEngagement?.repostsRaw),
                Triple("saved", want.saved, want.savedRaw) to (liveEngagement?.saved to liveEngagement?.savedRaw),
            )
            for ((wantEntry, liveEntry) in checks) {
                val (label, wantVal, wantRaw) = wantEntry
                val (liveVal, liveRaw) = liveEntry
                if (wantVal == null) continue
                targetMetricCount++
                if (liveVal == null) continue
                val weight = if (label == "views") 4.0 else 3.5
                if (engagementValueMatches(wantVal, wantRaw, liveVal, liveRaw)) {
                    matchedMetricCount++
                    score += weight
                    matchedFields += label
                } else if (engagementValueNearDrift(wantVal, liveVal, wantRaw, liveRaw)) {
                    closeDriftCount++
                    score += 1.5
                    matchedFields += "$label(~)"
                } else {
                    mismatchedMetricCount++
                    score -= 2.5
                }
            }
            // When no numeric save count is shown, still credit matching boolean saved state.
            if (want.saved == null && want.isSaved && liveEngagement?.saved == null && liveEngagement?.isSaved == true) {
                targetMetricCount++
                matchedMetricCount++
                score += 2.5
                matchedFields += "saved"
            }
        }

        val strongInAccountMetrics = allowEngagementOnlyInAccount &&
            ((matchedMetricCount >= 3 && mismatchedMetricCount == 0) ||
                (targetMetricCount >= 2 && matchedMetricCount == targetMetricCount && mismatchedMetricCount == 0) ||
                (matchedMetricCount >= 2 && closeDriftCount >= 1 && mismatchedMetricCount == 0))

        // Only allow metrics-only matching when inside a verified target account session and no conflicting @handle is visible.
        val handleRegex = Regex("""(?<![a-zA-Z0-9._%+-])@[a-zA-Z0-9._]{2,40}""")
        val hasConflictingHandle = targetAccount != null && !accountMatched && visibleTexts.any { raw ->
            val h = handleRegex.find(raw)?.value?.lowercase(Locale.US)
            h != null && h != targetAccount
        }
        val universalAllMetricsMatch = allowEngagementOnlyInAccount &&
            !hasConflictingHandle &&
            matchedMetricCount >= 3 &&
            mismatchedMetricCount == 0

        val wrongAccount = targetAccount != null && !accountMatched &&
            (hasConflictingHandle || (!strongInAccountMetrics && !universalAllMetricsMatch))
        val clearMetricMismatch = mismatchedMetricCount > 0 && matchedMetricCount == 0 && closeDriftCount == 0 && textOverlapRatio < 0.75

        val isExactMatch = when {
            wrongAccount -> false
            clearMetricMismatch -> false
            strongInAccountMetrics -> true
            universalAllMetricsMatch -> true
            accountMatched && matchedMetricCount >= 2 && mismatchedMetricCount <= 1 -> true
            accountMatched && targetMetricCount == 1 && matchedMetricCount == 1 && textHits >= 1 -> true
            accountMatched && matchedMetricCount >= 1 && closeDriftCount >= 1 && mismatchedMetricCount == 0 -> true
            accountMatched && (textOverlapRatio >= 0.55 || textHits >= 4) && mismatchedMetricCount == 0 -> true
            accountMatched && matchedMetricCount >= 1 && textOverlapRatio >= 0.35 -> true
            targetAccount == null && matchedMetricCount >= 2 && textOverlapRatio >= 0.45 -> true
            targetAccount == null && targetMetricCount == 0 && textOverlapRatio >= 0.80 && textHits >= 3 -> true
            else -> false
        }

        val rejectionReason = when {
            isExactMatch -> null
            hasConflictingHandle -> "wrong_account_handle"
            wrongAccount -> "account_not_matched"
            clearMetricMismatch -> "metric_mismatch"
            else -> "insufficient_evidence"
        }

        return AutoFindMatchScore(
            score = score.coerceAtLeast(0.0),
            isExactMatch = isExactMatch,
            matchedFields = matchedFields,
            matchedMetricCount = matchedMetricCount,
            targetMetricCount = targetMetricCount,
            mismatchedMetricCount = mismatchedMetricCount,
            rejectionReason = rejectionReason,
        )
    }

    /**
     * Small positive live-drift helper for posts/reels that gained a few likes/comments/shares
     * since capture time (e.g. 342 -> 346, 1.2K -> 1.3K). Used strictly alongside other exact
     * metric matches.
     */
    fun engagementValueNearDrift(
        targetValue: Long,
        liveValue: Long,
        targetRaw: String? = null,
        liveRaw: String? = null,
    ): Boolean {
        if (liveValue < targetValue) return false
        val diff = liveValue - targetValue
        val maxPercentDrift = (targetValue * 0.10).toLong().coerceAtLeast(5L)
        val approxStep = if (EngagementMetricsRules.isAbbreviatedRaw(targetRaw) ||
            EngagementMetricsRules.isAbbreviatedRaw(liveRaw)
        ) {
            maxOf(
                EngagementMetricsRules.abbreviationToleranceStep(targetRaw),
                EngagementMetricsRules.abbreviationToleranceStep(liveRaw),
            )
        } else {
            0L
        }
        val maxDrift = maxOf(maxPercentDrift, approxStep)
        return diff in 1L..maxDrift
    }

    fun engagementValueMatches(
        targetValue: Long,
        targetRaw: String?,
        liveValue: Long,
        liveRaw: String?,
    ): Boolean {
        if (targetValue == liveValue) return true
        val targetApprox = EngagementMetricsRules.isAbbreviatedRaw(targetRaw)
        val liveApprox = EngagementMetricsRules.isAbbreviatedRaw(liveRaw)
        if (targetApprox && liveApprox) {
            if (targetRaw != null && liveRaw != null &&
                targetRaw.trim().equals(liveRaw.trim(), ignoreCase = true)
            ) {
                return true
            }
            val tolerance = (targetValue * 0.015).toLong().coerceAtLeast(10L)
            return abs(targetValue - liveValue) <= tolerance
        }
        if (targetApprox != liveApprox) {
            val approx = if (targetApprox) targetValue else liveValue
            val exact = if (targetApprox) liveValue else targetValue
            val approxRaw = if (targetApprox) targetRaw else liveRaw
            val step = EngagementMetricsRules.abbreviationToleranceStep(approxRaw)
            return step > 0L && abs(approx - exact) <= step
        }
        return false
    }

    fun accountMatchesLabel(targetAccount: String?, candidateText: String): Boolean {
        val normTarget = normalizeHandle(targetAccount)?.removePrefix("@") ?: return false
        val normCandidate = candidateText.lowercase(Locale.US).replace(Regex("""[^a-z0-9._]"""), "")
        if (normTarget.length < 2 || normCandidate.isBlank()) return false
        return normCandidate == normTarget || normCandidate.contains(normTarget)
    }

    fun normalizeHandle(raw: String?): String? {
        val cleaned = raw
            ?.trim()
            ?.lowercase(Locale.US)
            ?.replace(Regex("""^by\s+"""), "")
            ?.replace(Regex("""[^a-z0-9@._]+"""), " ")
            ?.trim()
            ?.takeIf { it.length >= 2 && it != "null" }
            ?: return null
        val handleToken = cleaned.split(Regex("""\s+"""))
            .firstOrNull { it.startsWith("@") && it.length >= 3 }
        return handleToken ?: cleaned
    }

    fun extractMeaningfulTokens(raw: String): List<String> = raw
        .lowercase(Locale.US)
        .replace(Regex("""[^a-z0-9\s]+"""), " ")
        .split(Regex("""\s+"""))
        .filter { it.length >= 3 && it !in stopWords }
        .distinct()
        .take(18)

    /**
     * Checks whether a clickable list/search row (e.g. a YouTube video/Short search result or
     * channel upload row) matches the target item strongly enough to tap it directly instead of
     * scrolling past it.
     */
    fun isMatchingContentListItem(
        target: AutoFindTarget,
        rowText: String,
        rowDesc: String,
    ): Boolean {
        val combined = "$rowText $rowDesc".trim()
        if (combined.length < 4) return false
        val lower = combined.lowercase(Locale.US)
        if (isForbiddenTabLabel(rowText) || isForbiddenTabLabel(rowDesc)) return false
        if (lower in setOf("home", "shorts", "subscriptions", "you", "library", "search", "explore", "reels")) {
            return false
        }

        val targetTokens = extractMeaningfulTokens(
            listOfNotNull(target.title, target.caption).joinToString(" "),
        )
        if (targetTokens.isEmpty()) {
            val acc = target.primaryAccountQuery() ?: return false
            return accountMatchesLabel(acc, combined) && combined.length > acc.length + 6
        }

        val rowTokens = extractMeaningfulTokens(lower).toSet()
        val hits = targetTokens.count { tok -> tok in rowTokens || (tok.length >= 5 && lower.contains(tok)) }
        val ratio = hits.toDouble() / targetTokens.size.toDouble()

        val acc = normalizeHandle(target.accountOrChannel)?.removePrefix("@")
        val accHit = acc != null && acc.length >= 3 && lower.contains(acc)

        return (targetTokens.size == 1 && hits == 1 && accHit) ||
            (hits >= 2 && ratio >= 0.45) ||
            hits >= 3 ||
            (hits >= 1 && accHit && ratio >= 0.30)
    }

    /**
     * Matches a WhatsApp chat list row or conversation toolbar title against the saved contact
     * or group name while rejecting partial accidental hits on unrelated names.
     */
    fun matchesWhatsAppChatName(targetContact: String, candidateText: String): Boolean {
        val want = targetContact.trim().lowercase(Locale.US).replace(Regex("""\s+"""), " ")
        val got = candidateText.trim().lowercase(Locale.US).replace(Regex("""\s+"""), " ")
        if (want.length < 2 || got.length < 2) return false
        if (got == want) return true
        // WhatsApp accessibility labels often append status/time/unread counts after the name.
        if (got.startsWith("$want,") || got.startsWith("$want ") || got.startsWith("$want\n")) return true
        val wantTokens = extractMeaningfulTokens(want)
        if (wantTokens.isEmpty()) return got.contains(want)
        val gotTokens = extractMeaningfulTokens(got).toSet()
        val hits = wantTokens.count { it in gotTokens }
        return hits == wantTokens.size
    }

    /**
     * True when WhatsApp is already displaying the exact target conversation screen.
     */
    fun isWhatsAppConversationOpen(
        targetContact: String,
        visibleTexts: List<String>,
        viewIds: Map<String, String>,
    ): Boolean {
        val headerTitle = viewIds.entries.firstOrNull { (id, v) ->
            val lowerId = id.lowercase(Locale.US)
            (lowerId.contains("conversation_contact_name") || lowerId.contains("toolbar_title")) && v.isNotBlank()
        }?.value
        if (headerTitle != null && matchesWhatsAppChatName(targetContact, headerTitle)) {
            return true
        }
        val hasComposer = viewIds.keys.any { id ->
            val lowerId = id.lowercase(Locale.US)
            lowerId.contains("entry") || lowerId.contains("compose") || lowerId.contains("voice_note_btn")
        } || visibleTexts.any {
            val l = it.trim().lowercase(Locale.US)
            l == "message" || l == "type a message" || l == "voice message"
        }
        return hasComposer && visibleTexts.take(8).any { matchesWhatsAppChatName(targetContact, it) }
    }

    /**
     * Rejects WhatsApp avatar / profile photo views so Auto-Find NEVER opens the contact photo
     * popup instead of opening the actual chat or channel.
     */
    fun isWhatsAppAvatarOrPhotoNode(
        className: String,
        viewId: String,
        rightPx: Int,
        screenWidthPx: Int,
    ): Boolean {
        val lowerClass = className.lowercase(Locale.US)
        if (lowerClass.contains("imageview") || lowerClass.contains("imagebutton")) return true
        val lowerId = viewId.lowercase(Locale.US)
        if (lowerId.contains("contact_photo") ||
            lowerId.contains("profile_pic") ||
            lowerId.contains("avatar") ||
            lowerId.contains("thumbnail") ||
            lowerId.contains("row_photo") ||
            lowerId.contains("chat_photo") ||
            lowerId.contains("community_icon") ||
            lowerId.contains("group_photo") ||
            lowerId.contains("status_avatar") ||
            lowerId.contains("channel_icon") ||
            lowerId.contains("photo_view") ||
            lowerId.contains("picture")
        ) {
            return true
        }
        // On WhatsApp lists, the avatar column sits in the leftmost ~25% of the screen.
        return screenWidthPx > 0 && rightPx > 0 && rightPx < (screenWidthPx * 0.25f).toInt()
    }

    /**
     * True when WhatsApp is showing a quick contact profile-photo preview dialog instead of a chat.
     */
    fun isWhatsAppProfilePhotoDialog(
        visibleTexts: List<String>,
        viewIds: Map<String, String>,
    ): Boolean {
        val hasPopupId = viewIds.keys.any { raw ->
            val id = raw.lowercase(Locale.US)
            id.contains("quick_contact") ||
                id.contains("profile_photo_view") ||
                id.contains("picture_preview") ||
                id.contains("contact_photo_view")
        }
        if (hasPopupId) return true
        val lower = visibleTexts.map { it.trim().lowercase(Locale.US) }.toSet()
        val hasComposer = viewIds.keys.any { it.lowercase(Locale.US).contains("entry") }
        if (hasComposer) return false
        val hasChatActions = listOf("message", "voice call", "video call", "info").count { it in lower } >= 3
        if (hasChatActions && visibleTexts.size <= 14) return true
        return lower.any { it == "profile photo" || it == "view photo" || it == "photo preview" } && visibleTexts.size <= 10
    }

    /**
     * True when a node represents WhatsApp's Updates / Status / Channels bottom tab.
     */
    fun isWhatsAppUpdatesTabNode(text: String, desc: String, viewId: String): Boolean {
        val t = text.trim().lowercase(Locale.US)
        val d = desc.trim().lowercase(Locale.US)
        val id = viewId.lowercase(Locale.US)
        if (id.contains("updates_tab") || id.contains("status_tab") || id.contains("tab_updates") || id.contains("tab_status")) {
            return true
        }
        return t == "updates" || t == "status" ||
            d == "updates" || d == "status" ||
            d.startsWith("updates,") || d.startsWith("status,") ||
            d.contains("updates tab") || d.contains("status tab")
    }

    /**
     * True when a node represents WhatsApp's Communities bottom tab.
     */
    fun isWhatsAppCommunitiesTabNode(text: String, desc: String, viewId: String): Boolean {
        val t = text.trim().lowercase(Locale.US)
        val d = desc.trim().lowercase(Locale.US)
        val id = viewId.lowercase(Locale.US)
        if (id.contains("community_tab") || id.contains("communities_tab") || id.contains("tab_community") || id.contains("tab_communities")) {
            return true
        }
        return t == "communities" || t == "community" ||
            d == "communities" || d == "community" ||
            d.startsWith("communities,") || d.startsWith("community,") ||
            d.contains("communities tab") || d.contains("community tab")
    }

    /**
     * Human-readable description of which tab/strategy Auto-Find will check first for an item.
     */
    fun describeStrategyHint(appLabel: String, contentType: String, caption: String? = null): String {
        val app = appLabel.lowercase(Locale.US)
        val type = contentType.lowercase(Locale.US)
        val hint = caption.orEmpty().lowercase(Locale.US)
        if (app == "whatsapp") {
            return when {
                type == "community" || hint.contains("community") || hint.contains("announcement") ->
                    "Will check: Communities → inner group/chat (avatars blocked)"
                type in setOf("story", "status", "channel", "update") || hint.contains("channel") || hint.contains("following") ->
                    "Will check: Updates / Status / Following tab (avatars blocked)"
                else ->
                    "Will check: Chats → Search → Updates → Communities (avatars blocked)"
            }
        }
        val tabs = scanTabOrder(appLabel, contentType)
        return if (tabs.isNotEmpty()) {
            "Will scan tabs: ${tabs.joinToString(" → ")}"
        } else {
            "Will search & compare account, caption, and engagement counts"
        }
    }
}

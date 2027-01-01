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
)

/**
 * Pure-JVM scorer for Accessibility-guided Auto-Find. Compares live on-screen account/handle,
 * title/caption tokens, and likes/comments/shares/reposts against the captured target.
 * Rejects wrong accounts even if engagement counts coincidentally match.
 */
object AutoFindMatcher {

    private val stopWords = setOf(
        "the", "and", "for", "with", "that", "this", "from", "you", "your", "are",
        "was", "were", "have", "has", "had", "not", "but", "out", "about", "into",
        "like", "likes", "comment", "comments", "share", "shares", "repost", "reposts",
        "reel", "reels", "video", "videos", "post", "posts", "short", "shorts", "view", "views",
        "follow", "following", "subscribe", "subscribed", "more", "less",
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

    /**
     * Detects when the app is displaying an account profile header + tab strip (e.g. Posts / Reels / Reposts / Tagged)
     * instead of an opened full-screen Reel / Short / Post viewer. Prevents Auto-Find from horizontally
     * swiping across profile tabs or mis-scoring a profile grid.
     */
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
        if (wantedTabs.isEmpty()) return false
        val wantedLower = wantedTabs.map { it.lowercase(Locale.US) }

        val labelMatch = wantedLower.any { w ->
            val tl = t.lowercase(Locale.US)
            val dl = d.lowercase(Locale.US)
            tl == w || dl == w ||
                tl.startsWith("$w ") || dl.startsWith("$w ") ||
                tl.startsWith("$w,") || dl.startsWith("$w,") ||
                dl.contains("$w tab")
        }
        if (labelMatch) return true

        val type = contentType.lowercase(Locale.US)
        return when {
            type == "reel" && (id.contains("profile_tab_clips") || id.contains("clips_tab") || id.contains("reels_tab") || id.contains("shorts_tab")) -> true
            type == "video" && (id.contains("videos_tab") || id.contains("profile_tab_video")) -> true
            (type == "post" || type == "photo") && (id.contains("profile_tab_grid") || id.contains("posts_tab")) -> true
            else -> false
        }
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
        if (contentType.equals("reel", ignoreCase = true) &&
            (combined.contains("reel by ") || id.contains("clips_grid_item") || id.contains("reel_grid") || id.contains("media_set_row_content_identifier"))
        ) {
            return true
        }
        if ((contentType.equals("post", ignoreCase = true) || contentType.equals("photo", ignoreCase = true)) &&
            (combined.contains("photo by ") || combined.contains("post by ") || id.contains("image_button") || id.contains("media_set_row_content_identifier"))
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
            return AutoFindMatchScore(0.0, false, emptyList())
        }

        val matchedFields = mutableListOf<String>()
        var score = 0.0

        // 1. Account / handle check (strong anchor; prevents false positives on wrong creators).
        val targetAccount = normalizeHandle(target.accountOrChannel)
        var accountMatched = false
        if (targetAccount != null) {
            val bare = targetAccount.removePrefix("@")
            val compactJoined = joined.replace(" ", "")
            if (joined.contains(targetAccount) ||
                joined.contains(bare) ||
                (bare.length >= 4 && compactJoined.contains(bare))
            ) {
                accountMatched = true
                score += 4.0
                matchedFields += "account"
            }
        }

        // 2. Title + caption token overlap.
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

        // 3. Engagement metrics comparison (likes, comments, shares, reposts).
        var targetMetricCount = 0
        var matchedMetricCount = 0
        var mismatchedMetricCount = 0
        val want = target.targetEngagement
        if (want != null && !want.isEmpty()) {
            val checks = listOf(
                Triple("likes", want.likes, want.likesRaw) to (liveEngagement?.likes to liveEngagement?.likesRaw),
                Triple("comments", want.comments, want.commentsRaw) to (liveEngagement?.comments to liveEngagement?.commentsRaw),
                Triple("shares", want.shares, want.sharesRaw) to (liveEngagement?.shares to liveEngagement?.sharesRaw),
                Triple("reposts", want.reposts, want.repostsRaw) to (liveEngagement?.reposts to liveEngagement?.repostsRaw),
            )
            for ((wantEntry, liveEntry) in checks) {
                val (label, wantVal, wantRaw) = wantEntry
                val (liveVal, liveRaw) = liveEntry
                if (wantVal == null) continue
                targetMetricCount++
                if (liveVal == null) continue
                if (engagementValueMatches(wantVal, wantRaw, liveVal, liveRaw)) {
                    matchedMetricCount++
                    score += 3.0
                    matchedFields += label
                } else {
                    mismatchedMetricCount++
                    score -= 2.5
                }
            }
        }

        // Hard rejection if an expected account is explicitly missing (unless already verified inside that account's feed
        // with 3+ exact engagement counts matching and zero mismatches).
        val strongInAccountMetrics = allowEngagementOnlyInAccount &&
            matchedMetricCount >= 3 &&
            mismatchedMetricCount == 0
        val wrongAccount = targetAccount != null && !accountMatched && !strongInAccountMetrics

        // Reject if we observed concrete engagement numbers and none matched (with at least 1 clear mismatch).
        val clearMetricMismatch = mismatchedMetricCount > 0 && matchedMetricCount == 0 && textOverlapRatio < 0.75

        val isExactMatch = when {
            wrongAccount -> false
            clearMetricMismatch -> false
            // Strong in-account engagement fingerprint match (3+ of likes/comments/shares/reposts match, 0 mismatches).
            strongInAccountMetrics -> true
            // Account + >=2 engagement metrics match (handles same-account reels cleanly).
            accountMatched && matchedMetricCount >= 2 && mismatchedMetricCount <= 1 -> true
            // Account + all available target metric (when only 1 metric was captured) + any caption overlap.
            accountMatched && targetMetricCount == 1 && matchedMetricCount == 1 && textHits >= 1 -> true
            // Account + strong caption match + no conflicting metrics.
            accountMatched && (textOverlapRatio >= 0.55 || textHits >= 4) && mismatchedMetricCount == 0 -> true
            // Account + 1 matching metric + solid caption match.
            accountMatched && matchedMetricCount >= 1 && textOverlapRatio >= 0.35 -> true
            // When account wasn't captured, require strong caption + >=2 matching metrics.
            targetAccount == null && matchedMetricCount >= 2 && textOverlapRatio >= 0.45 -> true
            // When account wasn't captured and no metrics exist, require very high caption match.
            targetAccount == null && targetMetricCount == 0 && textOverlapRatio >= 0.80 && textHits >= 3 -> true
            else -> false
        }

        return AutoFindMatchScore(
            score = score.coerceAtLeast(0.0),
            isExactMatch = isExactMatch,
            matchedFields = matchedFields,
        )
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
            // One side is rounded (e.g. "12.5K") and the other is exact (e.g. 12,489).
            val approx = if (targetApprox) targetValue else liveValue
            val exact = if (targetApprox) liveValue else targetValue
            val approxRaw = if (targetApprox) targetRaw else liveRaw
            val step = when (approxRaw?.trim()?.lastOrNull()?.uppercaseChar()) {
                'K' -> 50L
                'M' -> 50_000L
                'B' -> 50_000_000L
                else -> 0L
            }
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
}

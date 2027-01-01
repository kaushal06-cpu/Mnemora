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

    fun scoreCandidate(
        target: AutoFindTarget,
        visibleTexts: List<String>,
        liveEngagement: EngagementMetrics?,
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

        // Hard rejection if an expected account is explicitly missing.
        val wrongAccount = targetAccount != null && !accountMatched

        // Reject if we observed concrete engagement numbers and none matched (with at least 1 clear mismatch).
        val clearMetricMismatch = mismatchedMetricCount > 0 && matchedMetricCount == 0 && textOverlapRatio < 0.75

        val isExactMatch = when {
            wrongAccount -> false
            clearMetricMismatch -> false
            // Account + >=2 engagement metrics match (handles same-account reels cleanly).
            accountMatched && matchedMetricCount >= 2 && mismatchedMetricCount <= 1 -> true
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

package app.mnemora.domain

/**
 * Honest 3-tier classification of how completely a screen item was captured.
 * Ensures Mnemora explicitly distinguishes complete captures, partial captures,
 * and limited captures instead of implying everything was recorded.
 */
enum class CaptureCompleteness(val label: String) {
    COMPLETE("Complete"),
    PARTIAL("Partial"),
    LIMITED("Limited"),
}

data class CaptureCompletenessAssessment(
    val level: CaptureCompleteness,
    val missingDetails: List<String>,
) {
    fun shortNote(): String = when (level) {
        CaptureCompleteness.COMPLETE -> "Captured cleanly"
        CaptureCompleteness.PARTIAL -> "Partial · missing ${missingDetails.joinToString(", ")}"
        CaptureCompleteness.LIMITED -> "Limited · ${missingDetails.joinToString(", ")}"
    }
}

object CaptureCompletenessRules {

    fun assess(item: ScreenItemRecord): CaptureCompletenessAssessment {
        val missing = mutableListOf<String>()
        val hasTitleOrCaption = !item.title.isNullOrBlank() || !item.caption.isNullOrBlank()
        val hasAccount = !item.accountOrChannel.isNullOrBlank()
        val hasSnapshot = !item.encryptedSnapshotPath.isNullOrBlank()
        val linkTier = BrowserAndLinkRules.navigationTier(
            url = item.urlOrDeepLink,
            linkOrigin = item.linkOrigin,
            hasSearchableContent = hasTitleOrCaption || hasAccount || !item.searchWords.isNullOrBlank(),
        )

        if (linkTier != NavigationTier.EXACT_DESTINATION) {
            missing.add("direct URL")
        }
        if (!hasTitleOrCaption) {
            missing.add("title/text")
        }
        if (!hasSnapshot && item.eventKind == "screen_item" && item.contentType !in setOf("search", "chat")) {
            missing.add("snapshot")
        }
        if (item.uncertain) {
            missing.add("uncertain fields")
        }

        val level = when {
            !item.uncertain && hasTitleOrCaption && linkTier == NavigationTier.EXACT_DESTINATION ->
                CaptureCompleteness.COMPLETE
            hasTitleOrCaption || hasAccount || hasSnapshot ->
                CaptureCompleteness.PARTIAL
            else ->
                CaptureCompleteness.LIMITED
        }
        return CaptureCompletenessAssessment(level = level, missingDetails = missing.distinct())
    }
}

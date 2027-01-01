package app.mnemora.domain

/**
 * One chronological step inside a reconstructed activity sequence around a target memory item.
 */
data class ContextStep(
    val relation: String, // "before" | "target" | "after"
    val appLabel: String,
    val contentType: String,
    val summary: String,
    val timestampMs: Long,
    val timezoneId: String,
    val durationMs: Long?,
)

data class ReconstructedContext(
    val before: List<ContextStep>,
    val target: ContextStep,
    val after: List<ContextStep>,
) {
    fun isEmpty(): Boolean = before.isEmpty() && after.isEmpty()

    fun formatCompactChain(): String {
        val parts = (before + target + after).map { step ->
            val time = AppSwitchFormatter.formatClockTime(step.timestampMs, step.timezoneId)
            val marker = if (step.relation == "target") "[${step.appLabel}]" else step.appLabel
            "$marker ($time)"
        }
        return parts.joinToString(" → ")
    }
}

/**
 * Pure-JVM Context Reconstructor linking any screen item or query match to what actually happened
 * immediately before and after it using real recorded switches and items with timestamps.
 */
object ContextReconstructor {

    private const val DEFAULT_WINDOW_MS = 20L * 60L * 1000L // 20 minutes around target

    fun reconstructAround(
        targetId: String,
        targetAppLabel: String,
        targetContentType: String,
        targetSummary: String,
        targetStartMs: Long,
        targetEndMs: Long?,
        targetTimezoneId: String,
        switches: List<AppSwitchRecord>,
        items: List<ScreenItemRecord>,
        maxStepsEachSide: Int = 3,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): ReconstructedContext {
        val anchorEnd = targetEndMs ?: targetStartMs
        val targetStep = ContextStep(
            relation = "target",
            appLabel = targetAppLabel,
            contentType = targetContentType,
            summary = targetSummary.take(120),
            timestampMs = targetStartMs,
            timezoneId = targetTimezoneId,
            durationMs = targetEndMs?.let { (it - targetStartMs).coerceAtLeast(0L) },
        )

        val candidates = mutableListOf<ContextStep>()

        // Prefer richer ScreenItem records (titles, searches, URLs) over bare app switches when close in time.
        val nearbyItems = items.filter {
            it.id != targetId &&
                it.startTimeMs in (targetStartMs - windowMs)..(anchorEnd + windowMs)
        }
        nearbyItems.forEach { item ->
            val summary = when {
                item.contentType == "search" && !item.searchWords.isNullOrBlank() -> "Searched \"${item.searchWords}\""
                !item.title.isNullOrBlank() -> item.title
                !item.caption.isNullOrBlank() -> item.caption
                !item.accountOrChannel.isNullOrBlank() -> item.accountOrChannel
                else -> "${item.appLabel} ${item.contentType}"
            }.take(110)
            candidates.add(
                ContextStep(
                    relation = if (item.startTimeMs <= targetStartMs) "before" else "after",
                    appLabel = item.appLabel,
                    contentType = item.contentType,
                    summary = summary,
                    timestampMs = item.startTimeMs,
                    timezoneId = item.timezoneId,
                    durationMs = item.durationMs(),
                ),
            )
        }

        // Add app switches that aren't already represented by an item in the same app within 30s.
        switches.filter {
            it.id != targetId &&
                it.startTimeMs in (targetStartMs - windowMs)..(anchorEnd + windowMs)
        }.forEach { sw ->
            val duplicateItem = candidates.any {
                it.appLabel.equals(sw.appLabel, ignoreCase = true) &&
                    kotlin.math.abs(it.timestampMs - sw.startTimeMs) < 30_000L
            }
            val matchesTargetMoment = sw.appLabel.equals(targetAppLabel, ignoreCase = true) &&
                kotlin.math.abs(sw.startTimeMs - targetStartMs) < 10_000L
            if (!duplicateItem && !matchesTargetMoment) {
                candidates.add(
                    ContextStep(
                        relation = if (sw.startTimeMs <= targetStartMs) "before" else "after",
                        appLabel = sw.appLabel,
                        contentType = "app_switch",
                        summary = sw.accountOrChat?.let { "Opened ${sw.appLabel} ($it)" } ?: "Opened ${sw.appLabel}",
                        timestampMs = sw.startTimeMs,
                        timezoneId = sw.timezoneId,
                        durationMs = sw.durationMs(),
                    ),
                )
            }
        }

        val before = candidates
            .filter { it.relation == "before" }
            .sortedByDescending { it.timestampMs }
            .distinctBy { "${it.appLabel}|${it.summary}|${it.timestampMs / 15_000L}" }
            .take(maxStepsEachSide)
            .reversed()

        val after = candidates
            .filter { it.relation == "after" }
            .sortedBy { it.timestampMs }
            .distinctBy { "${it.appLabel}|${it.summary}|${it.timestampMs / 15_000L}" }
            .take(maxStepsEachSide)

        return ReconstructedContext(
            before = before,
            target = targetStep,
            after = after,
        )
    }
}

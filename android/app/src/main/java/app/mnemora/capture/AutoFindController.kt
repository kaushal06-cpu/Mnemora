package app.mnemora.capture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import app.mnemora.domain.AutoFindCandidateChoice
import app.mnemora.domain.AutoFindCandidateSummary
import app.mnemora.domain.AutoFindMatcher
import app.mnemora.domain.AutoFindTarget
import app.mnemora.domain.EngagementMetrics
import app.mnemora.domain.EngagementMetricsRules
import app.mnemora.domain.ExactFindActionSafety
import app.mnemora.domain.ExactFindAdapterRegistry
import app.mnemora.domain.ExactFindAppAdapter
import app.mnemora.domain.ExactFindLogEntry
import app.mnemora.domain.ExactFindMetricComparison
import app.mnemora.domain.ExactFindOutcome
import app.mnemora.domain.ExactFindPipeline
import app.mnemora.domain.ExactFindScreenSnapshot
import app.mnemora.domain.ExactFindSessionLog
import app.mnemora.domain.ExactFindStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bounded, user-initiated Accessibility-guided Auto-Find controller.
 *
 * Strict 6-step exact-find pipeline:
 * 1. Open the app and exact account, then verify the account header.
 * 2. Read the saved content type.
 * 3. Navigate ONLY to that content type's mapped section (no fallback tabs).
 * 4. Shortlist items there, scrolling as needed (views first where visible).
 * 5. Compare views -> likes -> shares -> comments -> reposts (skip unknowns, allow growth and
 *    K/M/B/lakh/crore abbreviations, break ties with caption and posted date).
 * 6. Open the item and re-verify account + counts on the open screen.
 *
 * Publishes live comparison text, step logs, and exact/ambiguous/failed outcomes with limits.
 */
object AutoFindController {

    private enum class Step {
        OPEN_SEARCH,
        TYPE_QUERY,
        SELECT_ACCOUNT,
        SELECT_TAB,
        OPEN_FIRST_ITEM,
        SCAN_AND_SCROLL,
        RETURN_TO_PROFILE,
        WHATSAPP_FIND_CHAT,
    }

    private data class Session(
        val target: AutoFindTarget,
        val adapter: ExactFindAppAdapter?,
        val expectedPackage: String?,
        var step: Step,
        val startedAtMs: Long,
        val strictSection: String?,
        var lastActionMs: Long = 0L,
        var totalScrollCount: Int = 0,
        var searchClickAttempts: Int = 0,
        var typeAttempts: Int = 0,
        var accountSelectAttempts: Int = 0,
        var accountVerifyAttempts: Int = 0,
        var tabSelectAttempts: Int = 0,
        var openItemAttempts: Int = 0,
        var waSearchClicked: Boolean = false,
        var waQueryTyped: Boolean = false,
        var waSearchExhausted: Boolean = false,
        var waCheckedUpdatesTab: Boolean = false,
        var waUpdatesTabTapped: Boolean = false,
        var waPreferUpdatesTab: Boolean = false,
        var waCheckedCommunitiesTab: Boolean = false,
        var waCommunitiesTabTapped: Boolean = false,
        var waPreferCommunitiesTab: Boolean = false,
        var waSearchMisses: Int = 0,
        var waUpdatesScrolls: Int = 0,
        var waCommunitiesScrolls: Int = 0,
        var waAttempts: Int = 0,
        var accountVerified: Boolean = false,
        var sectionOpened: Boolean = false,
        var seenGridTileSignatures: MutableSet<String> = mutableSetOf(),
        var gridScrollCount: Int = 0,
        var lastFingerprint: String? = null,
        var stuckScrollCount: Int = 0,
        val seenFingerprints: MutableSet<String> = mutableSetOf(),
        val verifiedCandidates: MutableList<Pair<AutoFindCandidateChoice, ExactFindMetricComparison>> = mutableListOf(),
        var bestScore: Double = 0.0,
        var bestMatchedFields: List<String> = emptyList(),
        var bestLiveEngagement: EngagementMetrics? = null,
        var bestRejectionReason: String? = null,
        var bestCaptionSnippet: String? = null,
        var bestPostedDateText: String? = null,
    )

    private const val TAG = "MnemoraExactFind"
    private const val TIMEOUT_MS = 75_000L
    private const val LAUNCH_GRACE_MS = 4_000L
    private const val ACTION_PACE_MS = 850L
    private const val SETTLE_RECHECK_MS = 680L
    private const val MAX_SCROLLS_IN_SECTION = 14
    private const val MAX_STORY_FRAMES = 10
    private const val STORY_TTL_MS = 24L * 60L * 60L * 1000L
    private const val MAX_NODES = 750

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val logRecorder = ExactFindSessionLog()
    private var settleRunnable: Runnable? = null

    @Volatile
    private var active: Session? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _lastBestCandidate = MutableStateFlow<AutoFindCandidateSummary?>(null)
    val lastBestCandidate: StateFlow<AutoFindCandidateSummary?> = _lastBestCandidate.asStateFlow()

    private val _sessionLog = MutableStateFlow<List<ExactFindLogEntry>>(emptyList())
    val sessionLog: StateFlow<List<ExactFindLogEntry>> = _sessionLog.asStateFlow()

    fun isActive(): Boolean = active != null

    fun clearLastBestCandidate() {
        _lastBestCandidate.value = null
    }

    private fun logStep(
        step: ExactFindStep,
        event: String,
        detail: String,
        rejectionReason: String? = null,
    ) {
        logRecorder.record(step, event, detail, rejectionReason)
        _sessionLog.value = logRecorder.snapshot()
        val msg = buildString {
            append("[step=").append(step.stepNumber).append(":").append(step.name).append("] ")
            append(event).append(" — ").append(detail)
            if (!rejectionReason.isNullOrBlank()) append(" [rejected=").append(rejectionReason).append("]")
        }
        if (rejectionReason != null) {
            Log.d(TAG, msg)
        } else {
            Log.i(TAG, msg)
        }
    }

    /**
     * Launches WhatsApp (or WhatsApp Business) and uses Accessibility to find and open the exact
     * saved contact or group chat automatically.
     */
    fun startWhatsAppChat(
        context: Context,
        contactName: String,
        messageSnippet: String? = null,
        packageName: String? = null,
        contentType: String = "chat",
    ): Boolean {
        val cleanContact = contactName.trim()
        if (cleanContact.isBlank()) {
            showToast(context, "No WhatsApp contact or group name was saved for this chat.")
            return false
        }
        val pkg = packageName?.takeIf { it == "com.whatsapp" || it == "com.whatsapp.w4b" }
            ?: "com.whatsapp"
        IntentLaunchers.copyToClipboard(context, "Mnemora WhatsApp chat", cleanContact, toastMessage = null)

        if (!PermissionHelpers.isAccessibilityServiceEnabled(context)) {
            showToast(context, "Copied \"$cleanContact\" — turn on Accessibility to open chats automatically.")
            return IntentLaunchers.openApp(context, pkg, "WhatsApp")
        }

        val waAdapter = ExactFindAdapterRegistry.whatsapp
        val lowerType = contentType.lowercase()
        val lowerHint = messageSnippet.orEmpty().lowercase()
        val preferCommunitiesTab = lowerType == "community" ||
            lowerHint.contains("community") ||
            lowerHint.contains("announcement")
        val preferUpdatesTab = !preferCommunitiesTab && (
            lowerType in setOf("story", "status", "channel", "update") ||
                lowerHint.contains("channel") ||
                lowerHint.contains("following") ||
                lowerHint.contains("status update")
            )
        val strictWaSection = waAdapter.strictSectionFor(
            when {
                preferCommunitiesTab -> "community"
                preferUpdatesTab -> "channel"
                else -> contentType
            },
        )

        val nowMs = System.currentTimeMillis()
        val target = AutoFindTarget(
            packageName = pkg,
            appLabel = "WhatsApp",
            contentType = contentType,
            accountOrChannel = cleanContact,
            title = cleanContact,
            caption = messageSnippet,
            targetEngagement = null,
            searchQuery = cleanContact,
            profileUrl = null,
            capturedAtMs = nowMs,
        )
        synchronized(lock) {
            clearPendingSettle()
            logRecorder.clear()
            active = Session(
                target = target,
                adapter = waAdapter,
                expectedPackage = pkg,
                step = Step.WHATSAPP_FIND_CHAT,
                startedAtMs = nowMs,
                strictSection = strictWaSection ?: "Chats",
                lastActionMs = nowMs,
                waPreferUpdatesTab = preferUpdatesTab,
                waPreferCommunitiesTab = preferCommunitiesTab,
            )
            _isRunning.value = true
            _lastBestCandidate.value = null
            _statusMessage.value = when {
                preferCommunitiesTab -> "Opening WhatsApp Communities for $cleanContact…"
                preferUpdatesTab -> "Opening WhatsApp Updates for $cleanContact…"
                else -> "Opening WhatsApp chat with $cleanContact…"
            }
        }
        logStep(ExactFindStep.OPEN_APP_AND_ACCOUNT, "start_whatsapp", "contact=$cleanContact section=${strictWaSection ?: "Chats"}")
        val opened = IntentLaunchers.openApp(context, pkg, "WhatsApp")
        if (!opened) {
            cancel(context, "Could not open WhatsApp.")
            return false
        }
        return true
    }

    private fun startConversationChat(
        context: Context,
        adapter: ExactFindAppAdapter,
        contactName: String,
        messageSnippet: String?,
        packageName: String?,
        contentType: String,
    ): Boolean {
        if (adapter.appId == "whatsapp") {
            return startWhatsAppChat(
                context = context,
                contactName = contactName,
                messageSnippet = messageSnippet,
                packageName = packageName,
                contentType = contentType,
            )
        }
        val cleanContact = contactName.trim()
        val pkg = packageName?.takeIf { it.isNotBlank() && it != "app.mnemora" }
            ?: adapter.packageNames.firstOrNull()
        IntentLaunchers.copyToClipboard(context, "Mnemora chat", cleanContact, toastMessage = null)
        if (!PermissionHelpers.isAccessibilityServiceEnabled(context)) {
            showToast(context, "Copied \"$cleanContact\" — turn on Accessibility to open chats automatically.")
            return IntentLaunchers.openApp(context, pkg, adapter.appLabel)
        }
        val nowMs = System.currentTimeMillis()
        val target = AutoFindTarget(
            packageName = pkg,
            appLabel = adapter.appLabel,
            contentType = contentType,
            accountOrChannel = cleanContact,
            title = cleanContact,
            caption = messageSnippet,
            targetEngagement = null,
            searchQuery = cleanContact,
            profileUrl = null,
            capturedAtMs = nowMs,
        )
        synchronized(lock) {
            clearPendingSettle()
            logRecorder.clear()
            active = Session(
                target = target,
                adapter = adapter,
                expectedPackage = pkg,
                step = Step.WHATSAPP_FIND_CHAT,
                startedAtMs = nowMs,
                strictSection = adapter.strictSectionFor(contentType) ?: "Chats",
                lastActionMs = nowMs,
            )
            _isRunning.value = true
            _lastBestCandidate.value = null
            _statusMessage.value = "Opening ${adapter.appLabel} chat with $cleanContact…"
        }
        logStep(ExactFindStep.OPEN_APP_AND_ACCOUNT, "start_conversation", "app=${adapter.appLabel} contact=$cleanContact")
        val opened = IntentLaunchers.openApp(context, pkg, adapter.appLabel)
        if (!opened) {
            cancel(context, "Could not open ${adapter.appLabel}.")
            return false
        }
        return true
    }

    fun start(context: Context, target: AutoFindTarget): Boolean {
        val adapter = ExactFindAdapterRegistry.forAppOrDefault(target.packageName, target.appLabel)
        // Strict rule: if a verified direct URL for the exact page/reel/post/video was captured,
        // open THAT exact link immediately instead of searching by title.
        val direct = target.directUrl?.trim()?.takeIf {
            app.mnemora.domain.BrowserAndLinkRules.isDirectContentUrl(it)
        }
        if (direct != null) {
            logRecorder.clear()
            logStep(
                ExactFindStep.OPEN_AND_VERIFY,
                "direct_url_open",
                "Opened saved exact link directly: $direct",
            )
            _lastBestCandidate.value = AutoFindCandidateSummary(
                appLabel = target.appLabel,
                contentType = target.contentType,
                tabName = "Direct link",
                matchedFields = listOf("exact saved link"),
                targetEngagement = target.targetEngagement,
                liveEngagement = null,
                comparisonLine = EngagementMetricsRules.formatTargetChecklist(target.targetEngagement),
                score = 100.0,
                exactMatch = true,
                adapterLimits = adapter.knownLimits,
            )
            _statusMessage.value = "Opening exact saved ${target.contentType} link…"
            val opened = runCatching {
                IntentLaunchers.openLink(
                    context = context,
                    appLabel = target.appLabel,
                    url = direct,
                    packageName = target.packageName,
                )
            }.isSuccess
            if (!opened) {
                showToast(context, "Could not open saved link directly. Trying in-app finder…")
            } else {
                showToast(context, "Opened exact saved link in ${target.appLabel}.")
                return true
            }
        }
        // Streaming apps (NetMirror, Netflix, Prime Video, Hotstar, JioCinema, etc.) do not have
        // creator account headers or "Posts" tabs — jump straight to title search with IMDb fallback.
        if (adapter.appId == "streaming" ||
            target.contentType in setOf("movie", "series") ||
            app.mnemora.domain.BrowserAndLinkRules.isStreamingPackageOrLabel(target.packageName, target.appLabel)
        ) {
            val cleanQuery = listOfNotNull(target.title, target.effectiveSearchQuery())
                .map { it.trim() }
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
            val fallbackUrl = app.mnemora.domain.BrowserAndLinkRules.buildSearchUrl(
                appLabel = target.appLabel,
                queryText = cleanQuery,
                contentType = target.contentType,
            )
            logRecorder.clear()
            logStep(
                ExactFindStep.OPEN_APP_AND_ACCOUNT,
                "streaming_search",
                "Launching ${target.appLabel} to find ${target.contentType}: $cleanQuery",
            )
            _lastBestCandidate.value = AutoFindCandidateSummary(
                appLabel = target.appLabel,
                contentType = target.contentType,
                tabName = adapter.strictSectionFor(target.contentType) ?: "Search",
                matchedFields = listOfNotNull(
                    target.title?.takeIf { it.isNotBlank() }?.let { "title" },
                    target.caption?.takeIf { it.isNotBlank() }?.let { "episode/year" },
                ),
                targetEngagement = target.targetEngagement,
                liveEngagement = null,
                comparisonLine = listOfNotNull(cleanQuery.takeIf { it.isNotBlank() }, target.caption).joinToString(" · "),
                score = if (cleanQuery.isNotBlank()) 90.0 else 0.0,
                exactMatch = false,
                adapterLimits = adapter.knownLimits,
            )
            if (cleanQuery.isBlank()) {
                showToast(context, "Not enough title details saved to search in ${target.appLabel}.")
                return false
            }
            _statusMessage.value = "Finding exact ${target.contentType} \"$cleanQuery\" in ${target.appLabel}…"
            IntentLaunchers.searchInApp(
                context = context,
                appLabel = target.appLabel,
                query = cleanQuery,
                fallbackUrl = fallbackUrl,
                packageName = target.packageName,
            )
            return true
        }
        if (adapter.usesConversationNavigation) {
            val contact = target.primaryAccountQuery() ?: target.title ?: target.effectiveSearchQuery()
            if (!contact.isNullOrBlank()) {
                return startConversationChat(
                    context = context,
                    adapter = adapter,
                    contactName = contact,
                    messageSnippet = target.caption,
                    packageName = target.packageName,
                    contentType = target.contentType,
                )
            }
        }

        if (!PermissionHelpers.isAccessibilityServiceEnabled(context)) {
            showToast(context, "Turn on Accessibility first so Auto-Find can navigate inside ${target.appLabel}.")
            return false
        }
        val query = target.primaryAccountQuery() ?: target.effectiveSearchQuery()
        if (query.isNullOrBlank() && target.profileUrl.isNullOrBlank()) {
            showToast(context, "Not enough captured details to auto-find this item.")
            return false
        }

        val strictSection = adapter.strictSectionFor(target.contentType)
        if (strictSection == null) {
            val reason = "${adapter.appLabel} does not have a dedicated reopenable section for \"${target.contentType}\"."
            logRecorder.clear()
            logStep(ExactFindStep.READ_CONTENT_TYPE, "unsupported_section", reason, rejectionReason = "no_section_for_content_type")
            _lastBestCandidate.value = AutoFindCandidateSummary(
                appLabel = target.appLabel,
                contentType = target.contentType,
                tabName = null,
                matchedFields = emptyList(),
                targetEngagement = target.targetEngagement,
                liveEngagement = null,
                comparisonLine = EngagementMetricsRules.formatTargetChecklist(target.targetEngagement),
                score = 0.0,
                exactMatch = false,
                failedStep = ExactFindStep.READ_CONTENT_TYPE.label,
                rejectionReason = reason,
                adapterLimits = adapter.knownLimits,
            )
            showToast(context, reason)
            return false
        }

        val nowMs = System.currentTimeMillis()
        // Follow strict order for all apps: open app/account -> verify header -> read content type ->
        // open ONLY that mapped section. Never bypass the account by searching a video title directly.
        val hasProfileUrl = !target.profileUrl.isNullOrBlank()
        val initialStep = if (hasProfileUrl) Step.SELECT_TAB else Step.OPEN_SEARCH
        val copyText = target.primaryAccountQuery() ?: target.effectiveSearchQuery().orEmpty()
        if (copyText.isNotBlank()) {
            IntentLaunchers.copyToClipboard(context, "Mnemora auto-find", copyText, toastMessage = null)
        }

        synchronized(lock) {
            clearPendingSettle()
            logRecorder.clear()
            active = Session(
                target = target,
                adapter = adapter,
                expectedPackage = target.packageName?.takeIf { it.isNotBlank() && it != "app.mnemora" },
                step = initialStep,
                startedAtMs = nowMs,
                strictSection = strictSection,
                lastActionMs = nowMs,
                accountVerified = false,
                sectionOpened = false,
            )
            _isRunning.value = true
            _lastBestCandidate.value = null
            _statusMessage.value = "Step 1: Opening ${target.appLabel} (${target.primaryAccountQuery() ?: "account"})…"
        }
        logStep(
            ExactFindStep.OPEN_APP_AND_ACCOUNT,
            "start",
            "app=${target.appLabel} type=${target.contentType} section=${strictSection ?: "none"} account=${target.primaryAccountQuery() ?: "unknown"}",
        )

        showToast(context, "Auto-finding exact ${target.contentType} in ${target.appLabel}…")
        if (hasProfileUrl) {
            IntentLaunchers.openLink(context, target.appLabel, target.profileUrl!!, target.packageName)
        } else {
            val opened = IntentLaunchers.openApp(context, target.packageName, target.appLabel)
            if (!opened) {
                cancel(context, "Could not open ${target.appLabel}.")
                return false
            }
        }
        return true
    }

    fun cancel(context: Context? = null, reason: String? = null) {
        val hadActive: Boolean
        synchronized(lock) {
            clearPendingSettle()
            hadActive = active != null
            active = null
            _isRunning.value = false
            _statusMessage.value = null
        }
        if (hadActive && context != null && !reason.isNullOrBlank()) {
            showToast(context, reason)
        }
    }

    private fun clearPendingSettle() {
        settleRunnable?.let { mainHandler.removeCallbacks(it) }
        settleRunnable = null
    }

    private fun scheduleSettlePass(service: AccessibilityService, session: Session) {
        synchronized(lock) {
            clearPendingSettle()
            val task = Runnable {
                val stillActive = synchronized(lock) { active === session }
                if (!stillActive) return@Runnable
                val freshRoot = runCatching { service.rootInActiveWindow }.getOrNull() ?: return@Runnable
                val pkg = runCatching { freshRoot.packageName?.toString().orEmpty() }.getOrDefault("")
                try {
                    if (pkg.isNotBlank()) {
                        onAccessibilityPass(service, freshRoot, pkg, emptyList(), emptyMap())
                    }
                } finally {
                    runCatching { freshRoot.recycle() }
                }
            }
            settleRunnable = task
            mainHandler.postDelayed(task, SETTLE_RECHECK_MS)
        }
    }

    private fun finishWithOutcome(
        service: AccessibilityService,
        session: Session,
        failedStep: ExactFindStep,
        failureReason: String,
    ) {
        val closest = if (session.bestScore > 0.0 || session.bestLiveEngagement != null) {
            AutoFindCandidateChoice(
                label = session.target.primaryAccountQuery() ?: session.target.appLabel,
                captionSnippet = session.bestCaptionSnippet,
                postedDateText = session.bestPostedDateText,
                comparisonLine = EngagementMetricsRules.formatComparison(session.target.targetEngagement, session.bestLiveEngagement),
                engagement = session.bestLiveEngagement,
                matchScore = session.bestScore,
            )
        } else null

        val outcome = ExactFindPipeline.decideOutcome(
            accountVerified = session.accountVerified,
            verifiedCandidates = session.verifiedCandidates.toList(),
            failedStep = failedStep,
            failureReason = failureReason,
            closest = closest,
        )

        val limits = session.adapter?.knownLimits.orEmpty()
        when (outcome) {
            is ExactFindOutcome.ExactMatch -> {
                logStep(ExactFindStep.OPEN_AND_VERIFY, "verified_exact", outcome.candidate.comparisonLine)
                _lastBestCandidate.value = AutoFindCandidateSummary(
                    appLabel = session.target.appLabel,
                    contentType = session.target.contentType,
                    tabName = session.strictSection,
                    matchedFields = outcome.comparison.matchedFields,
                    targetEngagement = session.target.targetEngagement,
                    liveEngagement = outcome.candidate.engagement,
                    comparisonLine = outcome.candidate.comparisonLine,
                    score = outcome.comparison.score,
                    exactMatch = true,
                    adapterLimits = limits,
                )
                cancel(service, "Verified exact ${session.target.contentType} (${outcome.comparison.matchedFields.joinToString(", ")})!")
            }
            is ExactFindOutcome.AmbiguousMatches -> {
                logStep(ExactFindStep.OPEN_AND_VERIFY, "ambiguous", outcome.reason)
                _lastBestCandidate.value = AutoFindCandidateSummary(
                    appLabel = session.target.appLabel,
                    contentType = session.target.contentType,
                    tabName = session.strictSection,
                    matchedFields = session.bestMatchedFields,
                    targetEngagement = session.target.targetEngagement,
                    liveEngagement = outcome.candidates.firstOrNull()?.engagement,
                    comparisonLine = outcome.reason,
                    score = outcome.candidates.firstOrNull()?.matchScore ?: session.bestScore,
                    exactMatch = false,
                    failedStep = ExactFindStep.OPEN_AND_VERIFY.label,
                    rejectionReason = "multiple_matches",
                    alternativeCandidates = outcome.candidates,
                    adapterLimits = limits,
                )
                cancel(service, outcome.reason)
            }
            is ExactFindOutcome.Failed -> {
                logStep(outcome.step, "failed", outcome.reason, rejectionReason = session.bestRejectionReason ?: "not_found")
                _lastBestCandidate.value = AutoFindCandidateSummary(
                    appLabel = session.target.appLabel,
                    contentType = session.target.contentType,
                    tabName = session.strictSection,
                    matchedFields = session.bestMatchedFields,
                    targetEngagement = session.target.targetEngagement,
                    liveEngagement = session.bestLiveEngagement,
                    comparisonLine = EngagementMetricsRules.formatComparison(session.target.targetEngagement, session.bestLiveEngagement),
                    score = session.bestScore,
                    exactMatch = false,
                    failedStep = outcome.step.label,
                    rejectionReason = outcome.reason,
                    adapterLimits = limits,
                )
                cancel(service, "Stopped at ${outcome.step.label}: ${outcome.reason}")
            }
        }
    }

    private fun finishWithSummary(service: AccessibilityService, session: Session, message: String) {
        val inferredStep = when {
            !session.accountVerified -> ExactFindStep.OPEN_APP_AND_ACCOUNT
            session.strictSection == null -> ExactFindStep.READ_CONTENT_TYPE
            !session.sectionOpened -> ExactFindStep.OPEN_SECTION
            else -> ExactFindStep.COMPARE_METRICS
        }
        finishWithOutcome(service, session, inferredStep, message)
    }

    /**
     * Called by [MnemoraAccessibilityService] on non-excluded window events.
     * Never recycles [root]. Returns true if an Auto-Find action was executed this pass.
     */
    fun onAccessibilityPass(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        windowPkg: String,
        texts: List<String>,
        viewIds: Map<String, String>,
    ): Boolean {
        val session: Session
        val nowMs = System.currentTimeMillis()
        synchronized(lock) {
            session = active ?: return false
            if (nowMs - session.startedAtMs > TIMEOUT_MS) {
                val summary = formatBestSummary(session)
                finishWithSummary(
                    service,
                    session,
                    "Auto-find timed out$summary. Check the closest match banner in Seen.",
                )
                return false
            }
            val expected = session.expectedPackage
            if (expected != null && windowPkg != expected) {
                if (nowMs - session.startedAtMs > LAUNCH_GRACE_MS) {
                    finishWithSummary(
                        service,
                        session,
                        "Auto-find stopped because you left ${session.target.appLabel}.",
                    )
                }
                return false
            }
            if (nowMs - session.lastActionMs < ACTION_PACE_MS) {
                return false
            }
            session.lastActionMs = nowMs
        }

        // Collect ONLY genuinely visible on-screen nodes in visual DFS order so off-screen /
        // recycled RecyclerView/ViewPager2 reels never pollute the current reel's engagement counts!
        val dm = service.resources.displayMetrics
        val orderedTexts = mutableListOf<String>()
        val orderedViewIds = LinkedHashMap<String, String>()
        collectTreeOrdered(root, orderedTexts, orderedViewIds, MAX_NODES, dm.widthPixels, dm.heightPixels)

        val combinedTexts = if (orderedTexts.isNotEmpty()) orderedTexts else texts
        val combinedIds = if (orderedViewIds.isNotEmpty()) orderedViewIds else viewIds

        // Dedicated fast path for automatically opening an exact WhatsApp chat.
        if (session.step == Step.WHATSAPP_FIND_CHAT) {
            val acted = handleWhatsAppFindChat(service, root, session, combinedTexts, combinedIds)
            if (acted) scheduleSettlePass(service, session)
            return acted
        }

        val liveEng = EngagementMetricsRules
            .extractFromLinesAndViewIds(
                lines = combinedTexts,
                viewIds = combinedIds,
                orderedLines = orderedTexts,
            )
            .takeUnless { it.isEmpty() }

        val isProfileGrid = AutoFindMatcher.isProfileGridScreen(combinedTexts, combinedIds)
        val postedDate = ExactFindPipeline.extractPostedDateText(combinedTexts)
        val fingerprint = buildScreenFingerprint(combinedTexts, liveEng)
        val snapshot = ExactFindScreenSnapshot(
            visibleTexts = combinedTexts,
            orderedLines = orderedTexts.ifEmpty { combinedTexts },
            viewIds = combinedIds,
            isProfileGrid = isProfileGrid,
            liveEngagement = liveEng,
            postedDateText = postedDate,
            fingerprint = fingerprint,
        )

        val targetAccount = session.target.primaryAccountQuery()
        val headerMatchesNow = if (targetAccount != null) {
            session.adapter?.verifyAccountHeader(targetAccount, snapshot)
                ?: AutoFindMatcher.accountMatchesLabel(targetAccount, combinedTexts.take(18).joinToString(" "))
        } else {
            false
        }
        if (!session.accountVerified && targetAccount != null && headerMatchesNow) {
            session.accountVerified = true
            logStep(ExactFindStep.OPEN_APP_AND_ACCOUNT, "account_verified", "account=$targetAccount")
        }

        val isOpenContent = session.adapter?.isOpenContentScreen(session.target.contentType, snapshot)
            ?: (!isProfileGrid && liveEng != null && !liveEng.isEmpty())
        val isStoryMode = ExactFindPipeline.isStoryContentType(session.target.contentType) &&
            session.strictSection.equals("Story", ignoreCase = true)

        // Honest early exit when a direct story link lands on an expired/unavailable screen.
        if (isStoryMode && ExactFindPipeline.isStoryUnavailableScreen(combinedTexts)) {
            finishWithOutcome(
                service = service,
                session = session,
                failedStep = ExactFindStep.OPEN_SECTION,
                failureReason = buildStoryExpiryMessage(session, "This story appears unavailable or expired"),
            )
            return false
        }

        // Step 6 safety: on an open reel/post/story screen, if a different creator's @handle clearly appears
        // in the top header area, treat this screen as unverified so suggested items never false-match.
        val openScreenConflictingAuthor = isOpenContent && targetAccount != null && !headerMatchesNow &&
            hasConflictingTopHandle(targetAccount, snapshot.orderedLines)
        val effectiveAccountVerified = when {
            openScreenConflictingAuthor -> false
            targetAccount == null -> true
            else -> session.accountVerified
        }

        // If a direct stories/<handle>/ URL opened straight into the verified account's Story viewer,
        // enter SCAN_AND_SCROLL immediately so frame #1 is verified on this same pass.
        if (isStoryMode && isOpenContent && !session.sectionOpened &&
            session.step == Step.SELECT_TAB && effectiveAccountVerified
        ) {
            session.sectionOpened = true
            session.tabSelectAttempts = 0
            session.totalScrollCount = 0
            session.stuckScrollCount = 0
            session.lastFingerprint = null
            session.step = Step.SCAN_AND_SCROLL
            logStep(ExactFindStep.OPEN_SECTION, "story_viewer_open", "account=${targetAccount ?: session.target.appLabel}")
        }

        val comparison = ExactFindPipeline.compareCandidate(
            target = session.target,
            snapshot = snapshot,
            accountVerified = effectiveAccountVerified,
        )
        if (comparison.score > session.bestScore || (comparison.score == session.bestScore && comparison.matchedCount > 0)) {
            session.bestScore = comparison.score
            session.bestMatchedFields = comparison.matchedFields
            session.bestLiveEngagement = liveEng ?: session.bestLiveEngagement
            session.bestRejectionReason = comparison.rejectionReason
            session.bestCaptionSnippet = combinedTexts.firstOrNull { it.length >= 12 }?.take(140)
            session.bestPostedDateText = postedDate
        }

        if (isOpenContent && session.sectionOpened && fingerprint !in session.seenFingerprints) {
            session.seenFingerprints.add(fingerprint)
            val compLine = EngagementMetricsRules.formatComparison(session.target.targetEngagement, liveEng)
            if (openScreenConflictingAuthor) {
                logStep(
                    ExactFindStep.OPEN_AND_VERIFY,
                    "candidate_rejected",
                    compLine.ifBlank { combinedTexts.take(3).joinToString(" | ").take(120) },
                    rejectionReason = "wrong_account_on_open_screen",
                )
            } else if (comparison.isCandidateFit) {
                val choice = AutoFindCandidateChoice(
                    label = targetAccount ?: session.target.appLabel,
                    captionSnippet = combinedTexts.firstOrNull { it.length >= 12 }?.take(140),
                    postedDateText = postedDate,
                    comparisonLine = compLine,
                    engagement = liveEng,
                    matchScore = comparison.score,
                )
                session.verifiedCandidates.add(choice to comparison)
                logStep(ExactFindStep.OPEN_AND_VERIFY, "candidate_verified", "count=${session.verifiedCandidates.size} $compLine")
                val targetMetricCount = session.target.targetEngagement?.metricCount() ?: 0
                if (session.verifiedCandidates.size == 1 && comparison.isStrongImmediateMatch(targetMetricCount)) {
                    finishWithOutcome(service, session, ExactFindStep.OPEN_AND_VERIFY, "")
                    return true
                }
            } else {
                logStep(
                    ExactFindStep.COMPARE_METRICS,
                    "candidate_rejected",
                    compLine.ifBlank { combinedTexts.take(3).joinToString(" | ").take(120) },
                    rejectionReason = comparison.rejectionReason,
                )
            }
        }

        val acted = when (session.step) {
            Step.OPEN_SEARCH -> handleOpenSearch(service, root, session)
            Step.TYPE_QUERY -> handleTypeQuery(service, root, session)
            Step.SELECT_ACCOUNT -> handleSelectAccount(service, root, session)
            Step.SELECT_TAB -> handleSelectTab(service, root, session, isProfileGrid, isOpenContent)
            Step.OPEN_FIRST_ITEM -> handleOpenFirstItem(service, root, session, isProfileGrid, liveEng)
            Step.SCAN_AND_SCROLL -> handleScanAndScroll(
                service = service,
                root = root,
                session = session,
                texts = combinedTexts,
                liveEng = liveEng,
                isProfileGrid = isProfileGrid,
                openScreenConflictingAuthor = openScreenConflictingAuthor,
            )
            Step.RETURN_TO_PROFILE -> false
            Step.WHATSAPP_FIND_CHAT -> false
        }
        if (acted) {
            scheduleSettlePass(service, session)
        }
        return acted
    }

    private fun handleWhatsAppFindChat(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
        visibleTexts: List<String>,
        viewIds: Map<String, String>,
    ): Boolean {
        val contact = session.target.accountOrChannel?.trim().orEmpty()
        if (contact.isBlank()) {
            cancel(service, "No WhatsApp contact name to open.")
            return false
        }

        // 1. If WhatsApp accidentally popped open the contact profile-photo preview, close it immediately!
        if (AutoFindMatcher.isWhatsAppProfilePhotoDialog(visibleTexts, viewIds)) {
            logStep(
                ExactFindStep.OPEN_APP_AND_ACCOUNT,
                "close_profile_photo_preview",
                "Dismissed accidental profile photo dialog.",
                rejectionReason = "profile_photo_preview",
            )
            _statusMessage.value = "Closing profile photo preview…"
            return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }

        // 2. Already inside the exact chat or channel conversation!
        val convApp = session.target.appLabel.ifBlank { "WhatsApp" }
        val isConvOpen = if (session.adapter != null) {
            val snap = ExactFindScreenSnapshot(visibleTexts = visibleTexts, viewIds = viewIds)
            session.adapter.verifyAccountHeader(contact, snap)
        } else {
            AutoFindMatcher.isWhatsAppConversationOpen(contact, visibleTexts, viewIds)
        }
        if (isConvOpen) {
            session.accountVerified = true
            val tabLabel = when {
                session.waCommunitiesTabTapped -> "Communities"
                session.waUpdatesTabTapped -> "Updates"
                else -> session.strictSection ?: "Chats"
            }
            logStep(ExactFindStep.OPEN_AND_VERIFY, "conversation_verified", "app=$convApp contact=$contact section=$tabLabel")
            _lastBestCandidate.value = AutoFindCandidateSummary(
                appLabel = convApp,
                contentType = session.target.contentType,
                tabName = tabLabel,
                matchedFields = listOf("contact"),
                targetEngagement = null,
                liveEngagement = null,
                comparisonLine = "Opened verified: $contact ($tabLabel)",
                score = 10.0,
                exactMatch = true,
                adapterLimits = session.adapter?.knownLimits.orEmpty(),
            )
            cancel(service, "Opened $convApp: $contact")
            return true
        }

        session.waAttempts++
        if (session.waAttempts > 26) {
            val reason = "Could not find \"$contact\" automatically — name copied, paste in $convApp search."
            logStep(ExactFindStep.OPEN_APP_AND_ACCOUNT, "conversation_not_found", reason, rejectionReason = "chat_not_found")
            _lastBestCandidate.value = AutoFindCandidateSummary(
                appLabel = convApp,
                contentType = session.target.contentType,
                tabName = session.strictSection,
                matchedFields = emptyList(),
                targetEngagement = null,
                liveEngagement = null,
                comparisonLine = reason,
                score = 0.0,
                exactMatch = false,
                failedStep = ExactFindStep.OPEN_APP_AND_ACCOUNT.label,
                rejectionReason = reason,
                adapterLimits = session.adapter?.knownLimits.orEmpty(),
            )
            cancel(service, reason)
            return false
        }

        val dm = service.resources.displayMetrics
        val rowRect = Rect()

        // 3a. For Community items, jump to the Communities tab FIRST.
        if (session.waPreferCommunitiesTab && !session.waCheckedCommunitiesTab) {
            if (tryClickWhatsAppCommunitiesTab(root)) {
                session.waCheckedCommunitiesTab = true
                session.waCommunitiesTabTapped = true
                session.waSearchClicked = false
                session.waQueryTyped = false
                _statusMessage.value = "Opening Communities tab for $contact…"
                return true
            }
            // Cold start: wait for the tab bar. If still hidden, leave the restored sub-screen.
            if (session.waAttempts == 5) return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            if (session.waAttempts < 10) return false
            session.waCheckedCommunitiesTab = true
        }

        // 3b. For Status/Channel/Following items, jump to the Updates / Status tab FIRST.
        if (session.waPreferUpdatesTab && !session.waCheckedUpdatesTab) {
            if (tryClickWhatsAppUpdatesTab(root)) {
                session.waCheckedUpdatesTab = true
                session.waUpdatesTabTapped = true
                session.waSearchClicked = false
                session.waQueryTyped = false
                _statusMessage.value = "Opening Updates / Status tab for $contact…"
                return true
            }
            // Cold start: wait for the tab bar. If still hidden, leave the restored sub-screen.
            if (session.waAttempts == 5) return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            if (session.waAttempts < 10) return false
            session.waCheckedUpdatesTab = true
        }

        // 4. Find a matching chat/channel/community row while STRICTLY skipping avatars & profile photos!
        val chatRow = findFirstMatchingNode(root) { node ->
            if (!runCatching { node.isVisibleToUser }.getOrDefault(true)) return@findFirstMatchingNode false
            val isEditable = node.isEditable || node.className?.toString()?.contains("EditText", ignoreCase = true) == true
            if (isEditable) return@findFirstMatchingNode false
            val id = node.viewIdResourceName.orEmpty().lowercase()
            val cls = node.className?.toString().orEmpty()
            node.getBoundsInScreen(rowRect)
            if (AutoFindMatcher.isWhatsAppAvatarOrPhotoNode(cls, id, rowRect.right, dm.widthPixels)) {
                return@findFirstMatchingNode false
            }
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (text.isEmpty() && desc.isEmpty()) return@findFirstMatchingNode false
            if (desc.contains("profile photo", true) || desc.contains("profile picture", true)) return@findFirstMatchingNode false
            if (id.contains("search_src_text") || id.contains("toolbar_title")) return@findFirstMatchingNode false
            val isHeaderTab = AutoFindMatcher.isWhatsAppUpdatesTabNode(text, desc, id) ||
                AutoFindMatcher.isWhatsAppCommunitiesTabNode(text, desc, id) ||
                text.lowercase() in setOf("chats", "calls", "communities", "channels", "following", "status", "updates")
            if (isHeaderTab) return@findFirstMatchingNode false

            val isRowId = id.contains("conversations_row_contact_name") ||
                id.contains("contact_name") ||
                id.contains("newsletter_name") ||
                id.contains("channel_name") ||
                id.contains("community_name") ||
                id.contains("group_name") ||
                id.contains("subgroup") ||
                id.contains("title") ||
                id.contains("result_list")
            val candidateHit = AutoFindMatcher.matchesWhatsAppChatName(contact, text) ||
                AutoFindMatcher.matchesWhatsAppChatName(contact, desc)
            candidateHit && (
                isRowId ||
                    session.waQueryTyped ||
                    session.waCheckedUpdatesTab ||
                    session.waCheckedCommunitiesTab ||
                    !id.contains("menuitem")
                )
        }
        if (chatRow != null) {
            val clicked = try {
                clickWhatsAppRowSafely(service, chatRow, dm.widthPixels)
            } finally {
                if (chatRow !== root) runCatching { chatRow.recycle() }
            }
            if (clicked) {
                _statusMessage.value = "Opening $contact…"
                return true
            }
        }

        // 4b. If actively scanning Communities tab, scroll down to reveal more communities/groups first.
        if (session.waCommunitiesTabTapped && session.waCommunitiesScrolls < 5) {
            session.waCommunitiesScrolls++
            _statusMessage.value = "Scanning Communities for $contact (${session.waCommunitiesScrolls}/5)…"
            return dispatchVerticalSwipeUp(service, dm.widthPixels, dm.heightPixels)
        }

        // 4c. If actively scanning Updates/Status tab, scroll down to reveal Following/Channels first.
        if (session.waUpdatesTabTapped && session.waUpdatesScrolls < 5) {
            session.waUpdatesScrolls++
            _statusMessage.value = "Scanning Updates / Following for $contact (${session.waUpdatesScrolls}/5)…"
            return dispatchVerticalSwipeUp(service, dm.widthPixels, dm.heightPixels)
        }

        // 5. Try WhatsApp Search (covers Chats + Channels). If search yields no match, fall through to Updates & Communities tabs.
        if (!session.waSearchExhausted && !session.waSearchClicked && !session.waUpdatesTabTapped && !session.waCommunitiesTabTapped) {
            _statusMessage.value = "Opening WhatsApp search…"
            val searchNode = findFirstMatchingNode(root) { node ->
                if (!runCatching { node.isVisibleToUser }.getOrDefault(true)) return@findFirstMatchingNode false
                val id = node.viewIdResourceName.orEmpty().lowercase()
                val text = node.text?.toString()?.trim().orEmpty().lowercase()
                val desc = node.contentDescription?.toString()?.trim().orEmpty().lowercase()
                node.isEditable ||
                    node.className?.toString()?.contains("EditText", ignoreCase = true) == true ||
                    id.contains("menuitem_search") ||
                    id.contains("search_bar") ||
                    id.contains("search_src_text") ||
                    desc == "search" ||
                    text == "search" ||
                    text.contains("ask meta ai or search") ||
                    desc.contains("ask meta ai or search")
            }
            if (searchNode != null) {
                val ok = try {
                    val editable = searchNode.isEditable ||
                        searchNode.className?.toString()?.contains("EditText", ignoreCase = true) == true
                    if (editable) {
                        searchNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS) || performClickOrParent(searchNode)
                    } else {
                        performClickOrParent(searchNode)
                    }
                } finally {
                    if (searchNode !== root) runCatching { searchNode.recycle() }
                }
                if (ok) {
                    session.waSearchClicked = true
                    return true
                }
            }
        }

        if (session.waSearchClicked && !session.waQueryTyped) {
            _statusMessage.value = "Typing \"$contact\" in WhatsApp…"
            val editNode = findFirstMatchingNode(root) { node ->
                node.isEditable ||
                    node.className?.toString()?.contains("EditText", ignoreCase = true) == true ||
                    node.viewIdResourceName.orEmpty().lowercase().contains("search_src_text") ||
                    node.viewIdResourceName.orEmpty().lowercase().contains("search_input")
            }
            if (editNode != null) {
                val ok = try {
                    editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, contact)
                    }
                    editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                } finally {
                    if (editNode !== root) runCatching { editNode.recycle() }
                }
                if (ok) {
                    session.waQueryTyped = true
                    session.waSearchMisses = 0
                    return true
                }
            }
        }

        // 6. If Search didn't find the contact/channel after a couple of passes, close Search and check Updates / Communities!
        if (session.waQueryTyped && (!session.waCheckedUpdatesTab || !session.waCheckedCommunitiesTab)) {
            session.waSearchMisses++
            if (session.waSearchMisses >= 2) {
                session.waSearchClicked = false
                session.waQueryTyped = false
                session.waSearchExhausted = true
                _statusMessage.value = if (!session.waCheckedUpdatesTab) {
                    "Checking Updates / Following tab for $contact…"
                } else {
                    "Checking Communities tab for $contact…"
                }
                return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
        }

        // 7a. Navigate to Updates / Status tab (once) and scan Following/Channels rows.
        if (!session.waCheckedUpdatesTab && tryClickWhatsAppUpdatesTab(root)) {
            session.waCheckedUpdatesTab = true
            session.waUpdatesTabTapped = true
            session.waUpdatesScrolls = 0
            _statusMessage.value = "Switching to Updates / Status tab…"
            return true
        }

        // 7b. Navigate to Communities tab (once) and scan communities / inner announcement groups.
        if (!session.waCheckedCommunitiesTab && tryClickWhatsAppCommunitiesTab(root)) {
            session.waCheckedCommunitiesTab = true
            session.waCommunitiesTabTapped = true
            session.waCommunitiesScrolls = 0
            _statusMessage.value = "Switching to Communities tab…"
            return true
        }

        // 8. If Updates tab was reached via preference/search fallback, keep scrolling before giving up.
        if (session.waCheckedUpdatesTab && session.waUpdatesScrolls < 5 && !session.waCommunitiesTabTapped) {
            session.waUpdatesScrolls++
            _statusMessage.value = "Scanning Updates / Following for $contact (${session.waUpdatesScrolls}/5)…"
            return dispatchVerticalSwipeUp(service, dm.widthPixels, dm.heightPixels)
        }

        return false
    }

    private fun tryClickWhatsAppUpdatesTab(root: AccessibilityNodeInfo): Boolean {
        val tabNode = findFirstMatchingNode(root) { node ->
            if (!runCatching { node.isVisibleToUser }.getOrDefault(true)) return@findFirstMatchingNode false
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            val id = node.viewIdResourceName.orEmpty()
            AutoFindMatcher.isWhatsAppUpdatesTabNode(text, desc, id)
        } ?: return false
        return try {
            if (runCatching { tabNode.isSelected }.getOrDefault(false)) {
                true
            } else {
                performClickOrParent(tabNode)
            }
        } finally {
            if (tabNode !== root) runCatching { tabNode.recycle() }
        }
    }

    private fun tryClickWhatsAppCommunitiesTab(root: AccessibilityNodeInfo): Boolean {
        val tabNode = findFirstMatchingNode(root) { node ->
            if (!runCatching { node.isVisibleToUser }.getOrDefault(true)) return@findFirstMatchingNode false
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            val id = node.viewIdResourceName.orEmpty()
            AutoFindMatcher.isWhatsAppCommunitiesTabNode(text, desc, id)
        } ?: return false
        return try {
            if (runCatching { tabNode.isSelected }.getOrDefault(false)) {
                true
            } else {
                performClickOrParent(tabNode)
            }
        } finally {
            if (tabNode !== root) runCatching { tabNode.recycle() }
        }
    }

    /**
     * Opens a WhatsApp chat/channel/community row WITHOUT ever hitting the left avatar photo
     * (which triggers the profile-photo preview popup). Always prefers a center-right tap.
     */
    private fun clickWhatsAppRowSafely(
        service: AccessibilityService,
        node: AccessibilityNodeInfo,
        screenW: Int,
    ): Boolean {
        val t = node.text?.toString().orEmpty()
        val d = node.contentDescription?.toString().orEmpty()
        val id = node.viewIdResourceName.orEmpty()
        if (ExactFindActionSafety.isForbiddenInteraction(t, d, id)) {
            logStep(ExactFindStep.OPEN_AND_VERIFY, "blocked_forbidden_tap", "whatsapp id=$id", rejectionReason = "forbidden_interaction")
            return false
        }
        val rect = Rect()
        runCatching { node.getBoundsInScreen(rect) }
        val isSafeTextArea = rect.right > (screenW * 0.28f) && rect.height() > 0 && rect.centerY() > 0
        if (!isSafeTextArea) {
            logStep(ExactFindStep.OPEN_AND_VERIFY, "blocked_avatar_risk", "bounds=$rect", rejectionReason = "unsafe_avatar_bounds")
            return false
        }
        val safeX = maxOf(rect.left + rect.width() * 0.58f, screenW * 0.45f)
            .coerceAtMost(screenW * 0.85f)
        val safeY = rect.centerY().toFloat()
        return dispatchTap(service, safeX, safeY)
    }

    private fun handleOpenSearch(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
    ): Boolean {
        _statusMessage.value = "Opening Search in ${session.target.appLabel}…"
        val searchNode = findFirstMatchingNode(root) { node ->
            val desc = node.contentDescription?.toString()?.trim().orEmpty().lowercase()
            val text = node.text?.toString()?.trim().orEmpty().lowercase()
            val id = node.viewIdResourceName.orEmpty().lowercase()
            val isEditable = node.isEditable || node.className?.toString()?.contains("EditText") == true
            isEditable ||
                desc == "search" ||
                desc.startsWith("search ") ||
                desc.contains("search and explore") ||
                text == "search" ||
                id.contains("search_button") ||
                id.contains("search_tab") ||
                id.contains("action_search") ||
                id.contains("search_src_text")
        }
        if (searchNode != null) {
            val clicked = try {
                val editable = searchNode.isEditable ||
                    searchNode.className?.toString()?.contains("EditText") == true
                if (editable) {
                    session.step = Step.TYPE_QUERY
                    searchNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                        performClickOrParent(searchNode)
                } else {
                    val ok = performClickOrParent(searchNode)
                    if (ok) session.step = Step.TYPE_QUERY
                    ok
                }
            } finally {
                if (searchNode !== root) runCatching { searchNode.recycle() }
            }
            if (clicked) return true
        }

        session.searchClickAttempts++
        if (session.searchClickAttempts >= 4) {
            finishWithOutcome(
                service = service,
                session = session,
                failedStep = ExactFindStep.OPEN_APP_AND_ACCOUNT,
                failureReason = "Could not open Search in ${session.target.appLabel}.",
            )
        }
        return false
    }

    private fun handleTypeQuery(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
    ): Boolean {
        // Strict Step 1: always search the saved account/channel first so we verify the account
        // header before entering the single mapped section.
        val query = session.target.primaryAccountQuery() ?: session.target.effectiveSearchQuery() ?: run {
            finishWithOutcome(
                service,
                session,
                ExactFindStep.OPEN_APP_AND_ACCOUNT,
                "No saved account or channel name to search in ${session.target.appLabel}.",
            )
            return false
        }
        _statusMessage.value = "Step 1: Searching account \"$query\"…"

        val editNode = findFirstMatchingNode(root) { node ->
            node.isEditable ||
                node.className?.toString()?.contains("EditText", ignoreCase = true) == true ||
                node.viewIdResourceName.orEmpty().lowercase().contains("search_src_text")
        }
        if (editNode != null) {
            val typed = try {
                editNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
                }
                val setOk = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (setOk) {
                    runCatching {
                        editNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    }
                    session.step = if (session.target.primaryAccountQuery() == null) {
                        Step.SELECT_TAB
                    } else {
                        Step.SELECT_ACCOUNT
                    }
                }
                setOk
            } finally {
                if (editNode !== root) runCatching { editNode.recycle() }
            }
            if (typed) return true
        }

        session.typeAttempts++
        if (session.typeAttempts >= 3) {
            finishWithSummary(
                service,
                session,
                "${session.target.appLabel} blocked automatic typing — query is copied, paste it in Search.",
            )
        }
        return false
    }

    private fun handleSelectAccount(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
    ): Boolean {
        val account = session.target.primaryAccountQuery()
        if (account == null) {
            session.step = Step.SELECT_TAB
            return false
        }
        _statusMessage.value = "Step 1: Opening account $account…"
        val dm = service.resources.displayMetrics
        val minTopY = (dm.heightPixels * 0.13f).toInt()
        val rect = Rect()

        val accountRowIdHints = listOf(
            "row_search_user_username",
            "search_user",
            "channel_name",
            "channel_handle",
            "actor_name",
            "profile_name",
            "user_name",
            "username",
            "entity_title",
            "subreddit_name",
            "pinner_name",
            "creator_name",
        )

        fun isSearchSuggestionOrChrome(node: AccessibilityNodeInfo): Boolean {
            val isEditable = node.isEditable ||
                node.className?.toString()?.contains("EditText", ignoreCase = true) == true
            if (isEditable) return true
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName.orEmpty().lowercase()
            val tLow = text.lowercase()
            val dLow = desc.lowercase()
            if (tLow.startsWith("search ") || dLow.startsWith("search ") ||
                tLow.startsWith("see all") || dLow.startsWith("see all") ||
                tLow.contains("results for") || dLow.contains("results for") ||
                tLow == "recent" || id.contains("search_src_text") ||
                id.contains("search_bar") || id.contains("toolbar_title") ||
                id.contains("search_suggestion") || id.contains("query_suggestion")
            ) {
                return true
            }
            if (ExactFindActionSafety.isForbiddenInteraction(text, desc, id)) return true
            runCatching { node.getBoundsInScreen(rect) }
            if (rect.height() <= 0 || rect.top < minTopY) return true
            return false
        }

        // 1. Prefer explicit profile/channel/user result rows.
        val preferredNode = findFirstMatchingNode(root) { node ->
            if (isSearchSuggestionOrChrome(node)) return@findFirstMatchingNode false
            val id = node.viewIdResourceName.orEmpty().lowercase()
            if (accountRowIdHints.none { id.contains(it) }) return@findFirstMatchingNode false
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            AutoFindMatcher.accountMatchesLabel(account, text) ||
                AutoFindMatcher.accountMatchesLabel(account, desc)
        }
        // 2. Fallback to any visible non-suggestion row strictly below the search bar.
        val matchNode = preferredNode ?: findFirstMatchingNode(root) { node ->
            if (isSearchSuggestionOrChrome(node)) return@findFirstMatchingNode false
            val text = node.text?.toString().orEmpty()
            val desc = node.contentDescription?.toString().orEmpty()
            AutoFindMatcher.accountMatchesLabel(account, text) ||
                AutoFindMatcher.accountMatchesLabel(account, desc)
        }
        if (matchNode != null) {
            val clicked = try {
                performClickOrParent(matchNode)
            } finally {
                if (matchNode !== root) runCatching { matchNode.recycle() }
            }
            if (clicked) {
                logStep(ExactFindStep.OPEN_APP_AND_ACCOUNT, "tapped_account_result", "account=$account")
                session.step = Step.SELECT_TAB
                return true
            }
        }
        session.accountSelectAttempts++
        if (session.accountSelectAttempts >= 5) {
            logStep(ExactFindStep.OPEN_APP_AND_ACCOUNT, "account_not_found", "account=$account", rejectionReason = "account_not_found")
            session.step = Step.SELECT_TAB
        }
        return false
    }

    private fun handleSelectTab(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
        isProfileGrid: Boolean,
        isOpenContent: Boolean,
    ): Boolean {
        // Strict Step 1 gate: never enter a section unless account header was verified when an account was saved.
        val expectedAccount = session.target.primaryAccountQuery()
        if (expectedAccount != null && !session.accountVerified) {
            session.accountVerifyAttempts++
            _statusMessage.value = "Step 1: Verifying account $expectedAccount…"
            if (session.accountVerifyAttempts >= 8) {
                finishWithOutcome(
                    service,
                    session,
                    ExactFindStep.OPEN_APP_AND_ACCOUNT,
                    "Could not verify account \"$expectedAccount\" on screen.",
                )
            }
            return false
        }

        // Strict Step 2/3: go ONLY to the single mapped section for the saved content type.
        val wantedSection = session.strictSection
        if (wantedSection == null) {
            finishWithOutcome(
                service,
                session,
                ExactFindStep.READ_CONTENT_TYPE,
                "No dedicated section mapped for ${session.target.appLabel} ${session.target.contentType}.",
            )
            return false
        }

        // Dedicated Story flow: open active Story viewer directly or tap the account's Story ring
        // (never touching WhatsApp/Telegram/Messenger avatars or action buttons).
        if (wantedSection.equals("Story", ignoreCase = true)) {
            if (isOpenContent) {
                session.sectionOpened = true
                session.tabSelectAttempts = 0
                session.totalScrollCount = 0
                session.stuckScrollCount = 0
                session.lastFingerprint = null
                session.step = Step.SCAN_AND_SCROLL
                logStep(ExactFindStep.OPEN_SECTION, "story_viewer_open", "section=Story")
                return true
            }
            _statusMessage.value = "Step 3: Opening active Story…"
            val isConversationApp = session.adapter?.usesConversationNavigation == true
            val storyRing = if (!isConversationApp) {
                findFirstMatchingNode(root) { node ->
                    if (!runCatching { node.isVisibleToUser }.getOrDefault(true)) return@findFirstMatchingNode false
                    val t = node.text?.toString()?.trim().orEmpty()
                    val d = node.contentDescription?.toString()?.trim().orEmpty()
                    val id = node.viewIdResourceName.orEmpty()
                    ExactFindActionSafety.isAllowedStoryRingNode(t, d, id, isConversationApp = false)
                }
            } else {
                null
            }
            if (storyRing != null) {
                val clicked = try {
                    performStoryRingClick(storyRing, isConversationApp = isConversationApp)
                } finally {
                    if (storyRing !== root) runCatching { storyRing.recycle() }
                }
                if (clicked) {
                    session.sectionOpened = true
                    session.tabSelectAttempts = 0
                    session.totalScrollCount = 0
                    session.stuckScrollCount = 0
                    session.lastFingerprint = null
                    session.step = Step.SCAN_AND_SCROLL
                    logStep(ExactFindStep.OPEN_SECTION, "opened_story_ring", "account=${expectedAccount ?: session.target.appLabel}")
                    return true
                }
            }
            session.tabSelectAttempts++
            if (session.tabSelectAttempts >= 5) {
                val who = expectedAccount ?: session.target.appLabel
                finishWithOutcome(
                    service,
                    session,
                    ExactFindStep.OPEN_SECTION,
                    buildStoryExpiryMessage(session, "No active story found on $who"),
                )
            }
            return false
        }

        _statusMessage.value = "Step 3: Opening $wantedSection section only…"

        val tabNode = findFirstMatchingNode(root) { node ->
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName.orEmpty()
            if (ExactFindActionSafety.isForbiddenInteraction(t, d, id, allowNavigationTabLabel = true)) {
                return@findFirstMatchingNode false
            }
            session.adapter?.isSectionTabNode(wantedSection, t, d, id)
                ?: AutoFindMatcher.isTabNodeMatchingName(wantedSection, t, d, id)
        }
        if (tabNode != null) {
            val alreadySelected = runCatching { tabNode.isSelected }.getOrDefault(false)
            val clicked = try {
                if (alreadySelected) true else performClickOrParent(tabNode, allowNavigationTabLabel = true)
            } finally {
                if (tabNode !== root) runCatching { tabNode.recycle() }
            }
            if (clicked) {
                session.sectionOpened = true
                session.tabSelectAttempts = 0
                session.openItemAttempts = 0
                session.gridScrollCount = 0
                session.seenGridTileSignatures.clear()
                session.totalScrollCount = 0
                session.stuckScrollCount = 0
                session.lastFingerprint = null
                session.step = Step.OPEN_FIRST_ITEM
                logStep(
                    ExactFindStep.OPEN_SECTION,
                    if (alreadySelected) "section_already_selected" else "opened_section",
                    "section=$wantedSection",
                )
                return !alreadySelected
            }
        }
        session.tabSelectAttempts++
        if (session.tabSelectAttempts >= 7) {
            // Strict rule: do NOT search other sections as fallback.
            finishWithOutcome(
                service,
                session,
                ExactFindStep.OPEN_SECTION,
                "Could not find the $wantedSection section inside ${session.target.appLabel}.",
            )
        }
        return false
    }

    private fun handleOpenFirstItem(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
        isProfileGrid: Boolean,
        liveEng: EngagementMetrics?,
    ): Boolean {
        if (!isProfileGrid && liveEng != null && !liveEng.isEmpty()) {
            session.step = Step.SCAN_AND_SCROLL
            return false
        }
        val tabLabel = session.strictSection ?: session.target.contentType
        _statusMessage.value = "Step 4: Shortlisting items in $tabLabel (views first)…"

        val dm = service.resources.displayMetrics
        // 1. Real Step 4 shortlisting: inspect visible grid tiles for saved views / likes / caption.
        val shortlistResult = findBestGridTileByViewsAndCaption(root, session, dm.widthPixels, dm.heightPixels)
        if (shortlistResult.bestMatch != null) {
            val tile = shortlistResult.bestMatch
            val clicked = try {
                performClickOrParent(tile)
            } finally {
                if (tile !== root) runCatching { tile.recycle() }
            }
            if (clicked) {
                logStep(ExactFindStep.SHORTLIST_ITEMS, "opened_ranked_tile", "section=$tabLabel detail=${shortlistResult.detail}")
                session.step = Step.SCAN_AND_SCROLL
                return true
            }
        } else if (shortlistResult.gridHasViewCounts &&
            session.target.targetEngagement?.views != null &&
            session.gridScrollCount < 5
        ) {
            // Grid visibly shows view counts and none matched saved views yet — scroll the grid first!
            session.gridScrollCount++
            logStep(
                ExactFindStep.SHORTLIST_ITEMS,
                "scroll_grid_for_views",
                "section=$tabLabel scroll=${session.gridScrollCount}/5 seenTiles=${session.seenGridTileSignatures.size}",
            )
            return dispatchVerticalSwipeUp(service, dm.widthPixels, dm.heightPixels)
        }

        // 2. Fallback to text/caption matching rows (e.g., YouTube Videos, LinkedIn Posts, Reddit Posts).
        val matchedCard = findBestMatchingContentCard(root, session.target, dm.widthPixels, dm.heightPixels)
        if (matchedCard != null) {
            val clicked = try {
                performClickOrParent(matchedCard)
            } finally {
                if (matchedCard !== root) runCatching { matchedCard.recycle() }
            }
            if (clicked) {
                logStep(ExactFindStep.SHORTLIST_ITEMS, "opened_shortlisted_card", "section=$tabLabel")
                session.step = Step.SCAN_AND_SCROLL
                return true
            }
        }

        // 3. If the grid hides views (or after scrolling grid), open items in this strict section sequentially.
        val labeledThumb = findFirstMatchingNode(root) { node ->
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName.orEmpty()
            if (ExactFindActionSafety.isForbiddenInteraction(t, d, id)) return@findFirstMatchingNode false
            session.adapter?.isGridItemNode(session.target.contentType, t, d, id)
                ?: AutoFindMatcher.isGridThumbnailLabel(session.target.contentType, t, d, id)
        }
        if (labeledThumb != null) {
            val clicked = try {
                performClickOrParent(labeledThumb)
            } finally {
                if (labeledThumb !== root) runCatching { labeledThumb.recycle() }
            }
            if (clicked) {
                logStep(ExactFindStep.SHORTLIST_ITEMS, "opened_grid_item", "section=$tabLabel")
                session.step = Step.SCAN_AND_SCROLL
                return true
            }
        }

        session.openItemAttempts++
        if (session.openItemAttempts >= 2) {
            val allowFullWidth = session.target.appLabel.equals("YouTube", ignoreCase = true) &&
                session.target.contentType.equals("video", ignoreCase = true)
            val thumb = findFirstGridThumbnailByGeometry(root, dm.widthPixels, dm.heightPixels, allowFullWidth)
            if (thumb != null) {
                val clicked = try {
                    performClickOrParent(thumb)
                } finally {
                    if (thumb !== root) runCatching { thumb.recycle() }
                }
                if (clicked) {
                    logStep(ExactFindStep.SHORTLIST_ITEMS, "opened_geometry_item", "section=$tabLabel")
                    session.step = Step.SCAN_AND_SCROLL
                    return true
                }
            }
        }

        // Strict rule: NEVER perform a blind hardcoded coordinate tap.
        if (session.openItemAttempts >= 4) {
            if (!isProfileGrid) {
                session.step = Step.SCAN_AND_SCROLL
            } else {
                finishWithOutcome(
                    service,
                    session,
                    ExactFindStep.SHORTLIST_ITEMS,
                    "No openable items were detected in $tabLabel.",
                )
            }
        }
        return false
    }

    private fun handleScanAndScroll(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
        texts: List<String>,
        liveEng: EngagementMetrics?,
        isProfileGrid: Boolean,
        openScreenConflictingAuthor: Boolean,
    ): Boolean {
        val isStoryMode = ExactFindPipeline.isStoryContentType(session.target.contentType) &&
            session.strictSection.equals("Story", ignoreCase = true)
        val comparison = EngagementMetricsRules.formatComparison(session.target.targetEngagement, liveEng)
        val tabLabel = session.strictSection ?: "section"
        val maxSteps = if (isStoryMode) MAX_STORY_FRAMES else MAX_SCROLLS_IN_SECTION
        val stepLabel = "$tabLabel ${session.totalScrollCount + 1}/$maxSteps"
        _statusMessage.value = if (comparison.isNotBlank()) "$stepLabel · $comparison" else "$stepLabel…"

        val fingerprint = buildScreenFingerprint(texts, liveEng)
        val stuck = fingerprint.isNotBlank() && fingerprint == session.lastFingerprint
        if (stuck) {
            session.stuckScrollCount++
        } else {
            session.stuckScrollCount = 0
            session.lastFingerprint = fingerprint
        }

        // Story safety: if advancing moved past the creator's last story onto another account, stop immediately.
        if (isStoryMode && openScreenConflictingAuthor) {
            val who = session.target.primaryAccountQuery() ?: session.target.appLabel
            finishWithOutcome(
                service = service,
                session = session,
                failedStep = ExactFindStep.OPEN_AND_VERIFY,
                failureReason = "Reached the end of $who's active story without a verified frame match.",
            )
            return false
        }

        val maxStuck = if (isStoryMode) 2 else 3
        val exhausted = session.totalScrollCount >= maxSteps || session.stuckScrollCount >= maxStuck
        if (exhausted) {
            val failedStep = if (session.verifiedCandidates.isNotEmpty()) {
                ExactFindStep.OPEN_AND_VERIFY
            } else {
                ExactFindStep.COMPARE_METRICS
            }
            val reason = when {
                session.verifiedCandidates.size > 1 ->
                    "${session.verifiedCandidates.size} candidates fit — choose the exact item."
                isStoryMode -> {
                    val who = session.target.primaryAccountQuery() ?: session.target.appLabel
                    val hasCaption = AutoFindMatcher.extractMeaningfulTokens(
                        listOfNotNull(session.target.title, session.target.caption).joinToString(" "),
                    ).isNotEmpty()
                    val hasMetrics = (session.target.targetEngagement?.metricCount() ?: 0) > 0
                    if (!hasCaption && !hasMetrics) {
                        "Opened $who's active story viewer, but no caption or public counts were saved to verify the exact frame."
                    } else {
                        buildStoryExpiryMessage(session, "Checked ${session.totalScrollCount + 1} active story frame(s) on $who with no verified exact match")
                    }
                }
                else -> "Scanned ${session.totalScrollCount} items in $tabLabel with no verified exact match."
            }
            finishWithOutcome(service, session, failedStep, reason)
            return false
        }

        val dm = service.resources.displayMetrics

        // Stories advance horizontally via a safe right-edge tap (NOT vertical swipe up, which closes
        // the story or opens link stickers / reply drawers).
        if (isStoryMode) {
            val tapped = dispatchTap(service, dm.widthPixels * 0.85f, dm.heightPixels * 0.50f)
            if (tapped) {
                session.totalScrollCount++
                logStep(ExactFindStep.SHORTLIST_ITEMS, "story_next_frame", "frame=${session.totalScrollCount}/$MAX_STORY_FRAMES")
                return true
            }
            return false
        }

        val isPlayerScreen = liveEng != null && liveEng.metricCount() >= 2 && !isProfileGrid
        if (!isPlayerScreen) {
            val directMatch = findBestMatchingContentCard(root, session.target, dm.widthPixels, dm.heightPixels)
            if (directMatch != null) {
                val clicked = try {
                    performClickOrParent(directMatch)
                } finally {
                    if (directMatch !== root) runCatching { directMatch.recycle() }
                }
                if (clicked) {
                    _statusMessage.value = "Step 6: Opening candidate to verify account & counts…"
                    return true
                }
            }
        }

        val isVerticalReelFeed = session.target.contentType.lowercase() in setOf("reel", "short", "video")
        var scrolled = false
        if (isVerticalReelFeed || stuck || isProfileGrid) {
            scrolled = dispatchVerticalSwipeUp(service, dm.widthPixels, dm.heightPixels)
        }
        if (!scrolled && !isProfileGrid) {
            val scrollable = findVerticalScrollableNode(root)
            if (scrollable != null) {
                scrolled = try {
                    scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                } finally {
                    if (scrollable !== root) runCatching { scrollable.recycle() }
                }
            }
        }
        if (!scrolled) {
            scrolled = dispatchVerticalSwipeUp(service, dm.widthPixels, dm.heightPixels)
        }

        if (scrolled) {
            session.totalScrollCount++
            logStep(ExactFindStep.SHORTLIST_ITEMS, "scroll", "count=${session.totalScrollCount}/$MAX_SCROLLS_IN_SECTION section=$tabLabel")
            return true
        }
        return false
    }

    private fun buildStoryExpiryMessage(session: Session, prefix: String): String {
        val capturedAt = session.target.capturedAtMs
        val isOlderThan24h = capturedAt != null && capturedAt > 0L && (System.currentTimeMillis() - capturedAt) > STORY_TTL_MS
        return if (isOlderThan24h) {
            "$prefix — it was captured more than 24 hours ago, and stories expire after 24 hours unless saved as a Highlight."
        } else {
            "$prefix — stories expire after 24 hours unless saved as a Highlight."
        }
    }

    private fun formatBestSummary(session: Session): String {
        val parts = mutableListOf<String>()
        if (!session.strictSection.isNullOrBlank()) parts += "in ${session.strictSection}"
        if (session.bestMatchedFields.isNotEmpty()) parts += "matched ${session.bestMatchedFields.joinToString(", ")}"
        if (!session.bestRejectionReason.isNullOrBlank()) parts += "rejected=${session.bestRejectionReason}"
        return if (parts.isEmpty()) "" else " (closest: ${parts.joinToString(" · ")})"
    }

    private fun buildScreenFingerprint(texts: List<String>, liveEng: EngagementMetrics?): String {
        val engPart = "${liveEng?.views}|${liveEng?.likes}|${liveEng?.shares}|${liveEng?.comments}|${liveEng?.reposts}"
        val textPart = texts.take(14).joinToString("|").take(200)
        return "$engPart::$textPart"
    }

    private fun dispatchVerticalSwipeUp(
        service: AccessibilityService,
        screenW: Int,
        screenH: Int,
    ): Boolean = runCatching {
        val x = screenW * 0.5f
        val startY = screenH * 0.80f
        val endY = screenH * 0.18f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        service.dispatchGesture(gesture, null, null)
    }.getOrDefault(false)

    private fun dispatchTap(
        service: AccessibilityService,
        x: Float,
        y: Float,
    ): Boolean = runCatching {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 70L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        service.dispatchGesture(gesture, null, null)
    }.getOrDefault(false)

    /**
     * Tree-ordered DFS collector skipping invisible / off-screen recycled nodes so adjacent
     * RecyclerView / ViewPager2 reels never contaminate the active item's engagement counts.
     * Never recycles [root].
     */
    private fun collectTreeOrdered(
        root: AccessibilityNodeInfo,
        texts: MutableList<String>,
        viewIds: LinkedHashMap<String, String>,
        maxNodes: Int,
        screenW: Int,
        screenH: Int,
    ) {
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        val rect = Rect()
        stack.addLast(root to true)
        var visited = 0
        while (stack.isNotEmpty() && visited < maxNodes) {
            val (node, isRoot) = stack.removeLast()
            visited++
            try {
                if (runCatching { node.isPassword }.getOrDefault(false)) continue
                var emitSelf = true
                if (!isRoot) {
                    val visible = runCatching { node.isVisibleToUser }.getOrDefault(true)
                    if (!visible) continue
                    runCatching { node.getBoundsInScreen(rect) }
                    val hasBounds = rect.width() > 0 && rect.height() > 0
                    val strictlyOffScreen = hasBounds && (
                        rect.bottom <= 0 || rect.top >= screenH ||
                            rect.right <= 0 || rect.left >= screenW
                        )
                    // Only prune entire subtree when positive bounds sit strictly outside the viewport.
                    // Wrapper ViewGroups reporting (0,0,0,0) on some OEM ROMs may still hold visible reel counters.
                    if (strictlyOffScreen) continue
                    if (!hasBounds) emitSelf = false
                }
                val text = if (emitSelf) runCatching { node.text?.toString()?.trim() }.getOrNull() else null
                val desc = if (emitSelf) runCatching { node.contentDescription?.toString()?.trim() }.getOrNull() else null
                val id = runCatching { node.viewIdResourceName }.getOrNull()
                if (!text.isNullOrEmpty()) {
                    texts.add(text)
                    if (!id.isNullOrBlank() && !viewIds.containsKey(id)) {
                        viewIds[id] = text
                    }
                }
                if (!desc.isNullOrEmpty() && desc.length in 1..300 && desc != text) {
                    texts.add(desc)
                    if (!id.isNullOrBlank()) {
                        if (text.isNullOrEmpty() && !viewIds.containsKey(id)) {
                            viewIds[id] = desc
                        } else if (!viewIds.containsKey("$id#desc")) {
                            viewIds["$id#desc"] = desc
                        }
                    }
                }
                val stateDesc = if (emitSelf) runCatching { node.stateDescription?.toString()?.trim() }.getOrNull() else null
                if (!stateDesc.isNullOrEmpty() && stateDesc.length in 1..120 && stateDesc != text && stateDesc != desc) {
                    texts.add(stateDesc)
                    if (!id.isNullOrBlank() && !viewIds.containsKey("$id#state")) {
                        viewIds["$id#state"] = stateDesc
                    }
                }
                val count = runCatching { node.childCount }.getOrDefault(0)
                // Push children in reverse so they pop in visual pre-order.
                for (i in count - 1 downTo 0) {
                    if (stack.size + visited >= maxNodes * 2) break
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    stack.addLast(child to false)
                }
            } finally {
                if (!isRoot) runCatching { node.recycle() }
            }
        }
        while (stack.isNotEmpty()) {
            val (left, leftRoot) = stack.removeLast()
            if (!leftRoot) runCatching { left.recycle() }
        }
    }

    private fun findBestMatchingContentCard(
        root: AccessibilityNodeInfo,
        target: AutoFindTarget,
        screenW: Int,
        screenH: Int,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        queue.addLast(root to true)
        val rect = Rect()
        var visited = 0
        var best: AccessibilityNodeInfo? = null
        var bestIsRoot = false
        var bestHeight = Int.MAX_VALUE
        val minY = (screenH * 0.10f).toInt()
        val maxY = (screenH * 0.92f).toInt()

        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, isRoot) = queue.removeFirst()
            visited++
            var keep = false
            val valid = runCatching {
                !node.isPassword && !node.isEditable &&
                    node.className?.toString()?.contains("EditText", ignoreCase = true) != true &&
                    node.isVisibleToUser
            }.getOrDefault(false)
            if (valid && !isRoot) {
                node.getBoundsInScreen(rect)
                val inViewport = rect.width() >= (screenW * 0.25f) &&
                    rect.height() in 36..(screenH * 0.65f).toInt() &&
                    rect.bottom > minY && rect.top < maxY
                if (inViewport) {
                    val t = node.text?.toString()?.trim().orEmpty()
                    val d = node.contentDescription?.toString()?.trim().orEmpty()
                    val id = node.viewIdResourceName.orEmpty()
                    if (!ExactFindActionSafety.isForbiddenInteraction(t, d, id) &&
                        AutoFindMatcher.isMatchingContentListItem(target, t, d)
                    ) {
                        if (rect.height() < bestHeight) {
                            if (best != null && !bestIsRoot) runCatching { best.recycle() }
                            best = node
                            bestIsRoot = isRoot
                            bestHeight = rect.height()
                            keep = true
                        }
                    }
                }
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                if (queue.size + visited >= MAX_NODES * 2) break
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.addLast(child to false)
            }
            if (!isRoot && !keep) runCatching { node.recycle() }
        }
        while (queue.isNotEmpty()) {
            val (left, leftRoot) = queue.removeFirst()
            if (!leftRoot) runCatching { left.recycle() }
        }
        return best
    }

    private data class GridShortlistResult(
        val bestMatch: AccessibilityNodeInfo?,
        val gridHasViewCounts: Boolean,
        val detail: String,
    )

    private fun hasConflictingTopHandle(targetAccount: String, orderedLines: List<String>): Boolean {
        val normTarget = AutoFindMatcher.normalizeHandle(targetAccount)?.removePrefix("@") ?: return false
        val atRegex = Regex("""(?<![a-zA-Z0-9._%+-])@[a-zA-Z0-9._]{2,40}""")
        return orderedLines.take(12).any { line ->
            val found = atRegex.find(line)?.value?.removePrefix("@")?.lowercase()
            found != null && found != normTarget
        }
    }

    /**
     * Collects visible clickable grid/list tiles, reads each tile's own subtree view count / likes /
     * caption, and ranks them with [ExactFindPipeline.rankShortlist] (views first).
     */
    private fun findBestGridTileByViewsAndCaption(
        root: AccessibilityNodeInfo,
        session: Session,
        screenW: Int,
        screenH: Int,
    ): GridShortlistResult {
        val tileNodes = mutableListOf<Pair<AccessibilityNodeInfo, Boolean>>()
        val shortlistItems = mutableListOf<app.mnemora.domain.ExactFindShortlistItem>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        queue.addLast(root to true)
        val rect = Rect()
        val minY = (screenH * 0.22f).toInt()
        val maxY = (screenH * 0.90f).toInt()
        val minW = (screenW * 0.16f).toInt()
        val maxW = screenW
        var visited = 0
        var gridHasViews = false

        while (queue.isNotEmpty() && visited < MAX_NODES && tileNodes.size < 24) {
            val (node, isRoot) = queue.removeFirst()
            visited++
            var kept = false
            val eligible = !isRoot && runCatching {
                !node.isPassword && !node.isEditable && node.isClickable && node.isVisibleToUser
            }.getOrDefault(false)
            if (eligible) {
                node.getBoundsInScreen(rect)
                val w = rect.width()
                val h = rect.height()
                val sizeOk = w in minW..maxW && h in minW..(screenH * 0.55f).toInt() &&
                    rect.top >= minY && rect.bottom <= maxY
                if (sizeOk) {
                    val t = node.text?.toString().orEmpty()
                    val d = node.contentDescription?.toString().orEmpty()
                    val id = node.viewIdResourceName.orEmpty()
                    if (!AutoFindMatcher.isForbiddenTabLabel(t) &&
                        !AutoFindMatcher.isForbiddenTabLabel(d) &&
                        !ExactFindActionSafety.isForbiddenInteraction(t, d, id)
                    ) {
                        val subTexts = mutableListOf<String>()
                        val subIds = LinkedHashMap<String, String>()
                        collectSubtreeCompact(node, subTexts, subIds, 24)
                        val gridViews = ExactFindPipeline.extractGridViewCount(subTexts, subIds)
                        if (gridViews != null) gridHasViews = true
                        val subEng = EngagementMetricsRules.extractFromLinesAndViewIds(subTexts, subIds, subTexts)
                            .let { base ->
                                if (base.views == null && gridViews != null) {
                                    base.copy(views = gridViews.first, viewsRaw = gridViews.second)
                                } else {
                                    base
                                }
                            }
                            .takeUnless { it.isEmpty() }
                        val sig = "${gridViews?.second ?: ""}|${subTexts.joinToString("|").take(120)}"
                        if (sig.isNotBlank() && sig !in session.seenGridTileSignatures &&
                            (gridViews != null || subTexts.any { it.length >= 6 })
                        ) {
                            session.seenGridTileSignatures.add(sig)
                            tileNodes.add(node to false)
                            shortlistItems.add(
                                app.mnemora.domain.ExactFindShortlistItem(
                                    fingerprint = sig,
                                    label = subTexts.firstOrNull().orEmpty(),
                                    captionSnippet = subTexts.joinToString(" ").take(140),
                                    engagement = subEng,
                                    postedDateText = ExactFindPipeline.extractPostedDateText(subTexts),
                                    rankScore = 0.0,
                                ),
                            )
                            kept = true
                        }
                    }
                }
            }
            if (!kept) {
                val count = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until count) {
                    if (queue.size + visited >= MAX_NODES * 2) break
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    queue.addLast(child to false)
                }
            }
            if (!isRoot && !kept) runCatching { node.recycle() }
        }
        while (queue.isNotEmpty()) {
            val (left, leftRoot) = queue.removeFirst()
            if (!leftRoot) runCatching { left.recycle() }
        }

        if (shortlistItems.isEmpty()) {
            tileNodes.forEach { (n, isR) -> if (!isR) runCatching { n.recycle() } }
            return GridShortlistResult(null, gridHasViews, "no_tiles")
        }

        val ranked = ExactFindPipeline.rankShortlist(session.target, shortlistItems)
        val top = ranked.firstOrNull()
        val hasPositiveSignal = top != null && top.rankScore >= 4.0
        val winnerIdx = if (hasPositiveSignal) {
            shortlistItems.indexOfFirst { it.fingerprint == top!!.fingerprint }
        } else {
            -1
        }
        val winner = if (winnerIdx in tileNodes.indices) tileNodes[winnerIdx].first else null
        tileNodes.forEachIndexed { idx, (n, isR) ->
            if (idx != winnerIdx && !isR) runCatching { n.recycle() }
        }
        val detail = if (top != null) {
            "views=${top.engagement?.viewsRaw ?: "unknown"} score=${"%.1f".format(top.rankScore)}"
        } else {
            "none"
        }
        return GridShortlistResult(winner, gridHasViews, detail)
    }

    private fun collectSubtreeCompact(
        tileRoot: AccessibilityNodeInfo,
        texts: MutableList<String>,
        viewIds: LinkedHashMap<String, String>,
        maxNodes: Int,
    ) {
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        stack.addLast(tileRoot to true)
        var visited = 0
        while (stack.isNotEmpty() && visited < maxNodes) {
            val (n, isR) = stack.removeLast()
            visited++
            try {
                val t = runCatching { n.text?.toString()?.trim() }.getOrNull()
                val d = runCatching { n.contentDescription?.toString()?.trim() }.getOrNull()
                val id = runCatching { n.viewIdResourceName }.getOrNull()
                if (!t.isNullOrEmpty()) {
                    texts.add(t)
                    if (!id.isNullOrBlank() && !viewIds.containsKey(id)) viewIds[id] = t
                }
                if (!d.isNullOrEmpty() && d != t) {
                    texts.add(d)
                    if (!id.isNullOrBlank() && !viewIds.containsKey("$id#desc")) viewIds["$id#desc"] = d
                }
                val st = runCatching { n.stateDescription?.toString()?.trim() }.getOrNull()
                if (!st.isNullOrEmpty() && st != t && st != d) {
                    texts.add(st)
                    if (!id.isNullOrBlank() && !viewIds.containsKey("$id#state")) viewIds["$id#state"] = st
                }
                val c = runCatching { n.childCount }.getOrDefault(0)
                for (i in c - 1 downTo 0) {
                    val ch = runCatching { n.getChild(i) }.getOrNull() ?: continue
                    stack.addLast(ch to false)
                }
            } finally {
                if (!isR) runCatching { n.recycle() }
            }
        }
        while (stack.isNotEmpty()) {
            val (left, isR) = stack.removeLast()
            if (!isR) runCatching { left.recycle() }
        }
    }

    private fun performClickOrParent(
        node: AccessibilityNodeInfo,
        allowNavigationTabLabel: Boolean = false,
    ): Boolean {
        val selfText = node.text?.toString().orEmpty()
        val selfDesc = node.contentDescription?.toString().orEmpty()
        val selfId = node.viewIdResourceName.orEmpty()
        if (ExactFindActionSafety.isForbiddenInteraction(selfText, selfDesc, selfId, allowNavigationTabLabel)) {
            Log.w(TAG, "Blocked forbidden click on text='$selfText' desc='$selfDesc' id='$selfId'")
            return false
        }
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        var current = runCatching { node.parent }.getOrNull()
        var depth = 0
        while (current != null && depth < 4) {
            val next = runCatching { current.parent }.getOrNull()
            try {
                val pText = current.text?.toString().orEmpty()
                val pDesc = current.contentDescription?.toString().orEmpty()
                val pId = current.viewIdResourceName.orEmpty()
                if (ExactFindActionSafety.isForbiddenInteraction(pText, pDesc, pId, allowNavigationTabLabel)) {
                    next?.recycle()
                    return false
                }
                if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    next?.recycle()
                    return true
                }
            } finally {
                runCatching { current.recycle() }
            }
            current = next
            depth++
        }
        current?.recycle()
        return false
    }

    private fun performStoryRingClick(
        node: AccessibilityNodeInfo,
        isConversationApp: Boolean,
    ): Boolean {
        val selfText = node.text?.toString().orEmpty()
        val selfDesc = node.contentDescription?.toString().orEmpty()
        val selfId = node.viewIdResourceName.orEmpty()
        if (!ExactFindActionSafety.isAllowedStoryRingNode(selfText, selfDesc, selfId, isConversationApp)) {
            Log.w(TAG, "Blocked unsafe story-ring click on text='$selfText' desc='$selfDesc' id='$selfId'")
            return false
        }
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        var current = runCatching { node.parent }.getOrNull()
        var depth = 0
        while (current != null && depth < 3) {
            val next = runCatching { current.parent }.getOrNull()
            try {
                val pText = current.text?.toString().orEmpty()
                val pDesc = current.contentDescription?.toString().orEmpty()
                val pId = current.viewIdResourceName.orEmpty()
                if (ExactFindActionSafety.isForbiddenInteraction(pText, pDesc, pId) &&
                    !ExactFindActionSafety.isAllowedStoryRingNode(pText, pDesc, pId, isConversationApp)
                ) {
                    next?.recycle()
                    return false
                }
                if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    next?.recycle()
                    return true
                }
            } finally {
                runCatching { current.recycle() }
            }
            current = next
            depth++
        }
        current?.recycle()
        return false
    }

    private fun findFirstMatchingNode(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        queue.addLast(root to true)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, isRoot) = queue.removeFirst()
            visited++
            val matches = runCatching { !node.isPassword && predicate(node) }.getOrDefault(false)
            if (matches) {
                while (queue.isNotEmpty()) {
                    val (left, leftRoot) = queue.removeFirst()
                    if (!leftRoot) runCatching { left.recycle() }
                }
                return node
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                if (queue.size + visited >= MAX_NODES * 2) break
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                if (runCatching { child.isPassword }.getOrDefault(false)) {
                    runCatching { child.recycle() }
                    continue
                }
                queue.addLast(child to false)
            }
            if (!isRoot) runCatching { node.recycle() }
        }
        while (queue.isNotEmpty()) {
            val (left, leftRoot) = queue.removeFirst()
            if (!leftRoot) runCatching { left.recycle() }
        }
        return null
    }

    private fun findFirstGridThumbnailByGeometry(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int,
        allowFullWidthRow: Boolean = false,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        queue.addLast(root to true)
        var visited = 0
        var best: AccessibilityNodeInfo? = null
        var bestIsRoot = false
        var bestScore = Int.MAX_VALUE
        val rect = Rect()
        val minW = (screenW * 0.16f).toInt()
        val maxW = if (allowFullWidthRow) screenW else (screenW * 0.52f).toInt()
        val minY = if (allowFullWidthRow) (screenH * 0.16f).toInt() else (screenH * 0.30f).toInt()
        val maxY = (screenH * 0.88f).toInt()

        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, isRoot) = queue.removeFirst()
            visited++
            var keep = false
            val clickable = runCatching { node.isClickable && !node.isPassword }.getOrDefault(false)
            if (clickable) {
                node.getBoundsInScreen(rect)
                val w = rect.width()
                val h = rect.height()
                if (w in minW..maxW && h >= minW && rect.top >= minY && rect.bottom <= maxY) {
                    val desc = node.contentDescription?.toString().orEmpty()
                    val text = node.text?.toString().orEmpty()
                    val id = node.viewIdResourceName.orEmpty()
                    if (!AutoFindMatcher.isForbiddenTabLabel(desc) &&
                        !AutoFindMatcher.isForbiddenTabLabel(text) &&
                        !ExactFindActionSafety.isForbiddenInteraction(text, desc, id)
                    ) {
                        val posScore = rect.top * 2 + rect.left
                        if (posScore < bestScore) {
                            if (best != null && !bestIsRoot) runCatching { best.recycle() }
                            best = node
                            bestIsRoot = isRoot
                            bestScore = posScore
                            keep = true
                        }
                    }
                }
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                if (queue.size + visited >= MAX_NODES * 2) break
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.addLast(child to false)
            }
            if (!isRoot && !keep) runCatching { node.recycle() }
        }
        while (queue.isNotEmpty()) {
            val (left, leftRoot) = queue.removeFirst()
            if (!leftRoot) runCatching { left.recycle() }
        }
        return best
    }

    private fun findVerticalScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        queue.addLast(root to true)
        var visited = 0
        var best: AccessibilityNodeInfo? = null
        var bestIsRoot = false
        var bestArea = -1
        val rect = Rect()

        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, isRoot) = queue.removeFirst()
            visited++
            var keep = false
            val scrollable = runCatching { node.isScrollable }.getOrDefault(false)
            if (scrollable) {
                val cls = node.className?.toString().orEmpty().lowercase()
                val id = node.viewIdResourceName.orEmpty().lowercase()
                val isHorizontalPager = cls.contains("horizontalscrollview") ||
                    cls.contains("viewpager") ||
                    cls.contains("tablayout") ||
                    id.contains("profile_viewpager") ||
                    id.contains("tab_layout") ||
                    id.contains("tabs_container")
                if (!isHorizontalPager) {
                    node.getBoundsInScreen(rect)
                    val area = rect.width() * rect.height()
                    if (area > bestArea) {
                        if (best != null && !bestIsRoot) runCatching { best.recycle() }
                        best = node
                        bestIsRoot = isRoot
                        bestArea = area
                        keep = true
                    }
                }
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                if (queue.size + visited >= MAX_NODES * 2) break
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                queue.addLast(child to false)
            }
            if (!isRoot && !keep) runCatching { node.recycle() }
        }
        while (queue.isNotEmpty()) {
            val (left, leftRoot) = queue.removeFirst()
            if (!leftRoot) runCatching { left.recycle() }
        }
        return best
    }

    private fun showToast(context: Context, message: String) {
        mainHandler.post {
            runCatching {
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}

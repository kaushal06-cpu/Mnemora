package app.mnemora.capture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import app.mnemora.domain.AutoFindCandidateSummary
import app.mnemora.domain.AutoFindMatchScore
import app.mnemora.domain.AutoFindMatcher
import app.mnemora.domain.AutoFindTarget
import app.mnemora.domain.EngagementMetrics
import app.mnemora.domain.EngagementMetricsRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Bounded, user-initiated Accessibility-guided Auto-Find controller.
 *
 * Key upgrades:
 * - Collects tree-ordered DFS text/contentDescription/viewId data so sibling label+counter pairs
 *   (["Like", "12.5K"], ["Comment", "342"], ["Share", "89"], ["Repost", "14"]) are compared accurately.
 * - Uses 1-item-per-swipe vertical gestures on short-video/reel feeds so items are never skipped over.
 * - Scans the primary tab first (Reels/Shorts/Videos/Posts), and if not found after hitting the bottom
 *   or per-tab limit, navigates back to the profile grid and checks Posts, Reposts, and Tagged tabs too.
 * - Publishes live comparison text AND the closest candidate summary so Seen/Ask show exact differences.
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
        val expectedPackage: String?,
        var step: Step,
        val startedAtMs: Long,
        val tabsToScan: List<String>,
        var currentTabIndex: Int = 0,
        var lastActionMs: Long = 0L,
        var totalScrollCount: Int = 0,
        var tabScrollCount: Int = 0,
        var searchClickAttempts: Int = 0,
        var typeAttempts: Int = 0,
        var accountSelectAttempts: Int = 0,
        var tabSelectAttempts: Int = 0,
        var openItemAttempts: Int = 0,
        var returnBackAttempts: Int = 0,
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
        var inTargetAccountSession: Boolean = false,
        var lastFingerprint: String? = null,
        var stuckScrollCount: Int = 0,
        var bestScore: Double = 0.0,
        var bestMatchedFields: List<String> = emptyList(),
        var bestLiveEngagement: EngagementMetrics? = null,
        var bestTabName: String? = null,
    ) {
        fun currentTabName(): String? = tabsToScan.getOrNull(currentTabIndex)
    }

    private const val TIMEOUT_MS = 75_000L
    private const val LAUNCH_GRACE_MS = 4_000L
    private const val ACTION_PACE_MS = 850L
    private const val SETTLE_RECHECK_MS = 680L
    private const val MAX_SCROLLS_PER_TAB = 12
    private const val MAX_TOTAL_SCROLLS = 28
    private const val MAX_NODES = 750

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var settleRunnable: Runnable? = null

    @Volatile
    private var active: Session? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _lastBestCandidate = MutableStateFlow<AutoFindCandidateSummary?>(null)
    val lastBestCandidate: StateFlow<AutoFindCandidateSummary?> = _lastBestCandidate.asStateFlow()

    fun isActive(): Boolean = active != null

    fun clearLastBestCandidate() {
        _lastBestCandidate.value = null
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
        )
        synchronized(lock) {
            clearPendingSettle()
            active = Session(
                target = target,
                expectedPackage = pkg,
                step = Step.WHATSAPP_FIND_CHAT,
                startedAtMs = nowMs,
                tabsToScan = emptyList(),
                lastActionMs = nowMs,
                waPreferUpdatesTab = preferUpdatesTab,
                waPreferCommunitiesTab = preferCommunitiesTab,
                inTargetAccountSession = true,
            )
            _isRunning.value = true
            _lastBestCandidate.value = null
            _statusMessage.value = when {
                preferCommunitiesTab -> "Opening WhatsApp Communities for $cleanContact…"
                preferUpdatesTab -> "Opening WhatsApp Updates for $cleanContact…"
                else -> "Opening WhatsApp chat with $cleanContact…"
            }
        }
        val opened = IntentLaunchers.openApp(context, pkg, "WhatsApp")
        if (!opened) {
            cancel(context, "Could not open WhatsApp.")
            return false
        }
        return true
    }

    fun start(context: Context, target: AutoFindTarget): Boolean {
        val isWhatsApp = target.appLabel.equals("WhatsApp", ignoreCase = true) ||
            target.packageName in setOf("com.whatsapp", "com.whatsapp.w4b")
        if (isWhatsApp) {
            val contact = target.primaryAccountQuery() ?: target.title ?: target.effectiveSearchQuery()
            if (!contact.isNullOrBlank()) {
                return startWhatsAppChat(
                    context = context,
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

        val nowMs = System.currentTimeMillis()
        val isYouTubeVideo = target.appLabel.equals("YouTube", ignoreCase = true) &&
            target.contentType.equals("video", ignoreCase = true) &&
            !target.title.isNullOrBlank()
        // For YouTube full videos with a known title, searching the video title directly lands on
        // the exact video result instead of scrolling blindly through an entire channel.
        val hasProfileUrl = !isYouTubeVideo && !target.profileUrl.isNullOrBlank()
        val tabs = AutoFindMatcher.scanTabOrder(target.appLabel, target.contentType)
        val initialStep = if (hasProfileUrl) Step.SELECT_TAB else Step.OPEN_SEARCH
        val copyText = target.effectiveSearchQuery() ?: query.orEmpty()
        if (copyText.isNotBlank()) {
            IntentLaunchers.copyToClipboard(context, "Mnemora auto-find", copyText, toastMessage = null)
        }

        synchronized(lock) {
            clearPendingSettle()
            active = Session(
                target = target,
                expectedPackage = target.packageName?.takeIf { it.isNotBlank() && it != "app.mnemora" },
                step = initialStep,
                startedAtMs = nowMs,
                tabsToScan = tabs,
                currentTabIndex = 0,
                lastActionMs = nowMs,
                inTargetAccountSession = hasProfileUrl,
            )
            _isRunning.value = true
            _lastBestCandidate.value = null
            _statusMessage.value = "Opening ${target.appLabel} to match exact ${target.contentType}…"
        }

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

    private fun finishWithSummary(service: AccessibilityService, session: Session, message: String) {
        val comp = EngagementMetricsRules.formatComparison(session.target.targetEngagement, session.bestLiveEngagement)
        if (session.bestScore > 0.0 || session.bestLiveEngagement != null) {
            _lastBestCandidate.value = AutoFindCandidateSummary(
                appLabel = session.target.appLabel,
                contentType = session.target.contentType,
                tabName = session.bestTabName,
                matchedFields = session.bestMatchedFields,
                targetEngagement = session.target.targetEngagement,
                liveEngagement = session.bestLiveEngagement,
                comparisonLine = comp,
                score = session.bestScore,
                exactMatch = false,
            )
        }
        cancel(service, message)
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

        val checkScore: AutoFindMatchScore = AutoFindMatcher.scoreCandidate(
            target = session.target,
            visibleTexts = combinedTexts,
            liveEngagement = liveEng,
            allowEngagementOnlyInAccount = session.inTargetAccountSession,
        )
        if ("account" in checkScore.matchedFields) {
            session.inTargetAccountSession = true
        }
        val shouldUpdateBest = checkScore.score > session.bestScore ||
            (checkScore.score == session.bestScore &&
                checkScore.matchedMetricCount > (session.bestMatchedFields.count { it in setOf("likes", "comments", "shares", "reposts") }))
        if (shouldUpdateBest && (checkScore.score > 0.0 || liveEng != null)) {
            session.bestScore = checkScore.score
            session.bestMatchedFields = checkScore.matchedFields
            session.bestLiveEngagement = liveEng ?: session.bestLiveEngagement
            session.bestTabName = session.currentTabName()
        }

        // Only declare exact match when not sitting on a profile grid overview.
        if (checkScore.isExactMatch && !isProfileGrid) {
            val matchedSummary = checkScore.matchedFields.joinToString(", ").ifBlank { "details" }
            val comp = EngagementMetricsRules.formatComparison(session.target.targetEngagement, liveEng)
            _lastBestCandidate.value = AutoFindCandidateSummary(
                appLabel = session.target.appLabel,
                contentType = session.target.contentType,
                tabName = session.currentTabName(),
                matchedFields = checkScore.matchedFields,
                targetEngagement = session.target.targetEngagement,
                liveEngagement = liveEng,
                comparisonLine = comp,
                score = checkScore.score,
                exactMatch = true,
            )
            cancel(service, "Matched exact ${session.target.contentType} ($matchedSummary)!")
            return true
        }

        val acted = when (session.step) {
            Step.OPEN_SEARCH -> handleOpenSearch(root, session)
            Step.TYPE_QUERY -> handleTypeQuery(service, root, session)
            Step.SELECT_ACCOUNT -> handleSelectAccount(root, session)
            Step.SELECT_TAB -> handleSelectTab(root, session, isProfileGrid)
            Step.OPEN_FIRST_ITEM -> handleOpenFirstItem(service, root, session, isProfileGrid, liveEng)
            Step.SCAN_AND_SCROLL -> handleScanAndScroll(service, root, session, combinedTexts, liveEng, isProfileGrid)
            Step.RETURN_TO_PROFILE -> handleReturnToProfile(service, session, isProfileGrid)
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
            _statusMessage.value = "Closing profile photo preview…"
            return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }

        // 2. Already inside the exact chat or channel conversation!
        if (AutoFindMatcher.isWhatsAppConversationOpen(contact, visibleTexts, viewIds)) {
            val tabLabel = when {
                session.waCommunitiesTabTapped -> "Communities"
                session.waUpdatesTabTapped -> "Updates"
                else -> "Chats"
            }
            _lastBestCandidate.value = AutoFindCandidateSummary(
                appLabel = "WhatsApp",
                contentType = session.target.contentType,
                tabName = tabLabel,
                matchedFields = listOf("contact"),
                targetEngagement = null,
                liveEngagement = null,
                comparisonLine = "Opened: $contact ($tabLabel)",
                score = 10.0,
                exactMatch = true,
            )
            cancel(service, "Opened WhatsApp: $contact")
            return true
        }

        session.waAttempts++
        if (session.waAttempts > 26) {
            cancel(service, "Could not find \"$contact\" automatically — name copied, paste in WhatsApp search.")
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
        val rect = Rect()
        runCatching { node.getBoundsInScreen(rect) }
        val isSafeTextArea = rect.right > (screenW * 0.28f) && rect.height() > 0 && rect.centerY() > 0
        if (isSafeTextArea) {
            val safeX = maxOf(rect.left + rect.width() * 0.58f, screenW * 0.45f)
                .coerceAtMost(screenW * 0.85f)
            val safeY = rect.centerY().toFloat()
            if (dispatchTap(service, safeX, safeY)) return true
        }
        if (isSafeTextArea && node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        return performClickOrParent(node)
    }

    private fun handleOpenSearch(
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
            session.step = Step.SCAN_AND_SCROLL
        }
        return false
    }

    private fun handleTypeQuery(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
    ): Boolean {
        val preferFullQuery = session.target.appLabel.equals("YouTube", ignoreCase = true) &&
            session.target.contentType.equals("video", ignoreCase = true) &&
            !session.target.title.isNullOrBlank()
        val query = if (preferFullQuery) {
            session.target.effectiveSearchQuery() ?: session.target.primaryAccountQuery()
        } else {
            session.target.primaryAccountQuery() ?: session.target.effectiveSearchQuery()
        } ?: run {
            session.step = Step.SCAN_AND_SCROLL
            return false
        }
        _statusMessage.value = "Searching \"$query\"…"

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
                    session.step = if (preferFullQuery || session.target.primaryAccountQuery() == null) {
                        Step.SCAN_AND_SCROLL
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
        root: AccessibilityNodeInfo,
        session: Session,
    ): Boolean {
        val account = session.target.primaryAccountQuery()
        if (account == null) {
            session.step = Step.SELECT_TAB
            return false
        }
        _statusMessage.value = "Opening account $account…"
        val matchNode = findFirstMatchingNode(root) { node ->
            val isEditable = node.isEditable ||
                node.className?.toString()?.contains("EditText", ignoreCase = true) == true
            if (isEditable) return@findFirstMatchingNode false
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
                session.inTargetAccountSession = true
                session.step = Step.SELECT_TAB
                return true
            }
        }
        session.accountSelectAttempts++
        if (session.accountSelectAttempts >= 4) {
            session.step = Step.SELECT_TAB
        }
        return false
    }

    private fun handleSelectTab(
        root: AccessibilityNodeInfo,
        session: Session,
        isProfileGrid: Boolean,
    ): Boolean {
        val wantedTab = session.currentTabName()
        if (wantedTab == null) {
            session.step = if (isProfileGrid) Step.OPEN_FIRST_ITEM else Step.SCAN_AND_SCROLL
            return false
        }
        _statusMessage.value = "Selecting $wantedTab tab…"

        val tabNode = findFirstMatchingNode(root) { node ->
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName.orEmpty()
            AutoFindMatcher.isTabNodeMatchingName(wantedTab, t, d, id)
        }
        if (tabNode != null) {
            val clicked = try {
                performClickOrParent(tabNode)
            } finally {
                if (tabNode !== root) runCatching { tabNode.recycle() }
            }
            if (clicked) {
                session.tabSelectAttempts = 0
                session.openItemAttempts = 0
                session.tabScrollCount = 0
                session.stuckScrollCount = 0
                session.lastFingerprint = null
                session.step = Step.OPEN_FIRST_ITEM
                return true
            }
        }
        session.tabSelectAttempts++
        if (session.tabSelectAttempts >= 2) {
            // Try advancing to next fallback tab if this one doesn't exist on this account/app.
            if (session.currentTabIndex + 1 < session.tabsToScan.size) {
                session.currentTabIndex++
                session.tabSelectAttempts = 0
            } else {
                session.step = if (isProfileGrid) Step.OPEN_FIRST_ITEM else Step.SCAN_AND_SCROLL
            }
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
        val tabLabel = session.currentTabName() ?: session.target.contentType
        _statusMessage.value = "Opening first item in $tabLabel…"

        val dm = service.resources.displayMetrics
        // 1. Prefer tapping a visible card/row that already matches the target title/caption directly!
        val matchedCard = findBestMatchingContentCard(root, session.target, dm.widthPixels, dm.heightPixels)
        if (matchedCard != null) {
            val clicked = try {
                performClickOrParent(matchedCard)
            } finally {
                if (matchedCard !== root) runCatching { matchedCard.recycle() }
            }
            if (clicked) {
                _statusMessage.value = "Opening matched ${session.target.contentType}…"
                session.step = Step.SCAN_AND_SCROLL
                return true
            }
        }

        val labeledThumb = findFirstMatchingNode(root) { node ->
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName.orEmpty()
            AutoFindMatcher.isGridThumbnailLabel(
                contentType = session.target.contentType,
                text = t,
                desc = d,
                viewId = id,
            )
        }
        if (labeledThumb != null) {
            val clicked = try {
                performClickOrParent(labeledThumb)
            } finally {
                if (labeledThumb !== root) runCatching { labeledThumb.recycle() }
            }
            if (clicked) {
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
                    session.step = Step.SCAN_AND_SCROLL
                    return true
                }
            }
        }

        if (session.openItemAttempts >= 4) {
            if (!isProfileGrid) {
                session.step = Step.SCAN_AND_SCROLL
            } else {
                val dm = service.resources.displayMetrics
                dispatchTap(service, dm.widthPixels * 0.17f, dm.heightPixels * 0.62f)
                session.step = Step.SCAN_AND_SCROLL
                return true
            }
        }
        return false
    }

    private fun handleReturnToProfile(
        service: AccessibilityService,
        session: Session,
        isProfileGrid: Boolean,
    ): Boolean {
        if (isProfileGrid) {
            session.returnBackAttempts = 0
            session.step = Step.SELECT_TAB
            return false
        }
        session.returnBackAttempts++
        if (session.returnBackAttempts > 3) {
            finishWithSummary(
                service,
                session,
                "Auto-find finished scanning${formatBestSummary(session)} — check closest match in Seen.",
            )
            return false
        }
        val nextTab = session.currentTabName() ?: "next tab"
        _statusMessage.value = "Returning to profile to check $nextTab…"
        return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    private fun handleScanAndScroll(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
        texts: List<String>,
        liveEng: EngagementMetrics?,
        isProfileGrid: Boolean,
    ): Boolean {
        val comparison = EngagementMetricsRules.formatComparison(session.target.targetEngagement, liveEng)
        val tabLabel = session.currentTabName() ?: "feed"
        val stepLabel = "$tabLabel ${session.tabScrollCount + 1}/$MAX_SCROLLS_PER_TAB"
        _statusMessage.value = if (comparison.isNotBlank()) "$stepLabel · $comparison" else "$stepLabel…"

        val fingerprint = buildScreenFingerprint(texts, liveEng)
        val stuck = fingerprint.isNotBlank() && fingerprint == session.lastFingerprint
        if (stuck) {
            session.stuckScrollCount++
        } else {
            session.stuckScrollCount = 0
            session.lastFingerprint = fingerprint
        }

        val tabExhausted = session.tabScrollCount >= MAX_SCROLLS_PER_TAB || session.stuckScrollCount >= 3
        val allDone = session.totalScrollCount >= MAX_TOTAL_SCROLLS

        if (allDone || tabExhausted) {
            // Try next profile tab (e.g. Reels -> Posts -> Reposts -> Tagged) if available and inside account.
            if (!allDone && session.inTargetAccountSession && session.currentTabIndex + 1 < session.tabsToScan.size) {
                session.currentTabIndex++
                session.tabScrollCount = 0
                session.stuckScrollCount = 0
                session.lastFingerprint = null
                session.returnBackAttempts = 0
                session.step = if (isProfileGrid) Step.SELECT_TAB else Step.RETURN_TO_PROFILE
                return if (!isProfileGrid) {
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                } else {
                    false
                }
            }

            val summary = formatBestSummary(session)
            val note = if (session.bestScore >= 3.0) {
                "Auto-find finished$summary — see closest match in Seen/Ask."
            } else {
                "Auto-find finished after checking ${session.totalScrollCount} items — exact ${session.target.contentType} not found."
            }
            finishWithSummary(service, session, note)
            return false
        }

        if (isProfileGrid && session.openItemAttempts < 5) {
            session.step = Step.OPEN_FIRST_ITEM
            return handleOpenFirstItem(service, root, session, true, liveEng)
        }

        val dm = service.resources.displayMetrics
        // On YouTube search results / channel lists or any list view showing the target title,
        // click the matching item directly BEFORE scrolling further down!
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
                    _statusMessage.value = "Opening matching ${session.target.contentType} to verify counts…"
                    return true
                }
            }
        }

        // On full-screen vertical Reel / Short / Video feeds, swipe up ONE item at a time so every
        // single video's likes/comments/shares/reposts are read and compared without overshooting.
        val isVerticalReelFeed = session.target.contentType.lowercase() in setOf("reel", "video", "story")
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
            session.tabScrollCount++
            session.totalScrollCount++
            return true
        }
        return false
    }

    private fun formatBestSummary(session: Session): String {
        val parts = mutableListOf<String>()
        if (!session.bestTabName.isNullOrBlank()) parts += "in ${session.bestTabName}"
        if (session.bestMatchedFields.isNotEmpty()) parts += "matched ${session.bestMatchedFields.joinToString(", ")}"
        return if (parts.isEmpty()) "" else " (closest: ${parts.joinToString(" · ")})"
    }

    private fun buildScreenFingerprint(texts: List<String>, liveEng: EngagementMetrics?): String {
        val engPart = "${liveEng?.likes}|${liveEng?.comments}|${liveEng?.shares}|${liveEng?.reposts}"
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
                    if (AutoFindMatcher.isMatchingContentListItem(target, t, d)) {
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

    private fun performClickOrParent(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        var current = runCatching { node.parent }.getOrNull()
        var depth = 0
        while (current != null && depth < 4) {
            val next = runCatching { current.parent }.getOrNull()
            try {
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
                    if (!AutoFindMatcher.isForbiddenTabLabel(desc) && !AutoFindMatcher.isForbiddenTabLabel(text)) {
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

package app.mnemora.capture

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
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
 * Opens the target app (or exact profile URL when known), navigates to Search -> types account/query ->
 * opens matching account/tab -> scrolls and compares live likes/comments/shares/reposts & caption
 * via [AutoFindMatcher], stopping immediately on match, timeout (35s), max scrolls (12), or app switch.
 *
 * Honest limit: third-party apps occasionally change UI IDs or block ACTION_SET_TEXT; when that happens,
 * the query is already copied to the clipboard and Auto-Find exits cleanly with a clear toast.
 */
object AutoFindController {

    private enum class Step {
        OPEN_SEARCH,
        TYPE_QUERY,
        SELECT_ACCOUNT,
        SELECT_TAB,
        SCAN_AND_SCROLL,
    }

    private data class Session(
        val target: AutoFindTarget,
        val expectedPackage: String?,
        var step: Step,
        val startedAtMs: Long,
        var lastActionMs: Long = 0L,
        var scrollCount: Int = 0,
        var searchClickAttempts: Int = 0,
        var typeAttempts: Int = 0,
        var accountSelectAttempts: Int = 0,
        var tabSelectAttempts: Int = 0,
        var bestScore: Double = 0.0,
    )

    private const val TIMEOUT_MS = 35_000L
    private const val LAUNCH_GRACE_MS = 2_800L
    private const val ACTION_PACE_MS = 950L
    private const val MAX_SCROLLS = 12
    private const val MAX_NODES = 220

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var active: Session? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    fun isActive(): Boolean = active != null

    fun start(context: Context, target: AutoFindTarget): Boolean {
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
        val initialStep = if (!target.profileUrl.isNullOrBlank()) Step.SELECT_TAB else Step.OPEN_SEARCH
        val copyText = target.effectiveSearchQuery() ?: query.orEmpty()
        if (copyText.isNotBlank()) {
            IntentLaunchers.copyToClipboard(context, "Mnemora auto-find", copyText, toastMessage = null)
        }

        synchronized(lock) {
            active = Session(
                target = target,
                expectedPackage = target.packageName?.takeIf { it.isNotBlank() && it != "app.mnemora" },
                step = initialStep,
                startedAtMs = nowMs,
                lastActionMs = nowMs,
            )
            _isRunning.value = true
        }

        showToast(context, "Auto-finding exact ${target.contentType} in ${target.appLabel}…")
        if (!target.profileUrl.isNullOrBlank()) {
            IntentLaunchers.openLink(context, target.appLabel, target.profileUrl, target.packageName)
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
            hadActive = active != null
            active = null
            _isRunning.value = false
        }
        if (hadActive && context != null && !reason.isNullOrBlank()) {
            showToast(context, reason)
        }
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
                active = null
                _isRunning.value = false
                showToast(service, "Auto-find stopped (timed out). Query is copied to clipboard.")
                return false
            }
            val expected = session.expectedPackage
            if (expected != null && windowPkg != expected) {
                if (nowMs - session.startedAtMs > LAUNCH_GRACE_MS) {
                    active = null
                    _isRunning.value = false
                    showToast(service, "Auto-find stopped because you left ${session.target.appLabel}.")
                }
                return false
            }
            if (nowMs - session.lastActionMs < ACTION_PACE_MS) {
                return false
            }
            session.lastActionMs = nowMs
        }

        val liveEng = EngagementMetricsRules.extractFromLines(texts + viewIds.values).takeUnless { it.isEmpty() }

        // Always check if the exact target is already visible on screen first!
        val checkScore: AutoFindMatchScore = AutoFindMatcher.scoreCandidate(
            target = session.target,
            visibleTexts = texts,
            liveEngagement = liveEng,
        )
        if (checkScore.score > session.bestScore) {
            session.bestScore = checkScore.score
        }
        if (checkScore.isExactMatch) {
            val matchedSummary = checkScore.matchedFields.joinToString(", ").ifBlank { "details" }
            cancel(service, "Matched exact ${session.target.contentType} ($matchedSummary)!")
            return true
        }

        return when (session.step) {
            Step.OPEN_SEARCH -> handleOpenSearch(service, root, session)
            Step.TYPE_QUERY -> handleTypeQuery(service, root, session)
            Step.SELECT_ACCOUNT -> handleSelectAccount(service, root, session)
            Step.SELECT_TAB -> handleSelectTab(service, root, session)
            Step.SCAN_AND_SCROLL -> handleScanAndScroll(service, root, session, liveEng)
        }
    }

    private fun handleOpenSearch(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
    ): Boolean {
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
            // Fall back straight to scanning current screen if Search control isn't exposed.
            session.step = Step.SCAN_AND_SCROLL
        }
        return false
    }

    private fun handleTypeQuery(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
    ): Boolean {
        val query = session.target.primaryAccountQuery()
            ?: session.target.effectiveSearchQuery()
            ?: run {
                session.step = Step.SCAN_AND_SCROLL
                return false
            }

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
                    session.step = if (session.target.primaryAccountQuery() != null) {
                        Step.SELECT_ACCOUNT
                    } else {
                        Step.SCAN_AND_SCROLL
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
            cancel(
                service,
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
                session.step = Step.SELECT_TAB
                return true
            }
        }
        session.accountSelectAttempts++
        if (session.accountSelectAttempts >= 4) {
            session.step = Step.SCAN_AND_SCROLL
        }
        return false
    }

    private fun handleSelectTab(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
    ): Boolean {
        val wantedTabs = AutoFindMatcher.preferredTabLabels(
            appLabel = session.target.appLabel,
            contentType = session.target.contentType,
        )
        if (wantedTabs.isEmpty()) {
            session.step = Step.SCAN_AND_SCROLL
            return false
        }
        val tabNode = findFirstMatchingNode(root) { node ->
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            wantedTabs.any { wanted ->
                t.equals(wanted, ignoreCase = true) || d.equals(wanted, ignoreCase = true)
            }
        }
        if (tabNode != null) {
            val clicked = try {
                performClickOrParent(tabNode)
            } finally {
                if (tabNode !== root) runCatching { tabNode.recycle() }
            }
            if (clicked) {
                session.step = Step.SCAN_AND_SCROLL
                return true
            }
        }
        session.tabSelectAttempts++
        if (session.tabSelectAttempts >= 3) {
            session.step = Step.SCAN_AND_SCROLL
        }
        return false
    }

    private fun handleScanAndScroll(
        service: AccessibilityService,
        root: AccessibilityNodeInfo,
        session: Session,
        @Suppress("UNUSED_PARAMETER") liveEng: EngagementMetrics?,
    ): Boolean {
        if (session.scrollCount >= MAX_SCROLLS) {
            val note = if (session.bestScore >= 3.0) {
                "Auto-find stopped after $MAX_SCROLLS scrolls — closest match may be just above."
            } else {
                "Auto-find stopped after $MAX_SCROLLS scrolls — exact ${session.target.contentType} not found."
            }
            cancel(service, note)
            return false
        }
        val scrollable = findLargestScrollableNode(root) ?: return false
        val scrolled = try {
            scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        } finally {
            if (scrollable !== root) runCatching { scrollable.recycle() }
        }
        if (scrolled) {
            session.scrollCount++
            return true
        }
        return false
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
                // Recycle remaining queued children before returning.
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

    private fun findLargestScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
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

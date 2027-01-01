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
 * opens matching account -> selects the exact Reels/Shorts/Videos/Posts tab (never Reposts/Tagged) ->
 * opens the first grid thumbnail into the full-screen viewer -> scrolls VERTICALLY and compares live
 * likes/comments/shares/reposts & caption via [AutoFindMatcher], stopping immediately on match,
 * timeout (60s), max scrolls (30), user cancel, or app switch.
 *
 * Uses vertical gesture swipes as a fallback when a feed/viewer exposes a horizontal pager or ignores
 * ACTION_SCROLL_FORWARD.
 */
object AutoFindController {

    private enum class Step {
        OPEN_SEARCH,
        TYPE_QUERY,
        SELECT_ACCOUNT,
        SELECT_TAB,
        OPEN_FIRST_ITEM,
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
        var openItemAttempts: Int = 0,
        var inTargetAccountSession: Boolean = false,
        var lastFingerprint: String? = null,
        var stuckScrollCount: Int = 0,
        var bestScore: Double = 0.0,
        var bestMatchedFields: List<String> = emptyList(),
    )

    private const val TIMEOUT_MS = 60_000L
    private const val LAUNCH_GRACE_MS = 3_200L
    private const val ACTION_PACE_MS = 850L
    private const val MAX_SCROLLS = 30
    private const val MAX_NODES = 260

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var active: Session? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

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
        val hasProfileUrl = !target.profileUrl.isNullOrBlank()
        val initialStep = if (hasProfileUrl) Step.SELECT_TAB else Step.OPEN_SEARCH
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
                inTargetAccountSession = hasProfileUrl,
            )
            _isRunning.value = true
            _statusMessage.value = "Opening ${target.appLabel} to find exact ${target.contentType}…"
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
            hadActive = active != null
            active = null
            _isRunning.value = false
            _statusMessage.value = null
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
                val summary = formatBestSummary(session)
                active = null
                _isRunning.value = false
                _statusMessage.value = null
                showToast(
                    service,
                    "Auto-find timed out$summary. Query is copied to clipboard.",
                )
                return false
            }
            val expected = session.expectedPackage
            if (expected != null && windowPkg != expected) {
                if (nowMs - session.startedAtMs > LAUNCH_GRACE_MS) {
                    active = null
                    _isRunning.value = false
                    _statusMessage.value = null
                    showToast(service, "Auto-find stopped because you left ${session.target.appLabel}.")
                }
                return false
            }
            if (nowMs - session.lastActionMs < ACTION_PACE_MS) {
                return false
            }
            session.lastActionMs = nowMs
        }

        val liveEng = EngagementMetricsRules
            .extractFromLinesAndViewIds(texts, viewIds)
            .takeUnless { it.isEmpty() }
        val isProfileGrid = AutoFindMatcher.isProfileGridScreen(texts, viewIds)

        // Check if we've confirmed the target account on screen.
        val checkScore: AutoFindMatchScore = AutoFindMatcher.scoreCandidate(
            target = session.target,
            visibleTexts = texts,
            liveEngagement = liveEng,
            allowEngagementOnlyInAccount = session.inTargetAccountSession,
        )
        if ("account" in checkScore.matchedFields) {
            session.inTargetAccountSession = true
        }
        if (checkScore.score > session.bestScore) {
            session.bestScore = checkScore.score
            session.bestMatchedFields = checkScore.matchedFields
        }

        // Only declare an exact match when not sitting on a profile grid overview.
        if (checkScore.isExactMatch && !isProfileGrid) {
            val matchedSummary = checkScore.matchedFields.joinToString(", ").ifBlank { "details" }
            cancel(service, "Matched exact ${session.target.contentType} ($matchedSummary)!")
            return true
        }

        return when (session.step) {
            Step.OPEN_SEARCH -> handleOpenSearch(root, session)
            Step.TYPE_QUERY -> handleTypeQuery(service, root, session)
            Step.SELECT_ACCOUNT -> handleSelectAccount(root, session)
            Step.SELECT_TAB -> handleSelectTab(root, session, isProfileGrid)
            Step.OPEN_FIRST_ITEM -> handleOpenFirstItem(service, root, session, isProfileGrid, liveEng)
            Step.SCAN_AND_SCROLL -> handleScanAndScroll(service, root, session, texts, liveEng, isProfileGrid)
        }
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
        val query = session.target.primaryAccountQuery()
            ?: session.target.effectiveSearchQuery()
            ?: run {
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
        val wantedTabs = AutoFindMatcher.preferredTabLabels(
            appLabel = session.target.appLabel,
            contentType = session.target.contentType,
        )
        if (wantedTabs.isEmpty()) {
            session.step = if (isProfileGrid) Step.OPEN_FIRST_ITEM else Step.SCAN_AND_SCROLL
            return false
        }
        _statusMessage.value = "Selecting ${wantedTabs.first()} tab…"

        val tabNode = findFirstMatchingNode(root) { node ->
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
            val id = node.viewIdResourceName.orEmpty()
            AutoFindMatcher.isPreferredTabNode(
                appLabel = session.target.appLabel,
                contentType = session.target.contentType,
                text = t,
                desc = d,
                viewId = id,
            )
        }
        if (tabNode != null) {
            val clicked = try {
                performClickOrParent(tabNode)
            } finally {
                if (tabNode !== root) runCatching { tabNode.recycle() }
            }
            if (clicked) {
                session.step = Step.OPEN_FIRST_ITEM
                return true
            }
        }
        session.tabSelectAttempts++
        if (session.tabSelectAttempts >= 3) {
            session.step = if (isProfileGrid) Step.OPEN_FIRST_ITEM else Step.SCAN_AND_SCROLL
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
        // Already inside a full-screen Reel / Short / Post viewer!
        if (!isProfileGrid && liveEng != null && !liveEng.isEmpty()) {
            session.step = Step.SCAN_AND_SCROLL
            return false
        }
        _statusMessage.value = "Opening ${session.target.contentType} feed…"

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

        // Geometric fallback: pick the top-left 3-column grid thumbnail below the profile header/tabs.
        session.openItemAttempts++
        if (session.openItemAttempts >= 2) {
            val dm = service.resources.displayMetrics
            val thumb = findFirstGridThumbnailByGeometry(root, dm.widthPixels, dm.heightPixels)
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
                // Tap the center-left first row thumbnail coordinate as a last resort so we don't swipe tabs.
                val dm = service.resources.displayMetrics
                val tapX = dm.widthPixels * 0.17f
                val tapY = dm.heightPixels * 0.62f
                dispatchTap(service, tapX, tapY)
                session.step = Step.SCAN_AND_SCROLL
                return true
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
    ): Boolean {
        if (session.scrollCount >= MAX_SCROLLS) {
            val summary = formatBestSummary(session)
            val note = if (session.bestScore >= 3.0) {
                "Auto-find stopped after $MAX_SCROLLS scrolls$summary — closest match may be nearby."
            } else {
                "Auto-find stopped after $MAX_SCROLLS scrolls — exact ${session.target.contentType} not found."
            }
            cancel(service, note)
            return false
        }

        // If we accidentally landed back on a profile grid (e.g. Reposts/Tagged), try opening the grid item
        // instead of scrolling horizontally across profile tabs.
        if (isProfileGrid && session.openItemAttempts < 5) {
            session.step = Step.OPEN_FIRST_ITEM
            return handleOpenFirstItem(service, root, session, true, liveEng)
        }

        val engText = liveEng?.formatSummary()?.takeIf { it.isNotBlank() }
        val stepLabel = "Scanning ${session.scrollCount + 1}/$MAX_SCROLLS"
        _statusMessage.value = if (engText != null) "$stepLabel · $engText" else "$stepLabel…"

        val fingerprint = buildScreenFingerprint(texts, liveEng)
        val stuck = fingerprint.isNotBlank() && fingerprint == session.lastFingerprint
        if (stuck) {
            session.stuckScrollCount++
        } else {
            session.stuckScrollCount = 0
            session.lastFingerprint = fingerprint
        }

        // If a vertical container is clearly non-horizontal, prefer ACTION_SCROLL_FORWARD first.
        // Whenever stuck or on a profile pager/view without a clear vertical scroller, dispatch a real vertical swipe-up gesture.
        var scrolled = false
        if (!stuck && !isProfileGrid) {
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
            val dm = service.resources.displayMetrics
            scrolled = dispatchVerticalSwipeUp(service, dm.widthPixels, dm.heightPixels)
        }

        if (scrolled) {
            session.scrollCount++
            return true
        }
        return false
    }

    private fun formatBestSummary(session: Session): String {
        if (session.bestMatchedFields.isEmpty()) return ""
        return " (closest matched: ${session.bestMatchedFields.joinToString(", ")})"
    }

    private fun buildScreenFingerprint(texts: List<String>, liveEng: EngagementMetrics?): String {
        val engPart = "${liveEng?.likes}|${liveEng?.comments}|${liveEng?.shares}|${liveEng?.reposts}"
        val textPart = texts.take(12).joinToString("|").take(180)
        return "$engPart::$textPart"
    }

    private fun dispatchVerticalSwipeUp(
        service: AccessibilityService,
        screenW: Int,
        screenH: Int,
    ): Boolean = runCatching {
        val x = screenW * 0.5f
        val startY = screenH * 0.78f
        val endY = screenH * 0.22f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 320L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        service.dispatchGesture(gesture, null, null)
    }.getOrDefault(false)

    private fun dispatchTap(
        service: AccessibilityService,
        x: Float,
        y: Float,
    ): Boolean = runCatching {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 80L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        service.dispatchGesture(gesture, null, null)
    }.getOrDefault(false)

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
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        queue.addLast(root to true)
        var visited = 0
        var best: AccessibilityNodeInfo? = null
        var bestIsRoot = false
        var bestScore = Int.MAX_VALUE
        val rect = Rect()
        val minW = (screenW * 0.16f).toInt()
        val maxW = (screenW * 0.52f).toInt()
        val minY = (screenH * 0.30f).toInt()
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
                        // Prefer top-left grid item (lowest row, then leftmost column).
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

    /**
     * Picks the largest likely VERTICAL scrollable container while explicitly rejecting
     * HorizontalScrollView, TabLayout, and ViewPager profile tab switchers.
     */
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

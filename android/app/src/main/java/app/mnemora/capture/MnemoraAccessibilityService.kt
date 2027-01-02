package app.mnemora.capture

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Spanned
import android.text.style.URLSpan
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.ScreenItemRecord
import app.mnemora.domain.ScreenItemRules
import java.time.ZoneId
import java.util.UUID

/**
 * AccessibilityService with v4 privacy & timing fixes:
 * - Waits until first-run excluded-apps selection is complete before recording anything.
 * - Ends open app sessions and items immediately on screen off (ACTION_SCREEN_OFF) and lock.
 * - Ends the active screen item on EVERY app change, including switches to excluded apps,
 *   Mnemora itself, and screens with nothing readable.
 * - Reads the active window's own package name, validates it against the event package and
 *   exclusions, and skips mismatches.
 * - Traverses up to 450 nodes per pass with media/content areas prioritized first and measures
 *   per-pass cost in milliseconds and node count.
 */
class MnemoraAccessibilityService : AccessibilityService() {

    private lateinit var store: AppSwitchStore
    private lateinit var mediaImporter: UsageAndMediaImporter

    private var activeItem: ScreenItemRecord? = null
    private var activeSignature: String? = null
    private var lastRecordedPackage: String? = null
    private var lastContentInspectMs: Long = 0L
    private var lastScreenshotMs: Long = 0L
    private var lastMediaRefreshMs: Long = 0L
    private var lastUsageSyncMs: Long = 0L
    private val lastActivityClassByPkg = mutableMapOf<String, String>()
    private var receiverRegistered: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenshotExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "mnemora-screenshot-worker").apply { isDaemon = true }
    }
    private var pendingScreenshotRunnable: Runnable? = null

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val nowMs = System.currentTimeMillis()
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    lastRecordedPackage = null
                    closeActiveItem(nowMs)
                    if (::store.isInitialized) {
                        store.closeOpenAppSession(nowMs)
                    }
                }
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    if (::store.isInitialized && ::mediaImporter.isInitialized &&
                        store.isFirstRunExclusionsCompleted() && !store.isPaused() &&
                        nowMs - lastUsageSyncMs >= USAGE_SYNC_INTERVAL_MS
                    ) {
                        lastUsageSyncMs = nowMs
                        Thread {
                            runCatching {
                                mediaImporter.syncRecentUsageSwitches(store, hoursBack = 2)
                            }
                        }.apply { isDaemon = true; name = "mnemora-usage-catchup" }.start()
                    }
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = AppSwitchStore.get(this)
        mediaImporter = UsageAndMediaImporter(this)
        store.setAccessibilityConnected(true)
        registerScreenReceiver()
        if (store.isFirstRunExclusionsCompleted()) {
            Thread {
                runCatching {
                    mediaImporter.syncRecentUsageSwitches(store, hoursBack = 24)
                    mediaImporter.syncRecentCreatedMediaFiles(store, lookbackHours = 24)
                }
            }.apply { isDaemon = true; name = "mnemora-acc-sync" }.start()
        }
        CaptureKeepAliveService.ensureRunning(this)
    }

    private fun registerScreenReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(screenStateReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    private fun unregisterScreenReceiver() {
        if (!receiverRegistered) return
        runCatching { unregisterReceiver(screenStateReceiver) }
        receiverRegistered = false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val ev = event ?: return
        if (!::store.isInitialized) {
            store = AppSwitchStore.get(this)
            mediaImporter = UsageAndMediaImporter(this)
        }

        // Do not start any capture until the user completes the first-run excluded-apps choice.
        if (!store.isFirstRunExclusionsCompleted()) return
        if (store.isPaused()) return

        val nowMs = System.currentTimeMillis()
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (keyguard?.isKeyguardLocked == true) {
            closeActiveItem(nowMs)
            store.closeOpenAppSession(nowMs)
            return
        }

        val eventPkg = ev.packageName?.toString() ?: return
        val keyboardPkg = PermissionHelpers.activeKeyboardPackage(this)
        val userExcluded = store.getUserExcludedPackages()

        // Close the current item on EVERY app change (including excluded apps & Mnemora itself).
        val packageChanged = eventPkg != lastRecordedPackage
        if ((ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || packageChanged) &&
            ScreenItemRules.shouldCloseActiveItemOnAppChange(activeItem?.packageName, eventPkg, keyboardPkg)
        ) {
            closeActiveItem(nowMs)
        }

        if (eventPkg == packageName) {
            if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || packageChanged) {
                lastRecordedPackage = eventPkg
                store.closeOpenAppSession(nowMs)
            }
            return
        }
        if (eventPkg == "com.android.systemui") return
        if (keyboardPkg != null && eventPkg == keyboardPkg) return

        if (AppAdapterRegistry.isExcludedPackage(eventPkg, userExcluded)) {
            if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || packageChanged) {
                lastRecordedPackage = eventPkg
                closeActiveItem(nowMs)
                store.closeOpenAppSession(nowMs)
            }
            return
        }

        if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || packageChanged) {
            if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                val cls = ev.className?.toString()?.trim().orEmpty()
                val looksLikeActivity = cls.contains('.') &&
                    !cls.startsWith("android.widget.") &&
                    !cls.startsWith("android.view.") &&
                    !cls.startsWith("androidx.recyclerview.")
                if (looksLikeActivity) {
                    lastActivityClassByPkg[eventPkg] = cls
                }
            }
            lastRecordedPackage = eventPkg
            val recorded = store.recordAppSwitch(
                packageName = eventPkg,
                startTimeMs = nowMs,
                sourceOrigin = "accessibility",
            )
            if (recorded) {
                CaptureKeepAliveService.refresh(this)
            }
        }

        // Ultra-fast throttling so millisecond-brief app opens, reels, stories, and swipes are caught.
        val autoFindOn = AutoFindController.isActive()
        val minThrottleMs = if (autoFindOn) AUTO_FIND_THROTTLE_MS else CONTENT_THROTTLE_MS
        if (!packageChanged &&
            ev.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            ev.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED &&
            nowMs - lastContentInspectMs < minThrottleMs
        ) {
            return
        }
        lastContentInspectMs = nowMs

        val root = rootInActiveWindow
        if (root == null) {
            if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                store.recordCaptureMiss(
                    packageName = eventPkg,
                    className = ev.className?.toString().orEmpty().ifBlank { "null_root" },
                    nowMs = nowMs,
                )
            }
            return
        }
        val passStartNs = System.nanoTime()
        var inspectedCount = 0
        try {
            val windowPkg = root.packageName?.toString()
            val allowed = ScreenItemRules.shouldInspectWindow(
                eventPackage = eventPkg,
                windowPackage = windowPkg,
                ownPackage = packageName,
                keyboardPackage = keyboardPkg,
                isExcluded = { pkg -> AppAdapterRegistry.isExcludedPackage(pkg, userExcluded) },
            )
            if (!allowed || windowPkg == null) {
                if (ScreenItemRules.shouldCloseActiveItemOnAppChange(activeItem?.packageName, windowPkg, keyboardPkg)) {
                    closeActiveItem(nowMs)
                }
                if (windowPkg != null && AppAdapterRegistry.isExcludedPackage(windowPkg, userExcluded)) {
                    store.closeOpenAppSession(nowMs)
                }
                return
            }

            val texts = mutableListOf<String>()
            val viewIds = mutableMapOf<String, String>()
            val mediaBounds = mutableListOf<Rect>()
            val nodeBudget = if (autoFindOn) AUTO_FIND_MAX_NODES else MAX_NODES_PER_PASS
            inspectedCount = collectSafeNodesPrioritized(root, texts, viewIds, mediaBounds, nodeBudget)

            val elapsedMs = (System.nanoTime() - passStartNs) / 1_000_000L
            store.recordInspectionCost(inspectedCount, elapsedMs)

            // Skip creating ScreenItem cards for home-screen launchers or ephemeral OEM overlays.
            if (AppAdapterRegistry.isNoisyScreenItemPackage(windowPkg)) {
                if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    closeActiveItem(nowMs)
                }
                return
            }

            // Log every non-excluded pass that returns zero usable nodes so missed screens can be measured.
            if (inspectedCount == 0 || (texts.isEmpty() && viewIds.isEmpty())) {
                val missClass = ev.className?.toString()?.takeIf { it.isNotBlank() }
                    ?: root.className?.toString()?.takeIf { it.isNotBlank() }
                    ?: "unknown"
                store.recordCaptureMiss(
                    packageName = windowPkg,
                    className = missClass,
                    nowMs = nowMs,
                )
            }

            if (AutoFindController.isActive()) {
                val acted = AutoFindController.onAccessibilityPass(
                    service = this,
                    root = root,
                    windowPkg = windowPkg,
                    texts = texts,
                    viewIds = viewIds,
                )
                if (acted) return
            }

            val adapter = AppAdapterRegistry.forPackage(windowPkg)
            val resolvedAppLabel = if (AppAdapterRegistry.hasCuratedAdapter(windowPkg)) {
                adapter.appLabel
            } else {
                store.resolveAppLabel(windowPkg)
            }
            if (store.isCaptureCheckArmed()) {
                val report = org.json.JSONObject().apply {
                    put("eventPkg", eventPkg)
                    put("windowPkg", windowPkg)
                    put("appLabel", resolvedAppLabel)
                    put("nodesVisited", inspectedCount)
                    put("elapsedMs", elapsedMs)
                    put("mediaBoundsCount", mediaBounds.size)
                    put("capturedAtMs", nowMs)
                    put("viewIds", org.json.JSONArray(viewIds.keys.take(35)))
                    put("texts", org.json.JSONArray(texts.take(35)))
                }.toString()
                store.saveCaptureCheckReport(report)
            }
            val activeActivityClass = lastActivityClassByPkg[windowPkg]
            val orderedLines = if (adapter.appLabel in ENGAGEMENT_ORDERED_APPS) {
                val dm = resources.displayMetrics
                collectEngagementOrderedLines(root, dm.widthPixels, dm.heightPixels, MAX_NODES_PER_PASS)
            } else {
                emptyList()
            }
            var extracted = adapter.extract(texts, viewIds, activeActivityClass)
            // For reel/short/video/post apps, compute engagement using visual DFS node order so
            // sibling label+count pairs (e.g. ["Views", "1.5 lakh"], ["Like", "12.5K"]) are never scrambled.
            if (orderedLines.isNotEmpty()) {
                val orderedEng = app.mnemora.domain.EngagementMetricsRules
                    .extractFromLinesAndViewIds(orderedLines, viewIds, orderedLines)
                    .takeUnless { it.isEmpty() }
                if (orderedEng != null) {
                    val merged = orderedEng.mergeWith(extracted.engagement)
                    extracted = extracted.copy(engagement = merged)
                }
            }
            val capturedPostedDate = app.mnemora.domain.ExactFindPipeline.extractPostedDateText(
                if (orderedLines.isNotEmpty()) orderedLines else texts,
            )
            if (!AppAdapterRegistry.hasCuratedAdapter(windowPkg) &&
                resolvedAppLabel.isNotBlank() &&
                resolvedAppLabel != windowPkg &&
                extracted.appLabel == adapter.appLabel
            ) {
                extracted = extracted.copy(appLabel = resolvedAppLabel)
            }
            if (extracted.isIncognito) {
                closeActiveItem(nowMs)
                return
            }
            if (extracted.appLabel.isNotBlank() &&
                extracted.appLabel != adapter.appLabel &&
                (app.mnemora.domain.GoogleAppNameResolver.isGenericOrBrowserPackage(windowPkg) ||
                    !AppAdapterRegistry.hasCuratedAdapter(windowPkg))
            ) {
                store.updateActiveSwitchLabel(windowPkg, extracted.appLabel)
            }

            // Enrich video/audio apps with active MediaSession metadata without spamming binder IPC on every scroll.
            val wantsMediaSession = windowPkg == "com.google.android.youtube" ||
                windowPkg == "com.spotify.music" ||
                extracted.contentType == "video" ||
                extracted.contentType == "reel"
            val mediaSnap = if (wantsMediaSession) {
                if (nowMs - lastMediaRefreshMs >= MEDIA_REFRESH_THROTTLE_MS) {
                    lastMediaRefreshMs = nowMs
                    MnemoraMediaListenerService.refreshActiveSessions(this)
                }
                MnemoraMediaListenerService.latestForPackage(windowPkg)
            } else {
                null
            }
            if (mediaSnap != null && (
                    windowPkg == "com.google.android.youtube" ||
                        windowPkg == "com.spotify.music" ||
                        extracted.contentType == "video" ||
                        extracted.contentType == "reel"
                    )
            ) {
                extracted = extracted.copy(
                    title = mediaSnap.title ?: extracted.title,
                    accountOrChat = mediaSnap.channelOrArtist ?: extracted.accountOrChat,
                )
            }

            // Attempt MediaStore match for Gallery / Google Photos.
            var matchedFileName: String? = null
            var matchedFolder: String? = extracted.folder
            if (extracted.contentType == "photo" &&
                (adapter.appLabel == "Gallery" || adapter.appLabel == "Google Photos")
            ) {
                val match = mediaImporter.matchMediaByHint(extracted.title)
                if (match != null) {
                    matchedFileName = match.displayName
                    matchedFolder = match.relativePath
                }
            }

            val hasMeaningfulData = !extracted.title.isNullOrBlank() ||
                !extracted.caption.isNullOrBlank() ||
                !extracted.accountOrChat.isNullOrBlank() ||
                !extracted.urlOrDeepLink.isNullOrBlank() ||
                !extracted.searchQuery.isNullOrBlank() ||
                (extracted.engagement != null && !extracted.engagement.isEmpty()) ||
                matchedFileName != null

            if (!hasMeaningfulData) {
                // Close any previous item when landing on a screen with nothing readable.
                if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || activeItem?.packageName != windowPkg) {
                    closeActiveItem(nowMs)
                }
                return
            }

            val signature = ScreenItemRules.buildItemSignature(
                appLabel = extracted.appLabel,
                title = extracted.title ?: matchedFileName,
                account = extracted.accountOrChat,
                caption = extracted.caption,
                url = extracted.urlOrDeepLink,
                searchWords = extracted.searchQuery,
            )

            val prev = activeItem
            if (!ScreenItemRules.isNewItem(prev?.packageName, activeSignature, windowPkg, signature)) {
                // Same item still visible: refresh playback position or newly visible engagement metrics.
                if (prev != null) {
                    val posChanged = mediaSnap?.positionMs != null && mediaSnap.positionMs != prev.mediaPositionMs
                    val mergedEng = if (extracted.engagement != null) {
                        prev.engagement?.mergeWith(extracted.engagement) ?: extracted.engagement
                    } else {
                        prev.engagement
                    }
                    val engChanged = mergedEng != prev.engagement
                    val dateChanged = prev.postedDateText.isNullOrBlank() && !capturedPostedDate.isNullOrBlank()
                    val newUrl = extracted.urlOrDeepLink
                    val betterUrl = !newUrl.isNullOrBlank() &&
                        app.mnemora.domain.BrowserAndLinkRules.isSafeWebUrl(newUrl) &&
                        (prev.urlOrDeepLink.isNullOrBlank() ||
                            prev.linkOrigin in setOf(null, "not_captured", "chrome_bar_partial") ||
                            (app.mnemora.domain.BrowserAndLinkRules.isDirectContentUrl(newUrl) &&
                                !app.mnemora.domain.BrowserAndLinkRules.isDirectContentUrl(prev.urlOrDeepLink)))
                    val betterLabel = extracted.appLabel.isNotBlank() &&
                        extracted.appLabel != prev.appLabel &&
                        (prev.appLabel in setOf("Chrome", "Google", "Google Go", "Google Drive", "Brave", "Firefox", "Edge", "Samsung Internet", "Opera", "DuckDuckGo") ||
                            prev.appLabel.equals(prev.packageName.substringAfterLast('.'), ignoreCase = true))
                    if (posChanged || engChanged || dateChanged || betterUrl || betterLabel) {
                        val updated = prev.copy(
                            appLabel = if (betterLabel) extracted.appLabel else prev.appLabel,
                            urlOrDeepLink = if (betterUrl) newUrl else prev.urlOrDeepLink,
                            linkOrigin = if (betterUrl) extracted.linkOrigin else prev.linkOrigin,
                            mediaDurationMs = mediaSnap?.durationMs ?: prev.mediaDurationMs,
                            mediaPositionMs = mediaSnap?.positionMs ?: prev.mediaPositionMs,
                            engagement = mergedEng,
                            postedDateText = prev.postedDateText ?: capturedPostedDate,
                        )
                        activeItem = updated
                        store.upsertScreenItem(updated)
                    }
                }
                return
            }

            // Close previous item and mark "skimmed" if displayed < 3 s.
            closeActiveItem(nowMs)

            val newItem = ScreenItemRecord(
                id = "item-${nowMs}-${UUID.randomUUID().toString().take(8)}",
                eventKind = "screen_item",
                contentType = extracted.contentType,
                packageName = windowPkg,
                appLabel = extracted.appLabel,
                title = extracted.title ?: matchedFileName,
                caption = extracted.caption,
                accountOrChannel = extracted.accountOrChat,
                folder = matchedFolder,
                fileName = matchedFileName,
                urlOrDeepLink = extracted.urlOrDeepLink,
                linkOrigin = extracted.linkOrigin,
                searchWords = extracted.searchQuery,
                startTimeMs = nowMs,
                endTimeMs = null,
                timezoneId = ZoneId.systemDefault().id,
                sourceOrigin = if (mediaSnap != null && windowPkg == "com.google.android.youtube") "media_session" else "accessibility",
                uniqueImageId = null,
                encryptedSnapshotPath = null,
                mediaDurationMs = mediaSnap?.durationMs,
                mediaPositionMs = mediaSnap?.positionMs,
                skimmed = false,
                uncertain = extracted.uncertain,
                engagement = extracted.engagement,
                postedDateText = capturedPostedDate,
            )

            activeItem = newItem
            activeSignature = signature
            store.upsertScreenItem(newItem)

            // Capture a settled, window-verified screenshot for the new item.
            // Delay briefly so transition animations finish and verify both itemId and window package
            // match before AND after takeScreenshot so old app frames are never stamped on new items.
            if (nowMs - lastScreenshotMs >= SCREENSHOT_THROTTLE_MS) {
                lastScreenshotMs = nowMs
                val bestCrop = mediaBounds.maxByOrNull { it.width() * it.height() }
                scheduleEncryptedScreenshot(newItem.id, windowPkg, bestCrop)
            }
        } finally {
            root.recycle()
        }
    }

    private fun closeActiveItem(endTimeMs: Long) {
        cancelPendingScreenshot()
        val current = activeItem ?: return
        val closed = current.copy(
            endTimeMs = endTimeMs.coerceAtLeast(current.startTimeMs),
            skimmed = ScreenItemRules.isSkimmed(current.startTimeMs, endTimeMs),
        )
        store.upsertScreenItem(closed)
        activeItem = null
        activeSignature = null
    }

    private fun cancelPendingScreenshot() {
        pendingScreenshotRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingScreenshotRunnable = null
    }

    private fun scheduleEncryptedScreenshot(itemId: String, expectedPackage: String, cropBounds: Rect?) {
        cancelPendingScreenshot()
        val runnable = Runnable {
            pendingScreenshotRunnable = null
            if (!::store.isInitialized || store.isPaused()) return@Runnable
            if (activeItem?.id != itemId) return@Runnable
            val currentRoot = rootInActiveWindow
            val currentPkg = try {
                currentRoot?.packageName?.toString()
            } finally {
                currentRoot?.recycle()
            }
            if (currentPkg != expectedPackage) return@Runnable
            captureEncryptedScreenshot(itemId, expectedPackage, cropBounds)
        }
        pendingScreenshotRunnable = runnable
        mainHandler.postDelayed(runnable, SCREENSHOT_SETTLE_DELAY_MS)
    }

    private fun captureEncryptedScreenshot(itemId: String, expectedPackage: String, cropBounds: Rect?) {
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        var hwBitmap: Bitmap? = null
                        try {
                            // Final timing check: never attach a delayed frame after the user left this item.
                            if (activeItem?.id != itemId || activeItem?.packageName != expectedPackage) return
                            hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                            val softwareCopy = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            if (softwareCopy != null) {
                                store.attachEncryptedScreenshot(
                                    itemId = itemId,
                                    softwareBitmap = softwareCopy,
                                    cropBounds = cropBounds,
                                    capturedAtMs = System.currentTimeMillis(),
                                )
                            }
                        } catch (_: Throwable) {
                            // Never crash capture loop on transient GPU buffer errors.
                        } finally {
                            hwBitmap?.recycle()
                            buffer.close()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        // FLAG_SECURE (ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) is respected and never bypassed.
                    }
                },
            )
        }
    }

    /**
     * Priority-ordered traversal that visits media players, large containers, and labeled nodes
     * before small UI chrome within [maxNodes]. Never recycles [root].
     */
    private fun collectSafeNodesPrioritized(
        root: AccessibilityNodeInfo,
        texts: MutableList<String>,
        viewIds: MutableMap<String, String>,
        mediaBounds: MutableList<Rect>,
        maxNodes: Int,
    ): Int {
        data class Entry(
            val node: AccessibilityNodeInfo,
            val isRoot: Boolean,
            val className: String,
            val widthPx: Int,
            val heightPx: Int,
            val leftPx: Int,
            val topPx: Int,
            val rightPx: Int,
            val bottomPx: Int,
            val text: String?,
            val desc: String?,
            val viewId: String?,
        )
        val scratchRect = Rect()
        root.getBoundsInScreen(scratchRect)
        val queue = ArrayDeque<Entry>()
        queue.addFirst(
            Entry(
                node = root,
                isRoot = true,
                className = root.className?.toString().orEmpty(),
                widthPx = scratchRect.width(),
                heightPx = scratchRect.height(),
                leftPx = scratchRect.left,
                topPx = scratchRect.top,
                rightPx = scratchRect.right,
                bottomPx = scratchRect.bottom,
                text = root.text?.toString()?.trim(),
                desc = root.contentDescription?.toString()?.trim(),
                viewId = root.viewIdResourceName,
            ),
        )
        var visited = 0

        while (queue.isNotEmpty() && visited < maxNodes) {
            val current = queue.removeFirst()
            val node = current.node
            try {
                if (current.isRoot && node.isPassword) continue // Never inspect password fields
                visited++

                val className = current.className
                if (current.widthPx >= 240 && current.heightPx >= 200 && (
                        className.contains("ImageView", ignoreCase = true) ||
                            className.contains("VideoView", ignoreCase = true) ||
                            className.contains("TextureView", ignoreCase = true) ||
                            className.contains("SurfaceView", ignoreCase = true)
                        )
                ) {
                    mediaBounds.add(Rect(current.leftPx, current.topPx, current.rightPx, current.bottomPx))
                }

                val nodeId = current.viewId
                val isChatMessageId = nodeId != null && (
                    nodeId.contains("message_text", ignoreCase = true) ||
                        nodeId.contains("single_msg_tv", ignoreCase = true) ||
                        nodeId.contains("conversations_row_message", ignoreCase = true)
                    )
                val text = current.text
                if (!text.isNullOrEmpty()) {
                    texts.add(text)
                    if (nodeId != null) {
                        if (isChatMessageId || !viewIds.containsKey(nodeId)) {
                            viewIds[nodeId] = text
                        }
                    }
                }
                val desc = current.desc
                if (!desc.isNullOrEmpty() && desc.length in 2..300 && desc != text) {
                    texts.add(desc)
                    if (nodeId != null) {
                        if (text.isNullOrEmpty() && (isChatMessageId || !viewIds.containsKey(nodeId))) {
                            viewIds[nodeId] = desc
                        } else if (!viewIds.containsKey("$nodeId#desc")) {
                            viewIds["$nodeId#desc"] = desc
                        }
                    }
                }
                val stateDesc = runCatching { node.stateDescription?.toString()?.trim() }.getOrNull()
                if (!stateDesc.isNullOrEmpty() && stateDesc.length in 2..120 && stateDesc != text && stateDesc != desc) {
                    texts.add(stateDesc)
                    if (nodeId != null && !viewIds.containsKey("$nodeId#state")) {
                        viewIds["$nodeId#state"] = stateDesc
                    }
                }
                // Legitimate URL extraction from accessibility-exposed URLSpans and hint text (no hidden UI automation).
                val rawSpanned = node.text
                if (rawSpanned is Spanned) {
                    val spans = rawSpanned.getSpans(0, rawSpanned.length, URLSpan::class.java)
                    for (span in spans) {
                        val spanUrl = span.url?.trim().orEmpty()
                        if (spanUrl.startsWith("https://", true) || spanUrl.startsWith("http://", true)) {
                            texts.add(spanUrl)
                            if (!viewIds.containsKey("mnemora_span_url")) {
                                viewIds["mnemora_span_url"] = spanUrl
                            }
                        }
                    }
                }
                val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    node.hintText?.toString()?.trim()
                } else null
                if (!hint.isNullOrEmpty() && (hint.startsWith("http://", true) || hint.startsWith("https://", true))) {
                    texts.add(hint)
                    if (nodeId != null && !viewIds.containsKey("$nodeId#hint")) {
                        viewIds["$nodeId#hint"] = hint
                    }
                }

                val childCount = node.childCount
                for (i in 0 until childCount) {
                    if (queue.size + visited >= maxNodes * 2) break
                    val child = node.getChild(i) ?: continue
                    if (child.isPassword) {
                        child.recycle()
                        continue
                    }
                    child.getBoundsInScreen(scratchRect)
                    val cClass = child.className?.toString().orEmpty()
                    val cText = child.text?.toString()?.trim()
                    val cDesc = child.contentDescription?.toString()?.trim()
                    val cId = child.viewIdResourceName
                    val score = ScreenItemRules.nodePriorityScore(
                        className = cClass,
                        widthPx = scratchRect.width(),
                        heightPx = scratchRect.height(),
                        hasText = !cText.isNullOrBlank(),
                        hasViewId = !cId.isNullOrBlank(),
                        hasContentDesc = !cDesc.isNullOrBlank(),
                    )
                    val entry = Entry(
                        node = child,
                        isRoot = false,
                        className = cClass,
                        widthPx = scratchRect.width(),
                        heightPx = scratchRect.height(),
                        leftPx = scratchRect.left,
                        topPx = scratchRect.top,
                        rightPx = scratchRect.right,
                        bottomPx = scratchRect.bottom,
                        text = cText,
                        desc = cDesc,
                        viewId = cId,
                    )
                    if (score >= 60) {
                        queue.addFirst(entry)
                    } else {
                        queue.addLast(entry)
                    }
                }
            } finally {
                if (!current.isRoot) {
                    node.recycle()
                }
            }
        }

        // Recycle any leftover queued children when maxNodes cap is reached.
        while (queue.isNotEmpty()) {
            val remaining = queue.removeFirst()
            if (!remaining.isRoot) remaining.node.recycle()
        }
        return visited
    }

    override fun onInterrupt() {
        val nowMs = System.currentTimeMillis()
        closeActiveItem(nowMs)
        if (::store.isInitialized) {
            store.closeOpenAppSession(nowMs)
            store.setAccessibilityConnected(false)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        val nowMs = System.currentTimeMillis()
        closeActiveItem(nowMs)
        unregisterScreenReceiver()
        if (::store.isInitialized) {
            store.closeOpenAppSession(nowMs)
            store.setAccessibilityConnected(false)
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        val nowMs = System.currentTimeMillis()
        closeActiveItem(nowMs)
        unregisterScreenReceiver()
        if (::store.isInitialized) {
            store.closeOpenAppSession(nowMs)
            store.setAccessibilityConnected(false)
        }
        runCatching { screenshotExecutor.shutdownNow() }
        super.onDestroy()
    }

    /**
     * Collects visible on-screen text and content descriptions in visual pre-order DFS so
     * sibling engagement label+count pairs match accurately when capturing reels/shorts/posts.
     * Never recycles [root].
     */
    private fun collectEngagementOrderedLines(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int,
        maxNodes: Int,
    ): List<String> {
        val out = ArrayList<String>(96)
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
                    if (!runCatching { node.isVisibleToUser }.getOrDefault(true)) continue
                    runCatching { node.getBoundsInScreen(rect) }
                    val hasBounds = rect.width() > 0 && rect.height() > 0
                    val strictlyOffScreen = hasBounds && (
                        rect.bottom <= 0 || rect.top >= screenH ||
                            rect.right <= 0 || rect.left >= screenW
                        )
                    if (strictlyOffScreen) continue
                    if (!hasBounds) emitSelf = false
                }
                if (emitSelf) {
                    val t = runCatching { node.text?.toString()?.trim() }.getOrNull()
                    if (!t.isNullOrEmpty()) out.add(t)
                    val d = runCatching { node.contentDescription?.toString()?.trim() }.getOrNull()
                    if (!d.isNullOrEmpty() && d.length in 1..200 && d != t) out.add(d)
                }
                val count = runCatching { node.childCount }.getOrDefault(0)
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
        return out
    }

    companion object {
        private const val USAGE_SYNC_INTERVAL_MS = 5 * 60_000L
        private val ENGAGEMENT_ORDERED_APPS = setOf(
            "Instagram", "YouTube", "YouTube Music", "TikTok", "Facebook", "Threads",
            "LinkedIn", "X", "Reddit", "Pinterest", "Quora", "Snapchat", "Telegram",
            "Discord", "Spotify", "Chrome", "Brave", "Firefox", "Edge",
            "Samsung Internet", "Opera", "DuckDuckGo", "Google",
        )
        private const val CONTENT_THROTTLE_MS = 20L
        private const val AUTO_FIND_THROTTLE_MS = 25L
        private const val MEDIA_REFRESH_THROTTLE_MS = 700L
        private const val SCREENSHOT_THROTTLE_MS = 300L
        private const val SCREENSHOT_SETTLE_DELAY_MS = 65L
        private const val MAX_NODES_PER_PASS = 500
        private const val AUTO_FIND_MAX_NODES = 700
    }
}

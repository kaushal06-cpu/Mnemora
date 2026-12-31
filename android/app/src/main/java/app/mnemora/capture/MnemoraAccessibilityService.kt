package app.mnemora.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.ScreenItemRecord
import app.mnemora.domain.ScreenItemRules
import java.time.ZoneId
import java.util.UUID

/**
 * Phase 2 AccessibilityService:
 * - Captures ordered app switches on TYPE_WINDOW_STATE_CHANGED.
 * - Extracts screen items (videos, reels, pins, photos, pages, searches, chats) using the 12 adapters.
 * - Combines YouTube/media metadata from MnemoraMediaListenerService (when Notification Access is granted).
 * - Matches Gallery / Google Photos items to MediaStore for real filenames & folders.
 * - Captures throttled cropped screenshots encrypted via Android Keystore AES-256-GCM.
 * - Marks short views (< 3 s) as "skimmed".
 * - Strictly skips excluded packages, password fields, Chrome incognito, and never bypasses FLAG_SECURE.
 */
class MnemoraAccessibilityService : AccessibilityService() {

    private lateinit var store: AppSwitchStore
    private lateinit var mediaImporter: UsageAndMediaImporter

    private var activeItem: ScreenItemRecord? = null
    private var activeSignature: String? = null
    private var lastContentInspectMs: Long = 0L
    private var lastScreenshotMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = AppSwitchStore.get(this)
        mediaImporter = UsageAndMediaImporter(this)
        store.setAccessibilityConnected(true)
        mediaImporter.syncRecentUsageSwitches(store, hoursBack = 24)
        mediaImporter.syncRecentCreatedMediaFiles(store, lookbackHours = 24)
        CaptureKeepAliveService.ensureRunning(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val ev = event ?: return
        if (!::store.isInitialized) {
            store = AppSwitchStore.get(this)
            mediaImporter = UsageAndMediaImporter(this)
        }
        if (store.isPaused()) return

        val pkg = ev.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") return

        val keyboardPkg = PermissionHelpers.activeKeyboardPackage(this)
        if (keyboardPkg != null && pkg == keyboardPkg) return
        if (AppAdapterRegistry.isExcludedPackage(pkg, store.getUserExcludedPackages())) return

        val nowMs = System.currentTimeMillis()
        if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val recorded = store.recordAppSwitch(
                packageName = pkg,
                startTimeMs = nowMs,
                sourceOrigin = "accessibility",
            )
            if (recorded) {
                CaptureKeepAliveService.refresh(this)
            }
        }

        // Throttle content inspection to protect battery during rapid scrolling.
        if (ev.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            ev.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED &&
            nowMs - lastContentInspectMs < CONTENT_THROTTLE_MS
        ) {
            return
        }
        lastContentInspectMs = nowMs

        val root = rootInActiveWindow ?: return
        try {
            val texts = mutableListOf<String>()
            val viewIds = mutableMapOf<String, String>()
            val mediaBounds = mutableListOf<Rect>()
            var inspectedCount = 0
            collectSafeNodes(root, texts, viewIds, mediaBounds) {
                inspectedCount++
                inspectedCount <= MAX_NODES_PER_PASS
            }

            val adapter = AppAdapterRegistry.forPackage(pkg)
            var extracted = adapter.extract(texts, viewIds)
            if (extracted.isIncognito) {
                closeActiveItem(nowMs)
                return
            }

            // Enrich video/audio apps with active MediaSession metadata (title, channel, duration, position).
            MnemoraMediaListenerService.refreshActiveSessions(this)
            val mediaSnap = MnemoraMediaListenerService.latestForPackage(pkg)
            if (mediaSnap != null && (pkg == "com.google.android.youtube" || extracted.contentType == "video")) {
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
                matchedFileName != null

            if (!hasMeaningfulData) return

            val signature = ScreenItemRules.buildItemSignature(
                appLabel = extracted.appLabel,
                title = extracted.title ?: matchedFileName,
                account = extracted.accountOrChat,
                caption = extracted.caption,
                url = extracted.urlOrDeepLink,
                searchWords = extracted.searchQuery,
            )

            val prev = activeItem
            if (!ScreenItemRules.isNewItem(prev?.packageName, activeSignature, pkg, signature)) {
                // Same item still visible: refresh playback position if available.
                if (prev != null && mediaSnap?.positionMs != null && mediaSnap.positionMs != prev.mediaPositionMs) {
                    val updated = prev.copy(
                        mediaDurationMs = mediaSnap.durationMs ?: prev.mediaDurationMs,
                        mediaPositionMs = mediaSnap.positionMs,
                    )
                    activeItem = updated
                    store.upsertScreenItem(updated)
                }
                return
            }

            // Close previous item and mark "skimmed" if displayed < 3 s.
            closeActiveItem(nowMs)

            val newItem = ScreenItemRecord(
                id = "item-${nowMs}-${UUID.randomUUID().toString().take(8)}",
                eventKind = "screen_item",
                contentType = extracted.contentType,
                packageName = pkg,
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
                sourceOrigin = if (mediaSnap != null && pkg == "com.google.android.youtube") "media_session" else "accessibility",
                uniqueImageId = null,
                encryptedSnapshotPath = null,
                mediaDurationMs = mediaSnap?.durationMs,
                mediaPositionMs = mediaSnap?.positionMs,
                skimmed = false,
                uncertain = extracted.uncertain,
            )

            activeItem = newItem
            activeSignature = signature
            store.upsertScreenItem(newItem)

            // Capture a throttled, cropped, AES-GCM encrypted screenshot for the new item.
            if (nowMs - lastScreenshotMs >= SCREENSHOT_THROTTLE_MS) {
                lastScreenshotMs = nowMs
                val bestCrop = mediaBounds.maxByOrNull { it.width() * it.height() }
                captureEncryptedScreenshot(newItem.id, bestCrop, nowMs)
            }
        } finally {
            root.recycle()
        }
    }

    private fun closeActiveItem(endTimeMs: Long) {
        val current = activeItem ?: return
        val closed = current.copy(
            endTimeMs = endTimeMs.coerceAtLeast(current.startTimeMs),
            skimmed = ScreenItemRules.isSkimmed(current.startTimeMs, endTimeMs),
        )
        store.upsertScreenItem(closed)
        activeItem = null
        activeSignature = null
    }

    private fun captureEncryptedScreenshot(itemId: String, cropBounds: Rect?, capturedAtMs: Long) {
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        var hwBitmap: Bitmap? = null
                        try {
                            hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                            val softwareCopy = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            if (softwareCopy != null) {
                                store.attachEncryptedScreenshot(
                                    itemId = itemId,
                                    softwareBitmap = softwareCopy,
                                    cropBounds = cropBounds,
                                    capturedAtMs = capturedAtMs,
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

    private fun collectSafeNodes(
        node: AccessibilityNodeInfo,
        texts: MutableList<String>,
        viewIds: MutableMap<String, String>,
        mediaBounds: MutableList<Rect>,
        keepGoing: () -> Boolean,
    ) {
        if (!keepGoing()) return
        if (node.isPassword) return // Never inspect password fields

        val className = node.className?.toString().orEmpty()
        if (className.contains("ImageView", ignoreCase = true) ||
            className.contains("VideoView", ignoreCase = true) ||
            className.contains("TextureView", ignoreCase = true) ||
            className.contains("SurfaceView", ignoreCase = true)
        ) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() >= 240 && rect.height() >= 200) {
                mediaBounds.add(rect)
            }
        }

        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            texts.add(text)
            node.viewIdResourceName?.let { id ->
                if (!viewIds.containsKey(id)) viewIds[id] = text
            }
        } else {
            val desc = node.contentDescription?.toString()?.trim()
            if (!desc.isNullOrEmpty() && desc.length in 2..140) {
                texts.add(desc)
            }
        }

        for (i in 0 until node.childCount) {
            if (!keepGoing()) break
            val child = node.getChild(i) ?: continue
            collectSafeNodes(child, texts, viewIds, mediaBounds, keepGoing)
            child.recycle()
        }
    }

    override fun onInterrupt() {
        closeActiveItem(System.currentTimeMillis())
        if (::store.isInitialized) {
            store.setAccessibilityConnected(false)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        closeActiveItem(System.currentTimeMillis())
        if (::store.isInitialized) {
            store.setAccessibilityConnected(false)
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        closeActiveItem(System.currentTimeMillis())
        if (::store.isInitialized) {
            store.setAccessibilityConnected(false)
        }
        super.onDestroy()
    }

    companion object {
        private const val CONTENT_THROTTLE_MS = 450L
        private const val SCREENSHOT_THROTTLE_MS = 1_200L
        private const val MAX_NODES_PER_PASS = 140
    }
}

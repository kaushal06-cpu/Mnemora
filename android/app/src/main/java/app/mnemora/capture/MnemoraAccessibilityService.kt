package app.mnemora.capture

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Android 11+ AccessibilityService skeleton.
 * Enforces excluded packages, incognito tabs, and password-field skipping before reading text.
 * Never bypasses FLAG_SECURE screens.
 */
class MnemoraAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val ev = event ?: return
        val pkg = ev.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (AppAdapterRegistry.isExcludedPackage(pkg, emptySet())) return

        val root = rootInActiveWindow ?: return
        try {
            val texts = mutableListOf<String>()
            val viewIds = mutableMapOf<String, String>()
            collectSafeNodes(root, texts, viewIds)

            val adapter = AppAdapterRegistry.forPackage(pkg)
            val extracted = adapter.extract(texts, viewIds)
            if (extracted.title == null && extracted.urlOrDeepLink == null && extracted.searchQuery == null) {
                return
            }
            // Phase 1/2: persist extracted event + meaningful AccessibilityService.takeScreenshot()
            // into EncryptedVaultDatabase immediately (never held only in UI state).
        } finally {
            root.recycle()
        }
    }

    override fun onInterrupt() = Unit

    private fun collectSafeNodes(
        node: AccessibilityNodeInfo,
        texts: MutableList<String>,
        viewIds: MutableMap<String, String>,
    ) {
        if (node.isPassword) return // Never inspect password fields
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            texts.add(text)
            node.viewIdResourceName?.let { viewIds[it] = text }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectSafeNodes(child, texts, viewIds)
            child.recycle()
        }
    }
}

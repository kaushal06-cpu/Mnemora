package app.mnemora.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.ScreenItemRecord
import java.time.ZoneId
import java.util.UUID

data class BrowserChoice(
    val packageName: String,
    val label: String,
)

/**
 * Default-browser link interceptor:
 * Records the exact tapped link (with openedViaLink = true so Flow arrows label "opened link"),
 * then immediately forwards to the user's chosen real browser without extra taps.
 * Never loops back into Mnemora.
 */
class LinkInterceptorActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rawUrl = intent?.data?.toString()
        if (rawUrl.isNullOrBlank() || !BrowserAndLinkRules.isSafeWebUrl(rawUrl)) {
            finish()
            return
        }
        val url = BrowserAndLinkRules.cleanCanonicalUrl(rawUrl) ?: rawUrl

        val store = AppSwitchStore.get(this)
        val nowMs = System.currentTimeMillis()
        val preferredPkg = store.getPreferredBrowserPackage()
        val targetPkg = if (preferredPkg == packageName) {
            packageName
        } else {
            resolvePreferredExternalBrowser(this, preferredPkg)
        }

        if (!store.isPaused()) {
            val matchedSocial = BrowserAndLinkRules.extractShareableSocialUrl(url)
            if (matchedSocial != null) {
                store.attachExactLinkToRecentItem(
                    url = matchedSocial.first,
                    appLabel = matchedSocial.second,
                    nowMs = nowMs,
                    windowMs = 2 * 60 * 60_000L,
                )
            }
            store.upsertScreenItem(
                ScreenItemRecord(
                    id = "lnk-${nowMs}-${UUID.randomUUID().toString().take(8)}",
                    eventKind = "screen_item",
                    contentType = BrowserAndLinkRules.classifyVisitedUrlContentType(url),
                    packageName = targetPkg ?: packageName,
                    appLabel = targetPkg?.let { store.resolveAppLabel(it) } ?: "Mnemora Browser",
                    title = url,
                    caption = null,
                    accountOrChannel = null,
                    folder = null,
                    fileName = null,
                    urlOrDeepLink = url,
                    linkOrigin = "default_browser",
                    searchWords = null,
                    startTimeMs = nowMs,
                    endTimeMs = null,
                    timezoneId = ZoneId.systemDefault().id,
                    sourceOrigin = "default_browser",
                    uniqueImageId = null,
                    encryptedSnapshotPath = null,
                    mediaDurationMs = null,
                    mediaPositionMs = null,
                    skimmed = false,
                    uncertain = false,
                )
            )
            if (targetPkg != null && targetPkg != packageName) {
                store.recordAppSwitch(
                    packageName = targetPkg,
                    startTimeMs = nowMs,
                    sourceOrigin = "default_browser",
                    openedViaLink = true,
                )
            }
        }

        if (targetPkg == null || targetPkg == packageName) {
            MnemoraBrowserActivity.open(this, url)
        } else {
            val forward = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(targetPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching { startActivity(forward) }.isSuccess
            if (!launched) {
                MnemoraBrowserActivity.open(this, url)
            }
        }

        finish()
    }

    companion object {
        fun listExternalBrowsers(context: Context): List<BrowserChoice> {
            val pm = context.packageManager
            val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            val resolved = try {
                pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
            } catch (_: NoSuchMethodError) {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            }
            return resolved
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == context.packageName) return@mapNotNull null
                    val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                    BrowserChoice(packageName = pkg, label = label)
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }

        fun resolvePreferredExternalBrowser(context: Context, preferredPkg: String?): String? {
            val available = listExternalBrowsers(context)
            if (!preferredPkg.isNullOrBlank() && available.any { it.packageName == preferredPkg }) {
                return preferredPkg
            }
            return available.firstOrNull { it.packageName == "com.android.chrome" }?.packageName
                ?: available.firstOrNull()?.packageName
        }
    }
}

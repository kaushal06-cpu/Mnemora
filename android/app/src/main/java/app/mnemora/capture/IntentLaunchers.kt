package app.mnemora.capture

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Fix for "Search in app" / "Open account" opening a browser instead of the real app:
 * the old code did a plain ACTION_VIEW with no target package, so Android's default-app
 * rules (or an Instagram/Pinterest/YouTube link that isn't set as "open supported links")
 * could route it to Chrome, and Instagram's own search URL was never anything but a Google
 * site-search. This targets the installed app directly, with a correct per-app action, and
 * only falls back to the browser when that app isn't installed.
 */
object IntentLaunchers {

    private val packageForLabel = mapOf(
        "YouTube" to "com.google.android.youtube",
        "Instagram" to "com.instagram.android",
        "Pinterest" to "com.pinterest",
        "X" to "com.twitter.android",
        "Reddit" to "com.reddit.frontpage",
    )

    private fun isInstalled(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /** Opens a profile/pin/video URL in its own app when installed, else the browser. */
    fun openLink(context: Context, appLabel: String?, url: String) {
        val pkg = appLabel?.let { packageForLabel[it] }
        if (pkg != null && isInstalled(context, pkg)) {
            val inApp = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(inApp) }.isSuccess) return
        }
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            )
        }
    }

    /**
     * Searches inside the named app when it exposes a real in-app search intent (YouTube does,
     * via ACTION_SEARCH). Instagram and Pinterest have no public "jump to this search term"
     * intent, so for them this opens the app itself to its own search tab area via [fallbackUrl]
     * rather than silently running a Google web search, which is not "in app" at all.
     */
    fun searchInApp(context: Context, appLabel: String?, query: String, fallbackUrl: String?) {
        if (appLabel == "YouTube" && isInstalled(context, "com.google.android.youtube")) {
            val intent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
        val pkg = appLabel?.let { packageForLabel[it] }
        if (pkg != null && isInstalled(context, pkg)) {
            val open = context.packageManager.getLaunchIntentForPackage(pkg)
            if (open != null && runCatching { context.startActivity(open) }.isSuccess) return
        }
        if (!fallbackUrl.isNullOrBlank()) {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                )
            }
        }
    }
}

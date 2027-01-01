package app.mnemora.capture

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * Targets the exact installed app (by recorded packageName first, then app label fallback)
 * for opening exact saved links, profiles/stories/channels, searching inside the app with the
 * exact captured text, copying text cleanly, and jumping back into any previously used app.
 */
object IntentLaunchers {

    private val packageForLabel = mapOf(
        "YouTube" to "com.google.android.youtube",
        "Instagram" to "com.instagram.android",
        "Pinterest" to "com.pinterest",
        "LinkedIn" to "com.linkedin.android",
        "X" to "com.twitter.android",
        "Reddit" to "com.reddit.frontpage",
        "Chrome" to "com.android.chrome",
        "WhatsApp" to "com.whatsapp",
        "Telegram" to "org.telegram.messenger",
        "Google" to "com.google.android.googlequicksearchbox",
        "Google Photos" to "com.google.android.apps.photos",
    )

    private fun resolvePackage(appLabel: String?, explicitPackage: String?): String? {
        if (!explicitPackage.isNullOrBlank() && explicitPackage != "app.mnemora") {
            return explicitPackage
        }
        return appLabel?.let { packageForLabel[it] }
    }

    private fun isInstalled(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    fun copyToClipboard(context: Context, label: String, text: String, toastMessage: String? = null) {
        if (text.isBlank()) return
        runCatching {
            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cb?.setPrimaryClip(ClipData.newPlainText(label, text))
            if (!toastMessage.isNullOrBlank()) {
                Toast.makeText(context, toastMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Launches the exact app you were using, returning true if opened. */
    fun openApp(context: Context, packageName: String?, appLabel: String? = null): Boolean {
        val pkg = resolvePackage(appLabel, packageName) ?: return false
        val launch = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(launch) }.isSuccess) return true
        }
        Toast.makeText(context, "${appLabel ?: pkg} is not installed or cannot be opened.", Toast.LENGTH_SHORT).show()
        return false
    }

    /**
     * Opens an exact URL, profile, story, channel, or post link inside its real app when installed,
     * falling back to the system browser only if the app isn't available.
     */
    fun openLink(
        context: Context,
        appLabel: String?,
        url: String,
        packageName: String? = null,
    ) {
        val pkg = resolvePackage(appLabel, packageName)
        if (pkg != null && isInstalled(context, pkg)) {
            val inApp = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(inApp) }.isSuccess) return

            // Extra Instagram fallback via instagram:// scheme for profiles when https handler isn't bound.
            if (pkg == "com.instagram.android" && url.contains("instagram.com/") && !url.contains("/stories/")) {
                val seg = url.substringAfter("instagram.com/").trim('/').substringBefore('/')
                if (seg.isNotBlank() && seg !in setOf("reel", "reels", "p", "stories", "explore")) {
                    val igDeep = Intent(Intent.ACTION_VIEW, Uri.parse("instagram://user?username=$seg")).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (runCatching { context.startActivity(igDeep) }.isSuccess) return
                }
            }
        }
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            )
        }
    }

    /**
     * Searches inside the exact app you were using:
     * - YouTube supports direct ACTION_SEARCH with exact "<title> <channel>" (no API key needed!).
     * - LinkedIn / Pinterest / Reddit / X accept direct in-app search URLs.
     * - WhatsApp / Instagram / apps without public search intents copy the exact captured text
     *   to the clipboard, show a clear hint, and open the exact app package immediately.
     */
    fun searchInApp(
        context: Context,
        appLabel: String?,
        query: String,
        fallbackUrl: String?,
        packageName: String? = null,
    ) {
        val pkg = resolvePackage(appLabel, packageName)
        val cleanQuery = query.trim()

        if (appLabel == "YouTube" && isInstalled(context, "com.google.android.youtube")) {
            val intent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra(SearchManager.QUERY, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }

        if (pkg != null && isInstalled(context, pkg)) {
            // Try direct in-app search URL for apps that expose reliable search routes.
            val supportsDirectSearchUrl = appLabel in setOf("YouTube", "Pinterest", "LinkedIn", "Reddit", "X")
            if (supportsDirectSearchUrl && !fallbackUrl.isNullOrBlank()) {
                val urlSearch = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(urlSearch) }.isSuccess) return
            }

            // Copy exact captured query to clipboard so the user can paste immediately in apps like WhatsApp / Instagram.
            if (cleanQuery.isNotBlank()) {
                copyToClipboard(
                    context = context,
                    label = "Mnemora exact search",
                    text = cleanQuery,
                    toastMessage = "Copied \"${cleanQuery.take(40)}\" — paste in ${appLabel ?: "app"} search",
                )
            }
            val open = runCatching { context.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
            if (open != null) {
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (runCatching { context.startActivity(open) }.isSuccess) return
            }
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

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
 * for opening profiles/stories/reels/videos, searching inside the app, and jumping back
 * into any previously used application.
 */
object IntentLaunchers {

    private val packageForLabel = mapOf(
        "YouTube" to "com.google.android.youtube",
        "Instagram" to "com.instagram.android",
        "Pinterest" to "com.pinterest",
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
     * Opens a profile, story, reel, pin, or video URL inside its real app when installed,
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
     * - YouTube / Google / Chrome support direct search intents.
     * - Instagram / Pinterest / Reddit / X don't expose a reliable public search-text intent across
     *   all versions, so we copy the search text to clipboard, show a clear hint, and open the exact app!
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
            // Try direct in-app search URL first for apps that handle their own search routes.
            val supportsDirectSearchUrl = appLabel in setOf("YouTube", "Pinterest", "Reddit", "X")
            if (supportsDirectSearchUrl && !fallbackUrl.isNullOrBlank()) {
                val urlSearch = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(urlSearch) }.isSuccess) return
            }

            // Copy query to clipboard so user can paste immediately in apps without public search intents.
            if (cleanQuery.isNotBlank()) {
                runCatching {
                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cb?.setPrimaryClip(ClipData.newPlainText("Mnemora search", cleanQuery))
                    Toast.makeText(
                        context,
                        "Copied \"${cleanQuery.take(36)}\" — paste in ${appLabel ?: "app"} search",
                        Toast.LENGTH_LONG,
                    ).show()
                }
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

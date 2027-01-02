package app.mnemora.capture

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import app.mnemora.domain.BrowserAndLinkRules

/**
 * Targets the exact installed app (by recorded packageName first, then app label fallback)
 * using canonicalized URLs and native deep-link schemes so videos, reels, posts, pins, and
 * threads jump straight to the exact content whenever a verified URL is available.
 */
object IntentLaunchers {

    private val packageForLabel = mapOf(
        "YouTube" to "com.google.android.youtube",
        "Instagram" to "com.instagram.android",
        "Threads" to "com.instagram.barcelona",
        "Facebook" to "com.facebook.katana",
        "Facebook Lite" to "com.facebook.lite",
        "Pinterest" to "com.pinterest",
        "LinkedIn" to "com.linkedin.android",
        "X" to "com.twitter.android",
        "Reddit" to "com.reddit.frontpage",
        "TikTok" to "com.zhiliaoapp.musically",
        "Spotify" to "com.spotify.music",
        "Chrome" to "com.android.chrome",
        "Brave" to "com.brave.browser",
        "Firefox" to "org.mozilla.firefox",
        "Edge" to "com.microsoft.emmx",
        "Samsung Internet" to "com.sec.android.app.sbrowser",
        "Opera" to "com.opera.browser",
        "DuckDuckGo" to "com.duckduckgo.mobile.android",
        "WhatsApp" to "com.whatsapp",
        "WhatsApp Business" to "com.whatsapp.w4b",
        "Telegram" to "org.telegram.messenger",
        "Google" to "com.google.android.googlequicksearchbox",
        "Google Photos" to "com.google.android.apps.photos",
        "Google Drive" to "com.google.android.apps.docs",
        "Google Drive Folder" to "com.google.android.apps.docs",
        "Google Docs" to "com.google.android.apps.docs.editors.docs",
        "Google Sheets" to "com.google.android.apps.docs.editors.sheets",
        "Google Slides" to "com.google.android.apps.docs.editors.slides",
        "Google Forms" to "com.google.android.apps.docs.editors.forms",
        "Files by Google" to "com.google.android.apps.nbu.files",
        "Gemini" to "com.google.android.apps.bard",
        "NotebookLM" to "com.google.android.apps.labs.language.tailwind",
        "Gmail" to "com.google.android.gm",
        "Google Maps" to "com.google.android.apps.maps",
        "Google Keep" to "com.google.android.keep",
        "Google Calendar" to "com.google.android.calendar",
        "Google Meet" to "com.google.android.apps.tachyon",
        "Google Chat" to "com.google.android.apps.dynamite",
        "Google Classroom" to "com.google.android.apps.classroom",
        "Google Tasks" to "com.google.android.apps.tasks",
        "Google Translate" to "com.google.android.apps.translate",
        "Google Lens" to "com.google.ar.lens",
        "Google Cloud" to "com.google.android.apps.cloudconsole",
        "YouTube Music" to "com.google.android.apps.youtube.music",
        "YouTube Studio" to "com.google.android.apps.youtube.creator",
        "YouTube Kids" to "com.google.android.apps.youtube.kids",
        "Netflix" to "com.netflix.mediaclient",
        "Prime Video" to "com.amazon.avod.thirdpartyclient",
        "Hotstar" to "in.startv.hotstar",
        "JioCinema" to "com.jio.media.ondemand",
        "Zee5" to "com.graymatrix.did",
        "SonyLIV" to "com.sonyliv",
        "Crunchyroll" to "com.crunchyroll.crunchyroid",
        "Stremio" to "com.stremio.one",
        "MX Player" to "com.mxtech.videoplayer.ad",
        "VLC" to "org.videolan.vlc",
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

    fun readClipboardText(context: Context): String? = runCatching {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cb?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
    }.getOrNull()

    fun shareText(context: Context, subject: String, text: String) {
        if (text.isBlank()) return
        runCatching {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            val chooser = Intent.createChooser(send, "Share memory").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }.onFailure {
            Toast.makeText(context, "Could not open share sheet.", Toast.LENGTH_SHORT).show()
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
     * Opens an exact canonicalized URL inside its real native app using app-specific deep links
     * first (YouTube vnd.youtube:, Instagram instagram://, Facebook fb://facewebmodal/),
     * then targeted ACTION_VIEW, then system browser fallback.
     */
    fun openLink(
        context: Context,
        appLabel: String?,
        url: String,
        packageName: String? = null,
    ) {
        val cleanUrl = BrowserAndLinkRules.cleanCanonicalUrl(url) ?: url.trim()
        val parsedUri = runCatching { Uri.parse(cleanUrl) }.getOrNull() ?: return
        val pkg = inferPackageFromUrl(cleanUrl) ?: resolvePackage(appLabel, packageName)

        if (pkg != null && isInstalled(context, pkg)) {
            // YouTube exact video deep-link directly bypasses home/feed redirect on some OEM launchers.
            if (pkg == "com.google.android.youtube") {
                val vid = BrowserAndLinkRules.extractYouTubeVideoId(cleanUrl)
                if (!vid.isNullOrBlank()) {
                    val ytDeep = Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$vid")).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (runCatching { context.startActivity(ytDeep) }.isSuccess) return
                }
            }

            // Targeted HTTPS deep-link inside the real app (works for App Links on YouTube, Instagram,
            // LinkedIn, Pinterest, Reddit, X, Facebook, Threads, TikTok, Spotify).
            val inApp = Intent(Intent.ACTION_VIEW, parsedUri).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(inApp) }.isSuccess) return

            // Instagram fallback via instagram:// scheme for profiles when https handler isn't bound.
            if (pkg == "com.instagram.android" &&
                BrowserAndLinkRules.hostMatchesUrl(cleanUrl, "instagram.com") &&
                !cleanUrl.contains("/stories/")
            ) {
                val seg = runCatching { Uri.parse(cleanUrl).pathSegments.firstOrNull() }.getOrNull().orEmpty()
                if (seg.isNotBlank() && seg !in setOf("reel", "reels", "p", "stories", "explore")) {
                    val igDeep = Intent(Intent.ACTION_VIEW, Uri.parse("instagram://user?username=$seg")).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (runCatching { context.startActivity(igDeep) }.isSuccess) return
                }
            }

            // Facebook fallback via fb://facewebmodal/ so exact post/reel/video opens inside the app.
            if (pkg == "com.facebook.katana" &&
                (BrowserAndLinkRules.hostMatchesUrl(cleanUrl, "facebook.com") || BrowserAndLinkRules.hostMatchesUrl(cleanUrl, "fb.watch"))
            ) {
                val fbDeep = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("fb://facewebmodal/f?href=${Uri.encode(cleanUrl)}"),
                ).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(fbDeep) }.isSuccess) return
            }
        }

        // System chooser / default browser fallback (Android App Links can still route directly to the app).
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, parsedUri).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            )
        }
    }

    /**
     * Searches inside the exact app you were using:
     * - YouTube supports direct ACTION_SEARCH with exact "<title> <channel>".
     * - Spotify supports MEDIA_PLAY_FROM_SEARCH / ACTION_VIEW search route.
     * - LinkedIn / Pinterest / Reddit / X / Facebook / Threads / TikTok accept direct in-app search URLs.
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

        // WhatsApp has no public deep-link for opening a saved chat by display name, so use
        // Accessibility-guided search & tap when enabled so the exact chat opens automatically.
        if ((appLabel.equals("WhatsApp", ignoreCase = true) ||
                pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") &&
            cleanQuery.isNotBlank() &&
            PermissionHelpers.isAccessibilityServiceEnabled(context)
        ) {
            AutoFindController.startWhatsAppChat(
                context = context,
                contactName = cleanQuery,
                packageName = pkg,
            )
            return
        }

        if (appLabel == "YouTube" && isInstalled(context, "com.google.android.youtube")) {
            val intent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage("com.google.android.youtube")
                putExtra(SearchManager.QUERY, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }

        if (appLabel == "Spotify" && isInstalled(context, "com.spotify.music")) {
            val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage("com.spotify.music")
                putExtra(SearchManager.QUERY, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }

        if (pkg != null && isInstalled(context, pkg)) {
            // Copy the exact captured words for apps where pasted search locates the exact post/chat instantly.
            val supportsDirectSearchUrl = appLabel in setOf(
                "YouTube", "Pinterest", "LinkedIn", "Reddit", "X", "Facebook", "Threads", "TikTok", "Spotify",
            )
            if (supportsDirectSearchUrl && !fallbackUrl.isNullOrBlank()) {
                if (cleanQuery.isNotBlank()) {
                    copyToClipboard(context, "Mnemora exact search", cleanQuery, toastMessage = null)
                }
                val urlSearch = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)).apply {
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(urlSearch) }.isSuccess) return
            }

            // Generic native ACTION_SEARCH attempt for any other installed app before opening app home.
            if (cleanQuery.isNotBlank() && appLabel !in setOf("WhatsApp", "Instagram")) {
                val genericSearch = Intent(Intent.ACTION_SEARCH).apply {
                    setPackage(pkg)
                    putExtra(SearchManager.QUERY, cleanQuery)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(genericSearch) }.isSuccess) return
            }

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

    internal fun inferPackageFromUrl(url: String): String? {
        val host = BrowserAndLinkRules.parsedHostOrNull(url) ?: return null
        return when {
            BrowserAndLinkRules.hostMatches(host, "youtube.com") || BrowserAndLinkRules.hostMatches(host, "youtu.be") -> "com.google.android.youtube"
            BrowserAndLinkRules.hostMatches(host, "instagram.com") -> "com.instagram.android"
            BrowserAndLinkRules.hostMatches(host, "threads.net") -> "com.instagram.barcelona"
            BrowserAndLinkRules.hostMatches(host, "facebook.com") || BrowserAndLinkRules.hostMatches(host, "fb.watch") || BrowserAndLinkRules.hostMatches(host, "fb.com") -> "com.facebook.katana"
            BrowserAndLinkRules.hostMatches(host, "pinterest.com") || Regex("""^(?:[a-z]{2}\.)?pinterest\.[a-z.]+$""").matches(host) || BrowserAndLinkRules.hostMatches(host, "pin.it") -> "com.pinterest"
            BrowserAndLinkRules.hostMatches(host, "linkedin.com") || BrowserAndLinkRules.hostMatches(host, "lnkd.in") -> "com.linkedin.android"
            BrowserAndLinkRules.hostMatches(host, "reddit.com") || BrowserAndLinkRules.hostMatches(host, "redd.it") -> "com.reddit.frontpage"
            BrowserAndLinkRules.hostMatches(host, "x.com") || BrowserAndLinkRules.hostMatches(host, "twitter.com") -> "com.twitter.android"
            BrowserAndLinkRules.hostMatches(host, "tiktok.com") -> "com.zhiliaoapp.musically"
            BrowserAndLinkRules.hostMatches(host, "open.spotify.com") -> "com.spotify.music"
            BrowserAndLinkRules.hostMatches(host, "netflix.com") -> "com.netflix.mediaclient"
            BrowserAndLinkRules.hostMatches(host, "primevideo.com") -> "com.amazon.avod.thirdpartyclient"
            BrowserAndLinkRules.hostMatches(host, "hotstar.com") -> "in.startv.hotstar"
            BrowserAndLinkRules.hostMatches(host, "jiocinema.com") -> "com.jio.media.ondemand"
            BrowserAndLinkRules.hostMatches(host, "zee5.com") -> "com.graymatrix.did"
            BrowserAndLinkRules.hostMatches(host, "sonyliv.com") -> "com.sonyliv"
            BrowserAndLinkRules.hostMatches(host, "crunchyroll.com") -> "com.crunchyroll.crunchyroid"
            else -> null
        }
    }
}

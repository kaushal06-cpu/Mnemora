package app.mnemora.domain

import java.util.Locale

/**
 * Pure-JVM resolver that identifies the exact Google product or web tool being used
 * (Gemini, Google AI Studio, Google Slides, Google Docs, Google Sheets, Google Forms,
 * Google Drive / Folder, Gmail, Google Cloud, NotebookLM, etc.) instead of collapsing
 * everything to generic "Google" or "Chrome".
 */
object GoogleAppNameResolver {

    private val exactPackageLabels = mapOf(
        "com.android.chrome" to "Chrome",
        "com.chrome.beta" to "Chrome",
        "com.chrome.dev" to "Chrome",
        "com.google.android.googlequicksearchbox" to "Google",
        "com.google.android.apps.searchlite" to "Google Go",
        "com.google.android.apps.bard" to "Gemini",
        "com.google.android.apps.gemini" to "Gemini",
        "com.google.android.apps.googleassistant" to "Google Assistant",
        "com.google.android.apps.docs.editors.slides" to "Google Slides",
        "com.google.android.apps.docs.editors.docs" to "Google Docs",
        "com.google.android.apps.docs.editors.sheets" to "Google Sheets",
        "com.google.android.apps.docs.editors.forms" to "Google Forms",
        "com.google.android.apps.docs" to "Google Drive",
        "com.google.android.apps.photos" to "Google Photos",
        "com.google.android.gm" to "Gmail",
        "com.google.android.apps.maps" to "Google Maps",
        "com.google.android.keep" to "Google Keep",
        "com.google.android.calendar" to "Google Calendar",
        "com.google.android.apps.tachyon" to "Google Meet",
        "com.google.android.apps.classroom" to "Google Classroom",
        "com.google.android.apps.tasks" to "Google Tasks",
        "com.google.android.apps.fitness" to "Google Fit",
        "com.google.android.apps.chromecast.app" to "Google Home",
        "com.google.android.apps.subscriptions.red" to "Google One",
        "com.google.android.apps.nbu.files" to "Files by Google",
        "com.google.android.apps.translate" to "Google Translate",
        "com.google.android.apps.podcasts" to "Google Podcasts",
        "com.google.android.apps.books" to "Google Play Books",
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.google.android.apps.youtube.creator" to "YouTube Studio",
        "com.google.android.apps.adm" to "Find My Device",
        "com.google.android.apps.magazines" to "Google News",
        "com.google.android.contacts" to "Google Contacts",
        "com.google.android.apps.messaging" to "Google Messages",
        "com.google.android.dialer" to "Phone by Google",
        "com.google.android.apps.walletnfcrel" to "Google Wallet",
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.google.android.apps.authenticator2" to "Google Authenticator",
        "com.android.vending" to "Google Play Store",
        "com.google.android.deskclock" to "Clock",
        "com.google.android.calculator" to "Calculator",
    )

    private val genericGooglePackages = setOf(
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.docs",
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.brave.browser",
        "org.mozilla.firefox",
        "com.microsoft.emmx",
        "com.sec.android.app.sbrowser",
        "com.opera.browser",
        "com.duckduckgo.mobile.android",
    )

    private val folderHints = setOf(
        "my drive",
        "shared with me",
        "starred",
        "folders",
        "folder",
        "drive folder",
        "google folder",
    )

    fun isGenericOrBrowserPackage(packageName: String?): Boolean =
        packageName != null && packageName.lowercase(Locale.US) in genericGooglePackages

    fun labelForPackage(packageName: String?): String? {
        if (packageName.isNullOrBlank()) return null
        return exactPackageLabels[packageName.lowercase(Locale.US)]
    }

    /**
     * Resolves the most specific Google / web tool label using package name, URL, activity class
     * name, and strict top-toolbar title cues. Dedicated native Google apps (Gmail, Maps, Keep,
     * Docs, Slides, Sheets, Photos, Gemini, etc.) always retain their real package name so body
     * text or "Ask Gemini" shortcuts never overwrite the app label.
     */
    fun resolveExactLabel(
        packageName: String?,
        fallbackLabel: String,
        url: String? = null,
        visibleTexts: List<String> = emptyList(),
        activityClassName: String? = null,
    ): String {
        val pkgLabel = labelForPackage(packageName)
        val lowerPkg = packageName?.lowercase(Locale.US).orEmpty()

        // URL is authoritative in browsers and WebViews.
        val urlLabel = resolveFromUrl(url)
        if (urlLabel != null) {
            return urlLabel
        }

        // Activity class disambiguates features hosted inside the Google app (e.g. Gemini / Robin).
        val activityLabel = resolveFromActivityClass(packageName, activityClassName)
        if (activityLabel != null) {
            return activityLabel
        }

        // Dedicated native Google apps keep their exact package label (only Drive can refine to Folder).
        if (pkgLabel != null && !isGenericOrBrowserPackage(packageName)) {
            return pkgLabel
        }

        // Inside Google Drive itself, refine to "Google Drive Folder" when browsing a folder view.
        if (lowerPkg == "com.google.android.apps.docs") {
            val sample = visibleTexts.take(15).map { it.trim().lowercase(Locale.US) }.filter { it.isNotBlank() }
            if (sample.any { line -> folderHints.any { hint -> line == hint || line.contains(hint) } }) {
                return "Google Drive Folder"
            }
            return pkgLabel ?: "Google Drive"
        }

        // For browsers and Google Search (plus generic WebViews), inspect only the top toolbar title lines
        // and NEVER treat "Ask Gemini" shortcut chips as the active app name.
        val shouldInspectTitle = isGenericOrBrowserPackage(packageName) ||
            fallbackLabel.equals("Google", ignoreCase = true) ||
            lowerPkg.contains("webview")

        if (shouldInspectTitle) {
            val textLabel = resolveFromTitleTexts(visibleTexts, lowerPkg)
            if (textLabel != null) return textLabel
        }

        return pkgLabel ?: fallbackLabel
    }

    /**
     * Disambiguates Gemini / Assistant experiences hosted inside the Google app
     * (`com.google.android.googlequicksearchbox`) using the Android Activity class name so
     * Chrome's "Ask Gemini" shortcut never triggers a false "Gemini" label.
     */
    fun resolveFromActivityClass(
        packageName: String?,
        activityClassName: String?,
    ): String? {
        val pkg = packageName?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
        val cls = activityClassName?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
        if (pkg == "com.google.android.googlequicksearchbox") {
            return when {
                cls.contains(".robin") || cls.contains("robin.") ||
                    cls.contains("gemini") || cls.contains(".bard") || cls.contains("bard.") -> "Gemini"
                cls.contains("assistant.surfaces.voice") && !cls.contains("search") -> "Google Assistant"
                else -> null
            }
        }
        if (pkg == "com.google.android.apps.bard" || pkg == "com.google.android.apps.gemini") {
            return "Gemini"
        }
        return null
    }

    fun resolveFromUrl(rawUrl: String?): String? {
        val url = rawUrl?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
        return when {
            url.contains("aistudio.google.com") -> "Google AI Studio"
            url.contains("gemini.google.com") || url.contains("bard.google.com") -> "Gemini"
            url.contains("notebooklm.google.com") -> "NotebookLM"
            url.contains("colab.research.google.com") -> "Google Colab"
            url.contains("docs.google.com/presentation") -> "Google Slides"
            url.contains("docs.google.com/document") -> "Google Docs"
            url.contains("docs.google.com/spreadsheets") -> "Google Sheets"
            url.contains("docs.google.com/forms") -> "Google Forms"
            url.contains("docs.google.com/drawings") -> "Google Drawings"
            url.contains("drive.google.com/drive/folders") ||
                url.contains("drive.google.com/drive/my-drive") ||
                url.contains("drive.google.com/drive/shared-with-me") -> "Google Drive Folder"
            url.contains("drive.google.com") -> "Google Drive"
            url.contains("console.cloud.google.com") -> "Google Cloud"
            url.contains("console.firebase.google.com") -> "Firebase"
            url.contains("mail.google.com") -> "Gmail"
            url.contains("photos.google.com") -> "Google Photos"
            url.contains("maps.google.com") || url.contains("google.com/maps") -> "Google Maps"
            url.contains("keep.google.com") -> "Google Keep"
            url.contains("calendar.google.com") -> "Google Calendar"
            url.contains("meet.google.com") -> "Google Meet"
            url.contains("classroom.google.com") -> "Google Classroom"
            url.contains("translate.google.com") -> "Google Translate"
            url.contains("sites.google.com") -> "Google Sites"
            url.contains("fonts.google.com") -> "Google Fonts"
            url.contains("news.google.com") -> "Google News"
            url.contains("stitch.withgoogle.com") -> "Google Stitch"
            url.contains("labs.google") -> "Google Labs"
            url.contains("music.youtube.com") -> "YouTube Music"
            url.contains("studio.youtube.com") -> "YouTube Studio"
            else -> null
        }
    }

    private fun resolveFromTitleTexts(visibleTexts: List<String>, lowerPkg: String): String? {
        if (visibleTexts.isEmpty()) return null
        // Only check the first 3 non-empty lines (toolbar / page title) so homepage shortcuts
        // like "Ask Gemini", Discover cards, or article snippets NEVER override Chrome or Google.
        val titles = visibleTexts
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.isNotBlank() }
            .take(3)
        if (titles.isEmpty()) return null

        for (t in titles) {
            when {
                t == "google ai studio" || t.startsWith("google ai studio ") ||
                    t.startsWith("google ai studio -") || t.startsWith("google ai studio |") ||
                    t.contains("aistudio.google.com") -> return "Google AI Studio"
                t == "notebooklm" || t.startsWith("notebooklm ") || t.startsWith("notebooklm -") -> return "NotebookLM"
                t == "google colab" || t.startsWith("google colab ") || t == "colaboratory" -> return "Google Colab"
                t == "google slides" || t.startsWith("google slides ") || t.endsWith(" - google slides") -> return "Google Slides"
                t == "google sheets" || t.startsWith("google sheets ") || t.endsWith(" - google sheets") -> return "Google Sheets"
                t == "google docs" || t.startsWith("google docs ") || t.endsWith(" - google docs") -> return "Google Docs"
                t == "google forms" || t.startsWith("google forms ") || t.endsWith(" - google forms") -> return "Google Forms"
                t == "firebase console" || t.endsWith(" - firebase console") -> return "Firebase"
                t == "google cloud console" || t == "google cloud" -> return "Google Cloud"
                t == "google classroom" -> return "Google Classroom"
                t == "google meet" -> return "Google Meet"
                t == "google keep" -> return "Google Keep"
                t == "google calendar" -> return "Google Calendar"
                t == "google maps" -> return "Google Maps"
                t == "google photos" -> return "Google Photos"
                t == "google translate" -> return "Google Translate"
                t == "google drive" && lowerPkg != "com.google.android.googlequicksearchbox" -> return "Google Drive"
                t == "google folder" -> return "Google Drive Folder"
            }
        }
        return null
    }

    /** Extracts a likely Drive folder name from visible toolbar lines when browsing a Google Drive folder. */
    fun extractFolderName(visibleTexts: List<String>): String? {
        val noise = setOf(
            "google drive", "drive", "my drive", "shared with me", "home", "starred", "files",
            "search in drive", "search", "new", "more options", "back", "navigate up", "sort by",
        )
        return visibleTexts.take(12)
            .map { it.trim() }
            .firstOrNull { line ->
                line.length in 2..60 && line.lowercase(Locale.US) !in noise && !line.contains("http")
            }
    }
}

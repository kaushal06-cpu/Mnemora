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
        "com.google.android.apps.bard" to "Gemini",
        "com.google.android.apps.docs.editors.slides" to "Google Slides",
        "com.google.android.apps.docs.editors.docs" to "Google Docs",
        "com.google.android.apps.docs.editors.sheets" to "Google Sheets",
        "com.google.android.apps.docs" to "Google Drive",
        "com.google.android.apps.photos" to "Google Photos",
        "com.google.android.gm" to "Gmail",
        "com.google.android.apps.maps" to "Google Maps",
        "com.google.android.keep" to "Google Keep",
        "com.google.android.calendar" to "Google Calendar",
        "com.google.android.apps.tachyon" to "Google Meet",
        "com.google.android.apps.classroom" to "Google Classroom",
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
        "com.google.android.deskclock" to "Clock",
        "com.google.android.calculator" to "Calculator",
    )

    private val genericGooglePackages = setOf(
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.docs",
        "com.google.android.apps.bard",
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
     * Resolves the most specific Google / web tool label using package name, URL, and visible screen cues.
     * Returns null when no refinement beyond [fallbackLabel] is found.
     */
    fun resolveExactLabel(
        packageName: String?,
        fallbackLabel: String,
        url: String? = null,
        visibleTexts: List<String> = emptyList(),
    ): String {
        val pkgLabel = labelForPackage(packageName)
        val urlLabel = resolveFromUrl(url)
        if (urlLabel != null) {
            if (urlLabel == "Google Drive Folder") return "Google Drive Folder"
            return urlLabel
        }

        val lowerPkg = packageName?.lowercase(Locale.US).orEmpty()
        val shouldInspectText = isGenericOrBrowserPackage(packageName) ||
            fallbackLabel.equals("Google", ignoreCase = true) ||
            fallbackLabel.equals("Google Drive", ignoreCase = true) ||
            lowerPkg.contains("google") ||
            lowerPkg.contains("webview")

        if (shouldInspectText) {
            val textLabel = resolveFromTexts(visibleTexts, lowerPkg)
            if (textLabel != null) return textLabel
        }

        return pkgLabel ?: fallbackLabel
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

    private fun resolveFromTexts(visibleTexts: List<String>, lowerPkg: String): String? {
        if (visibleTexts.isEmpty()) return null
        val sample = visibleTexts.take(30).map { it.trim().lowercase(Locale.US) }.filter { it.isNotBlank() }
        val joined = sample.joinToString(" | ")
        return when {
            joined.contains("google ai studio") || joined.contains("aistudio.google.com") ||
                sample.any { it == "ai studio" || it.startsWith("ai studio ") } -> "Google AI Studio"
            joined.contains("notebooklm") -> "NotebookLM"
            joined.contains("google colab") -> "Google Colab"
            joined.contains("google slides") || sample.any { it == "slides" && lowerPkg.contains("docs") } -> "Google Slides"
            joined.contains("google sheets") || sample.any { it == "sheets" && lowerPkg.contains("docs") } -> "Google Sheets"
            joined.contains("google docs") || sample.any { it == "docs" && lowerPkg.contains("docs") } -> "Google Docs"
            joined.contains("google forms") -> "Google Forms"
            joined.contains("firebase console") -> "Firebase"
            joined.contains("google cloud") -> "Google Cloud"
            joined.contains("google classroom") -> "Google Classroom"
            joined.contains("google meet") -> "Google Meet"
            joined.contains("google keep") -> "Google Keep"
            joined.contains("google calendar") -> "Google Calendar"
            joined.contains("google maps") -> "Google Maps"
            joined.contains("google photos") -> "Google Photos"
            joined.contains("google translate") -> "Google Translate"
            joined.contains("google gemini") || sample.any {
                it == "gemini" || it.startsWith("ask gemini") || it.startsWith("gemini ")
            } -> "Gemini"
            (lowerPkg == "com.google.android.apps.docs" || joined.contains("google drive")) &&
                sample.any { line -> folderHints.any { hint -> line == hint || line.contains(hint) } } -> "Google Drive Folder"
            joined.contains("google drive") -> "Google Drive"
            joined.contains("google folder") -> "Google Drive Folder"
            else -> null
        }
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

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
        "com.chrome.canary" to "Chrome",
        "com.google.android.googlequicksearchbox" to "Google",
        "com.google.android.apps.searchlite" to "Google Go",
        "com.google.android.apps.bard" to "Gemini",
        "com.google.android.apps.gemini" to "Gemini",
        "com.google.android.apps.googleassistant" to "Google Assistant",
        "com.google.android.apps.labs.language.tailwind" to "NotebookLM",
        "com.google.android.apps.docs.editors.slides" to "Google Slides",
        "com.google.android.apps.docs.editors.punch" to "Google Slides",
        "com.google.android.apps.docs.editors.docs" to "Google Docs",
        "com.google.android.apps.docs.editors.kix" to "Google Docs",
        "com.google.android.apps.docs.editors.sheets" to "Google Sheets",
        "com.google.android.apps.docs.editors.trix" to "Google Sheets",
        "com.google.android.apps.docs.editors.forms" to "Google Forms",
        "com.google.android.apps.docs" to "Google Drive",
        "com.google.android.apps.photos" to "Google Photos",
        "com.google.android.gm" to "Gmail",
        "com.google.android.apps.maps" to "Google Maps",
        "com.google.android.keep" to "Google Keep",
        "com.google.android.calendar" to "Google Calendar",
        "com.google.android.apps.tachyon" to "Google Meet",
        "com.google.android.apps.meetings" to "Google Meet",
        "com.google.android.apps.dynamite" to "Google Chat",
        "com.google.android.apps.classroom" to "Google Classroom",
        "com.google.android.apps.tasks" to "Google Tasks",
        "com.google.android.apps.fitness" to "Google Fit",
        "com.google.android.apps.chromecast.app" to "Google Home",
        "com.google.android.apps.subscriptions.red" to "Google One",
        "com.google.android.apps.googleone" to "Google One",
        "com.google.android.apps.cloudconsole" to "Google Cloud",
        "com.google.android.apps.nbu.files" to "Files by Google",
        "com.google.android.apps.translate" to "Google Translate",
        "com.google.android.apps.podcasts" to "Google Podcasts",
        "com.google.android.apps.books" to "Google Play Books",
        "com.google.android.videos" to "Google TV",
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.google.android.apps.youtube.creator" to "YouTube Studio",
        "com.google.android.apps.youtube.kids" to "YouTube Kids",
        "com.google.android.apps.adm" to "Find My Device",
        "com.google.android.apps.magazines" to "Google News",
        "com.google.android.contacts" to "Google Contacts",
        "com.google.android.apps.messaging" to "Google Messages",
        "com.google.android.dialer" to "Phone by Google",
        "com.google.android.apps.walletnfcrel" to "Google Wallet",
        "com.google.android.apps.nbu.paisa.user" to "Google Pay",
        "com.google.android.apps.authenticator2" to "Google Authenticator",
        "com.google.android.apps.wellbeing" to "Digital Wellbeing",
        "com.google.android.inputmethod.latin" to "Gboard",
        "com.google.android.apps.pixel.agent" to "Pixel Screenshots",
        "com.google.ar.lens" to "Google Lens",
        "com.google.android.apps.lens" to "Google Lens",
        "com.google.android.apps.earth" to "Google Earth",
        "com.google.android.apps.culturalinstitute" to "Google Arts & Culture",
        "com.google.android.play.games" to "Google Play Games",
        "com.google.android.apps.chromeremotedesktop" to "Chrome Remote Desktop",
        "com.niksoftware.snapseed" to "Snapseed",
        "com.google.android.apps.projection.gearhead" to "Android Auto",
        "com.google.android.apps.subscriptions.backup" to "Google One",
        "com.android.vending" to "Google Play Store",
        "com.google.android.deskclock" to "Clock",
        "com.google.android.calculator" to "Calculator",
    )

    private val genericGooglePackages = setOf(
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.searchlite",
        "com.google.android.apps.docs",
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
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
            url.contains("aistudio.google.") -> "Google AI Studio"
            url.contains("gemini.google.") || url.contains("bard.google.") -> "Gemini"
            url.contains("notebooklm.google.") -> "NotebookLM"
            url.contains("colab.research.google.") || url.contains("colab.google") -> "Google Colab"
            url.contains("firebase.studio") || url.contains("idx.google.com") -> "Firebase Studio"
            url.contains("console.firebase.google.") -> "Firebase"
            url.contains("console.cloud.google.") || url.contains("cloud.google.com") -> "Google Cloud"
            url.contains("script.google.com") -> "Google Apps Script"
            url.contains("docs.google.com/presentation") || url.contains("slides.new") -> "Google Slides"
            url.contains("docs.google.com/document") || url.contains("docs.new") -> "Google Docs"
            url.contains("docs.google.com/spreadsheets") || url.contains("sheets.new") -> "Google Sheets"
            url.contains("docs.google.com/forms") || url.contains("forms.new") -> "Google Forms"
            url.contains("docs.google.com/drawings") -> "Google Drawings"
            url.contains("drive.google.com/drive/folders") ||
                url.contains("drive.google.com/drive/my-drive") ||
                url.contains("drive.google.com/drive/shared-with-me") -> "Google Drive Folder"
            url.contains("drive.google.com") -> "Google Drive"
            url.contains("files.google.com") -> "Files by Google"
            url.contains("mail.google.com") -> "Gmail"
            url.contains("chat.google.com") -> "Google Chat"
            url.contains("photos.google.com") -> "Google Photos"
            url.contains("maps.google.") || url.contains("google.com/maps") || url.contains("goo.gl/maps") -> "Google Maps"
            url.contains("keep.google.com") || url.contains("keep.new") -> "Google Keep"
            url.contains("calendar.google.com") || url.contains("cal.new") -> "Google Calendar"
            url.contains("meet.google.com") || url.contains("meet.new") -> "Google Meet"
            url.contains("classroom.google.com") -> "Google Classroom"
            url.contains("translate.google.") -> "Google Translate"
            url.contains("scholar.google.") -> "Google Scholar"
            url.contains("trends.google.") -> "Google Trends"
            url.contains("flights.google.") || url.contains("google.com/travel/flights") -> "Google Flights"
            url.contains("finance.google.") || url.contains("google.com/finance") -> "Google Finance"
            url.contains("analytics.google.com") -> "Google Analytics"
            url.contains("ads.google.com") -> "Google Ads"
            url.contains("developers.google.com") -> "Google Developers"
            url.contains("play.google.com") -> "Google Play Store"
            url.contains("workspace.google.com") -> "Google Workspace"
            url.contains("sites.google.com") -> "Google Sites"
            url.contains("fonts.google.com") -> "Google Fonts"
            url.contains("news.google.com") -> "Google News"
            url.contains("stitch.withgoogle.com") -> "Google Stitch"
            url.contains("labs.google") -> "Google Labs"
            url.contains("music.youtube.com") -> "YouTube Music"
            url.contains("studio.youtube.com") -> "YouTube Studio"
            url.contains("kids.youtube.com") -> "YouTube Kids"
            url.contains("one.google.com") -> "Google One"
            url.contains("lens.google.") -> "Google Lens"
            url.contains("earth.google.") -> "Google Earth"
            url.contains("books.google.") -> "Google Play Books"
            url.contains("podcasts.google.") -> "Google Podcasts"
            url.contains("artsandculture.google.") -> "Google Arts & Culture"
            url.contains("remotedesktop.google.") -> "Chrome Remote Desktop"
            url.contains("passwords.google.") -> "Google Password Manager"
            url.contains("contacts.google.") -> "Google Contacts"
            url.contains("messages.google.") -> "Google Messages"
            url.contains("tasks.google.") -> "Google Tasks"
            url.contains("vids.google.") -> "Google Vids"
            url.contains("projectidx.google.") -> "Firebase Studio"
            url.contains("myaccount.google.") -> "Google Account"
            url.contains("takeout.google.") -> "Google Takeout"
            url.contains("tv.google") -> "Google TV"
            else -> null
        }
    }

    private val browserChromeNoise = setOf(
        "close", "share", "more options", "home", "new tab", "tabs", "switch or close tabs",
        "back", "forward", "reload", "refresh", "search or type web address",
        "search or type url", "open in chrome", "open in browser", "menu", "bookmarks",
        "downloads", "history", "site information", "view site information", "voice search",
        "google lens", "translate", "copy link", "edit", "done", "cancel",
    )

    private val pureTabCountRegex = Regex("""^\d{1,3}\+?$""")

    private fun resolveFromTitleTexts(visibleTexts: List<String>, lowerPkg: String): String? {
        if (visibleTexts.isEmpty()) return null
        // Skip browser toolbar chrome (Close, Share, More options, tab counts, etc.) and inspect
        // up to 10 meaningful top lines so real page titles like "Google AI Studio" or "Google Slides"
        // are recognized even in Custom Tabs/PWAs, while "Ask Gemini" chips and body copy are ignored.
        val titles = visibleTexts
            .map { it.trim().lowercase(Locale.US) }
            .filter {
                it.isNotBlank() &&
                    it !in browserChromeNoise &&
                    !pureTabCountRegex.matches(it) &&
                    !it.contains("ask gemini") &&
                    !it.contains("open gemini") &&
                    !it.contains("try gemini") &&
                    !it.contains("chat with gemini")
            }
            .take(10)
        if (titles.isEmpty()) return null

        for (t in titles) {
            when {
                t == "google ai studio" || t.startsWith("google ai studio ") ||
                    t.startsWith("google ai studio -") || t.startsWith("google ai studio |") ||
                    t.endsWith(" - google ai studio") || t.endsWith(" | google ai studio") ||
                    t.contains("aistudio.google.") -> return "Google AI Studio"
                t == "google gemini" || t.startsWith("google gemini ") ||
                    t.endsWith(" - google gemini") || t.endsWith(" - gemini") ||
                    t.contains("gemini.google.") -> return "Gemini"
                t == "notebooklm" || t.startsWith("notebooklm ") || t.startsWith("notebooklm -") ||
                    t.endsWith(" - notebooklm") || t.contains("notebooklm.google.") -> return "NotebookLM"
                t == "google colab" || t.startsWith("google colab ") || t == "colaboratory" ||
                    t.endsWith(" - colab") || t.contains("colab.research.google.") -> return "Google Colab"
                t == "firebase studio" || t.endsWith(" - firebase studio") -> return "Firebase Studio"
                t == "google slides" || t.startsWith("google slides ") || t.endsWith(" - google slides") ||
                    t.contains("docs.google.com/presentation") -> return "Google Slides"
                t == "google sheets" || t.startsWith("google sheets ") || t.endsWith(" - google sheets") ||
                    t.contains("docs.google.com/spreadsheets") -> return "Google Sheets"
                t == "google docs" || t.startsWith("google docs ") || t.endsWith(" - google docs") ||
                    t.contains("docs.google.com/document") -> return "Google Docs"
                t == "google forms" || t.startsWith("google forms ") || t.endsWith(" - google forms") ||
                    t.contains("docs.google.com/forms") -> return "Google Forms"
                t == "google drawings" || t.endsWith(" - google drawings") -> return "Google Drawings"
                t == "files by google" || t.startsWith("files by google ") -> return "Files by Google"
                t == "firebase console" || t.endsWith(" - firebase console") ||
                    t.contains("console.firebase.google.") -> return "Firebase"
                t == "google cloud console" || t == "google cloud" ||
                    t.endsWith(" - google cloud") -> return "Google Cloud"
                t == "google apps script" || t.endsWith(" - apps script") -> return "Google Apps Script"
                t == "google classroom" || t.endsWith(" - google classroom") -> return "Google Classroom"
                t == "google chat" || t.endsWith(" - google chat") -> return "Google Chat"
                t == "google meet" || t.endsWith(" - google meet") -> return "Google Meet"
                t == "google keep" || t.endsWith(" - google keep") -> return "Google Keep"
                t == "google calendar" || t.endsWith(" - google calendar") -> return "Google Calendar"
                t == "google maps" || t.endsWith(" - google maps") -> return "Google Maps"
                t == "google photos" || t.endsWith(" - google photos") -> return "Google Photos"
                t == "google translate" || t.endsWith(" - google translate") -> return "Google Translate"
                t == "google scholar" || t.endsWith(" - google scholar") -> return "Google Scholar"
                t == "google trends" || t.endsWith(" - google trends") -> return "Google Trends"
                t == "google flights" || t.endsWith(" - google flights") -> return "Google Flights"
                t == "google finance" || t.endsWith(" - google finance") -> return "Google Finance"
                t == "google stitch" || t.contains("stitch.withgoogle.com") -> return "Google Stitch"
                t == "google labs" || t.contains("labs.google") -> return "Google Labs"
                t == "google files" || t.startsWith("google files ") || t == "files by google" ||
                    t.contains("files.google.com") -> return "Files by Google"
                t == "google lens" || t.endsWith(" - google lens") -> return "Google Lens"
                t == "google earth" || t.endsWith(" - google earth") -> return "Google Earth"
                t == "google news" || t.endsWith(" - google news") -> return "Google News"
                t == "google messages" || t.endsWith(" - google messages") -> return "Google Messages"
                t == "google contacts" || t.endsWith(" - google contacts") -> return "Google Contacts"
                t == "google wallet" || t.endsWith(" - google wallet") -> return "Google Wallet"
                t == "google pay" || t == "gpay" -> return "Google Pay"
                t == "google one" || t.endsWith(" - google one") -> return "Google One"
                t == "google tasks" || t.endsWith(" - google tasks") -> return "Google Tasks"
                t == "google authenticator" -> return "Google Authenticator"
                t == "google play store" || t == "play store" -> return "Google Play Store"
                t == "youtube music" || t.endsWith(" - youtube music") -> return "YouTube Music"
                t == "youtube studio" || t.endsWith(" - youtube studio") -> return "YouTube Studio"
                t == "youtube kids" || t.endsWith(" - youtube kids") -> return "YouTube Kids"
                t == "ai studio" || t.endsWith(" - ai studio") -> return "Google AI Studio"
                t == "google drive" && lowerPkg != "com.google.android.googlequicksearchbox" -> return "Google Drive"
                t == "google folder" -> return "Google Drive Folder"
                t == "google workspace" -> return "Google Workspace"
            }
        }
        return null
    }

    /** True when [label] represents one of Google's products or web apps. */
    fun isGoogleFamilyLabel(label: String?): Boolean {
        val l = label?.trim()?.lowercase(Locale.US) ?: return false
        return l.startsWith("google") || l in setOf(
            "chrome", "gemini", "gmail", "notebooklm", "firebase", "firebase studio",
            "files by google", "youtube", "youtube music", "youtube studio", "youtube kids",
            "phone by google", "gboard", "android auto", "snapseed", "pixel screenshots",
            "find my device", "digital wellbeing",
        )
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

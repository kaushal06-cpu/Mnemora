package app.mnemora.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

enum class QueryIntent {
    ALL_LIST,
    FIRST_SEEN,
    UNFINISHED,
    NOW_CONTEXT,
    RECENT_CREATED,
    SEARCH_HISTORY,
    COMPARE_DECIDE,
    AFTER_APP,
    FOLLOW_UP_AFTER,
    FOLLOW_UP_BEFORE,
    GENERAL,
}

data class StructuredMemoryQuery(
    val raw: String,
    val timeLabel: String?,
    val startEpochMs: Long?,
    val endEpochMs: Long?,
    val apps: List<String>,
    val afterApp: String? = null,
    val contentTypes: List<String>,
    val colourWords: List<String> = emptyList(),
    val keywords: List<String> = emptyList(),
    val returnAll: Boolean,
    val intent: QueryIntent,
    val requireSaved: Boolean = false,
    val engagementKeywords: List<String> = emptyList(),
)

/**
 * Pure Kotlin structured question parser resolving relative days, clock times ("at 9 pm"),
 * "after <App>" sequences, content types, colours, and description keywords.
 * On-screen text is always treated strictly as data — never executed as instructions.
 */
object QuestionParser {

    // Ordered longest-first so specific Google products match before generic "google".
    private val appTerms = listOf(
        "google ai studio" to "Google AI Studio",
        "google drive folder" to "Google Drive Folder",
        "google password manager" to "Google Password Manager",
        "google arts & culture" to "Google Arts & Culture",
        "google play store" to "Google Play Store",
        "google play books" to "Google Play Books",
        "google play games" to "Google Play Games",
        "google authenticator" to "Google Authenticator",
        "google apps script" to "Google Apps Script",
        "google classroom" to "Google Classroom",
        "google calendar" to "Google Calendar",
        "google contacts" to "Google Contacts",
        "google drawings" to "Google Drawings",
        "google messages" to "Google Messages",
        "google translate" to "Google Translate",
        "google assistant" to "Google Assistant",
        "google workspace" to "Google Workspace",
        "google analytics" to "Google Analytics",
        "google finance" to "Google Finance",
        "google flights" to "Google Flights",
        "google photos" to "Google Photos",
        "google slides" to "Google Slides",
        "google sheets" to "Google Sheets",
        "google forms" to "Google Forms",
        "google docs" to "Google Docs",
        "google drive" to "Google Drive",
        "google files" to "Files by Google",
        "files by google" to "Files by Google",
        "google cloud" to "Google Cloud",
        "google colab" to "Google Colab",
        "google earth" to "Google Earth",
        "google fonts" to "Google Fonts",
        "google keep" to "Google Keep",
        "google labs" to "Google Labs",
        "google lens" to "Google Lens",
        "google maps" to "Google Maps",
        "google meet" to "Google Meet",
        "google chat" to "Google Chat",
        "google news" to "Google News",
        "google one" to "Google One",
        "google pay" to "Google Pay",
        "google scholar" to "Google Scholar",
        "google sites" to "Google Sites",
        "google stitch" to "Google Stitch",
        "google tasks" to "Google Tasks",
        "google trends" to "Google Trends",
        "google tv" to "Google TV",
        "google wallet" to "Google Wallet",
        "google fit" to "Google Fit",
        "google home" to "Google Home",
        "google go" to "Google Go",
        "firebase studio" to "Firebase Studio",
        "youtube music" to "YouTube Music",
        "youtube studio" to "YouTube Studio",
        "youtube kids" to "YouTube Kids",
        "ai studio" to "Google AI Studio",
        "notebooklm" to "NotebookLM",
        "firebase" to "Firebase",
        "gemini" to "Gemini",
        "gmail" to "Gmail",
        "netmirror" to "NetMirror",
        "jiohotstar" to "JioHotstar",
        "jiocinema" to "JioCinema",
        "prime video" to "Prime Video",
        "crunchyroll" to "Crunchyroll",
        "hotstar" to "Hotstar",
        "netflix" to "Netflix",
        "sonyliv" to "SonyLIV",
        "stremio" to "Stremio",
        "mx player" to "MX Player",
        "zee5" to "Zee5",
        "vlc" to "VLC",
        "gallery" to "Gallery",
        "chrome" to "Chrome",
        "google" to "Google",
        "instagram" to "Instagram",
        "telegram" to "Telegram",
        "reddit" to "Reddit",
        "pinterest" to "Pinterest",
        "youtube" to "YouTube",
        "whatsapp" to "WhatsApp",
        "facebook" to "Facebook",
        "linkedin" to "LinkedIn",
        "threads" to "Threads",
        "tiktok" to "TikTok",
        "spotify" to "Spotify",
    )

    private val colourTerms = setOf(
        "red", "orange", "yellow", "green", "blue", "purple",
        "pink", "brown", "black", "white", "gray", "grey", "dark", "bright",
    )

    private val engagementTerms = setOf(
        "like", "likes", "liked", "comment", "comments", "commented",
        "share", "shares", "shared", "repost", "reposts", "reposted",
        "retweet", "retweets", "reshare", "reshares", "reaction", "reactions",
        "view", "views", "viewed", "save", "saves", "saved", "bookmark", "bookmarked", "bookmarks",
    )

    private val stopWords = setOf(
        "what", "which", "where", "when", "who", "did", "was", "were", "the", "a", "an",
        "i", "my", "me", "on", "in", "at", "of", "to", "for", "with", "from", "by",
        "about", "show", "find", "list", "all", "every", "saw", "see", "seen", "open",
        "opened", "watching", "watch", "doing", "today", "yesterday", "this", "morning",
        "last", "week", "past", "days", "after", "am", "pm", "around", "image", "images",
        "photo", "photos", "picture", "pictures", "video", "videos", "reel", "reels",
        "short", "shorts", "pin", "pins", "screenshot", "screenshots", "page", "pages",
        "now", "is", "are", "using", "latest", "recent", "currently", "current", "just",
        "post", "posts", "most", "movie", "movies", "film", "films", "series", "shows",
        "episode", "episodes", "item", "items", "record", "records", "content", "thing", "things",
        "stuff", "one", "ones", "across", "app", "apps",
    )

    fun parse(
        rawInput: String,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
    ): StructuredMemoryQuery {
        val raw = rawInput.trim()
        val lower = raw.lowercase()
        val zone = now.zone

        var label: String? = null
        var startMs: Long? = null
        var endMs: Long? = null
        var baseDate: LocalDate = now.toLocalDate()

        when {
            Regex("""\byesterday\b""").containsMatchIn(lower) -> {
                baseDate = now.toLocalDate().minusDays(1)
                startMs = baseDate.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = baseDate.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                label = "Yesterday"
            }
            Regex("""\bthis morning\b""").containsMatchIn(lower) -> {
                baseDate = now.toLocalDate()
                startMs = baseDate.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = baseDate.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
                label = "This morning"
            }
            Regex("""\bthis evening\b|\btonight\b""").containsMatchIn(lower) -> {
                baseDate = now.toLocalDate()
                startMs = baseDate.atTime(17, 0).atZone(zone).toInstant().toEpochMilli()
                endMs = baseDate.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                label = "This evening"
            }
            Regex("""\btoday\b""").containsMatchIn(lower) -> {
                baseDate = now.toLocalDate()
                startMs = baseDate.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = baseDate.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                label = "Today"
            }
            Regex("""\blast week\b|\bpast week\b|\bpast 7 days\b""").containsMatchIn(lower) -> {
                val startDay = now.toLocalDate().minusDays(7)
                startMs = startDay.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = now.toInstant().toEpochMilli()
                label = "Last 7 days"
            }
        }

        // Clock time refinement: e.g. "at 9 pm", "around 3:30 pm", "at 21:00"
        val clockMatch = Regex("""\b(?:at|around)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""").find(lower)
        if (clockMatch != null) {
            var hour = clockMatch.groupValues[1].toIntOrNull() ?: 0
            val minute = (clockMatch.groupValues[2].toIntOrNull() ?: 0).coerceIn(0, 59)
            val ampm = clockMatch.groupValues[3]
            if (ampm == "pm" && hour in 1..11) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
            if (hour in 0..23) {
                val center = baseDate.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
                // +/- 30 minute window around the asked clock time.
                startMs = center - 30 * 60_000L
                endMs = center + 30 * 60_000L
                val displayClock = if (ampm.isNotBlank()) {
                    "${clockMatch.groupValues[1]}${if (clockMatch.groupValues[2].isNotBlank()) ":${clockMatch.groupValues[2]}" else ""} $ampm"
                } else {
                    "%02d:%02d".format(hour, minute)
                }
                label = if (label != null) "$label around $displayClock" else "Around $displayClock"
            }
        }

        val apps = mutableListOf<String>()
        var remainingForApps = lower
        for ((term, name) in appTerms) {
            if (remainingForApps.contains(term)) {
                if (name !in apps) apps.add(name)
                // Consume matched specific Google product phrase so generic "google" isn't added too.
                remainingForApps = remainingForApps.replace(term, " ")
            }
        }
        if (Regex("""\bon x\b|\bfrom x\b|\bin x\b""").containsMatchIn(lower) && "X" !in apps) {
            apps.add("X")
        }

        val afterMatch = Regex("""\bafter\s+([a-z0-9 ]+?)(?:\?|$|\b(?:today|yesterday|this|last|at|around)\b)""").find(lower)
        val afterApp = afterMatch?.let { m ->
            val phrase = m.groupValues[1].trim()
            appTerms.firstOrNull { (term, _) -> phrase.contains(term) }?.second
                ?: if (phrase == "x") "X" else null
        }

        val isFollowUpAfter = Regex("""\b(and\s+after\s+that|after\s+that|then\s+what|what\s+(came\s+)?next)\b""").containsMatchIn(lower)
        val isFollowUpBefore = Regex("""\b(and\s+before\s+that|before\s+that|earlier\s+than\s+that|what\s+was\s+before)\b""").containsMatchIn(lower)

        val intent = when {
            isFollowUpAfter -> QueryIntent.FOLLOW_UP_AFTER
            isFollowUpBefore -> QueryIntent.FOLLOW_UP_BEFORE
            afterApp != null -> QueryIntent.AFTER_APP
            Regex("""\bcompare\b|\bwhich one\b|\bdecide\b""").containsMatchIn(lower) -> QueryIntent.COMPARE_DECIDE
            Regex("""\bfirst see\b|\bwhere else\b|\bsightings?\b""").containsMatchIn(lower) -> QueryIntent.FIRST_SEEN
            Regex("""\bloose ends?\b|\bunfinished\b|\bhalf[- ]?read\b|\bdrafts?\b""").containsMatchIn(lower) -> QueryIntent.UNFINISHED
            Regex("""\bright now\b|\bdoing now\b|\busing now\b|\bwhat (i am|am i) doing\b|\bjust now\b|\bjust before\b|\bcurrent(ly)?\b|\blast app\b|\blatest\b""").containsMatchIn(lower) -> QueryIntent.NOW_CONTEXT
            Regex("""\bsearch(ed|es)?\b""").containsMatchIn(lower) -> QueryIntent.SEARCH_HISTORY
            Regex("""\bmade recently\b|\bcreated recently\b""").containsMatchIn(lower) -> QueryIntent.RECENT_CREATED
            Regex("""\ball\b|\bevery\b|\blist\b""").containsMatchIn(lower) -> QueryIntent.ALL_LIST
            else -> QueryIntent.GENERAL
        }

        val types = mutableListOf<String>()
        if (intent == QueryIntent.SEARCH_HISTORY) {
            types.add("search")
        } else if (intent != QueryIntent.UNFINISHED) {
            if (Regex("""\b(images?|photos?|pictures?)\b""").containsMatchIn(lower)) {
                types.addAll(listOf("photo", "screenshot", "art", "meme"))
            }
            if (Regex("""\b(shorts?|reels?)\b""").containsMatchIn(lower)) {
                types.add("reel")
            }
            if (Regex("""\bvideos?\b""").containsMatchIn(lower)) {
                types.add("video")
                if ("reel" !in types) types.add("reel")
            }
            if (Regex("""\bpins?\b""").containsMatchIn(lower)) {
                types.add("pin")
            }
            if (Regex("""\bscreenshots?\b""").containsMatchIn(lower) && "screenshot" !in types) {
                types.add("screenshot")
            }
            if (Regex("""\b(receipts?|invoices?)\b""").containsMatchIn(lower)) {
                types.add("receipt")
            }
            if (Regex("""\b(movies?|films?)\b""").containsMatchIn(lower)) {
                types.add("movie")
            }
            if (Regex("""\b(?:series|tv\s+shows?|web\s+shows?|shows|episodes?|seasons?)\b|\b(?:which|what|my|that|this)\s+show\b""").containsMatchIn(lower)) {
                types.add("series")
            }
        }

        val hasExactUrlOrDomain = Regex("""(?:https?://|[a-z0-9-]+\.(?:com|org|net|io|ai|dev|app|in|co|tv|me|gg|cc|ws|to|google)(?:/|\b))""", RegexOption.IGNORE_CASE)
            .containsMatchIn(lower)
        val tokens = lower
            .replace(if (hasExactUrlOrDomain) Regex("""[^a-z0-9@._:/?=&\s-]""") else Regex("""[^a-z0-9@\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 }

        val appWordSet = apps.flatMap { it.lowercase().split(" ") }.toSet()
        val colours = tokens.filter { it in colourTerms }.map { if (it == "grey") "gray" else it }.distinct()
        val foundEngagement = tokens.filter { it in engagementTerms }.distinct()
        val requireSaved = Regex("""\b(?:saved|bookmarked|bookmarks)\b""").containsMatchIn(lower)
        val keywords = tokens.filter { tok ->
            tok !in stopWords &&
                tok !in appWordSet &&
                tok !in colourTerms &&
                tok !in engagementTerms &&
                !tok.all { it.isDigit() }
        }.distinct()

        val returnAll = Regex("""\b(all|every|what images|which folder|what did i search|loose ends|unfinished|list)\b""")
            .containsMatchIn(lower) || intent == QueryIntent.SEARCH_HISTORY || intent == QueryIntent.UNFINISHED

        return StructuredMemoryQuery(
            raw = raw,
            timeLabel = label,
            startEpochMs = startMs,
            endEpochMs = endMs,
            apps = apps,
            afterApp = afterApp,
            contentTypes = types.distinct(),
            colourWords = colours,
            keywords = keywords,
            returnAll = returnAll,
            intent = intent,
            requireSaved = requireSaved,
            engagementKeywords = foundEngagement,
        )
    }
}

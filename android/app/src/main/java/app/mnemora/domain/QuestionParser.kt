package app.mnemora.domain

import java.time.DayOfWeek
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
    BEFORE_APP,
    FOLLOW_UP_AFTER,
    FOLLOW_UP_BEFORE,
    COUNT_SUMMARY,
    TIME_SPENT,
    FIRST_ACTIVITY,
    TOP_APPS,
    TOP_CREATORS,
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
    val beforeApp: String? = null,
    val exactPhrases: List<String> = emptyList(),
    val accounts: List<String> = emptyList(),
    val excludedKeywords: List<String> = emptyList(),
    val directLinksOnly: Boolean = false,
    val topLimit: Int? = null,
    val sortOldestFirst: Boolean = false,
)

/**
 * Pure Kotlin structured question parser resolving relative days, weekday names, date literals,
 * time ranges ("between 2 pm and 4 pm"), clock times ("at 9 pm"), exact "quoted phrases",
 * "@account" filters, exclusions ("without X"), "after/before <App>" sequences, counts,
 * time-spent analytics, top apps/creators, content types, colours, and keywords.
 *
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
        "prime video" to "Prime Video",
        "mx player" to "MX Player",
        "notebooklm" to "NotebookLM",
        "perplexity" to "Perplexity",
        "crunchyroll" to "Crunchyroll",
        "jiohotstar" to "JioHotstar",
        "jiocinema" to "JioCinema",
        "instagram" to "Instagram",
        "pinterest" to "Pinterest",
        "snapchat" to "Snapchat",
        "telegram" to "Telegram",
        "whatsapp" to "WhatsApp",
        "facebook" to "Facebook",
        "linkedin" to "LinkedIn",
        "flipkart" to "Flipkart",
        "firebase" to "Firebase",
        "netmirror" to "NetMirror",
        "youtube" to "YouTube",
        "threads" to "Threads",
        "twitter" to "X",
        "spotify" to "Spotify",
        "discord" to "Discord",
        "hotstar" to "Hotstar",
        "netflix" to "Netflix",
        "sonyliv" to "SonyLIV",
        "stremio" to "Stremio",
        "firefox" to "Firefox",
        "chatgpt" to "ChatGPT",
        "gallery" to "Gallery",
        "reddit" to "Reddit",
        "tiktok" to "TikTok",
        "chrome" to "Chrome",
        "gemini" to "Gemini",
        "google" to "Google",
        "github" to "GitHub",
        "notion" to "Notion",
        "claude" to "Claude",
        "amazon" to "Amazon",
        "swiggy" to "Swiggy",
        "zomato" to "Zomato",
        "safari" to "Safari",
        "gmail" to "Gmail",
        "brave" to "Brave",
        "zee5" to "Zee5",
        "uber" to "Uber",
        "edge" to "Edge",
        "vlc" to "VLC",
    )

    private val appTermRegexes = appTerms.map { (term, name) ->
        Triple(term, Regex("""\b${Regex.escape(term)}\b"""), name)
    }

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

    private val weekdayMap = mapOf(
        "monday" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY,
    )

    private val stopWords = setOf(
        "what", "which", "where", "when", "who", "how", "did", "was", "were", "the", "a", "an",
        "i", "my", "me", "on", "in", "at", "of", "to", "for", "with", "without", "from", "by",
        "about", "show", "find", "list", "all", "every", "saw", "see", "seen", "open", "opened",
        "watching", "watch", "watched", "doing", "today", "yesterday", "this", "morning",
        "afternoon", "evening", "tonight", "night", "last", "week", "past", "month", "days",
        "day", "hour", "hours", "minute", "minutes", "ago", "after", "before", "between",
        "until", "and", "am", "pm", "around", "image", "images", "photo", "photos", "picture",
        "pictures", "video", "videos", "reel", "reels", "short", "shorts", "pin", "pins",
        "screenshot", "screenshots", "page", "pages", "now", "is", "are", "using", "used",
        "latest", "recent", "currently", "current", "just", "post", "posts", "most", "movie",
        "movies", "film", "films", "series", "shows", "episode", "episodes", "item", "items",
        "record", "records", "content", "thing", "things", "stuff", "one", "ones", "across",
        "app", "apps", "many", "much", "long", "time", "times", "spent", "spend", "total",
        "count", "only", "exact", "direct", "link", "links", "url", "urls", "except", "not",
        "creator", "creators", "channel", "channels", "account", "accounts", "top", "first",
        "earliest", "oldest", "got", "received", "sent", "have", "has", "had", "been", "being",
    )

    fun parse(
        rawInput: String,
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault()),
    ): StructuredMemoryQuery {
        val raw = rawInput.trim()

        // 1. Extract exact "quoted phrases" verbatim before punctuation stripping.
        val exactPhrases = Regex("\"([^\"]{2,100})\"")
            .findAll(raw)
            .map { it.groupValues[1].trim().lowercase() }
            .filter { it.length >= 2 }
            .distinct()
            .toList()
        val rawWithoutQuotes = raw.replace(Regex("\"[^\"]*\""), " ")
        val lower = rawWithoutQuotes.lowercase()
        val zone = now.zone

        // 2. Extract excluded keywords ("without X", "except X", "not X", "-word").
        val excluded = mutableListOf<String>()
        Regex("""\b(?:without|except|excluding)\s+([a-z0-9@_-]{2,})""").findAll(lower).forEach { m ->
            val tok = m.groupValues[1].trim()
            if (tok !in stopWords && tok.length >= 2) excluded.add(tok)
        }
        Regex("""(?:^|\s)-([a-z0-9@]{2,})""").findAll(lower).forEach { m ->
            val tok = m.groupValues[1].trim()
            if (tok !in stopWords && tok.length >= 2) excluded.add(tok)
        }
        val lowerCleanedForTokens = lower
            .replace(Regex("""\b(?:without|except|excluding)\s+[a-z0-9@_-]{2,}"""), " ")
            .replace(Regex("""(?:^|\s)-[a-z0-9@]{2,}"""), " ")

        // 3. Extract explicit @accounts / handles.
        val accounts = Regex("""@([a-z0-9._-]{2,40})""").findAll(lowerCleanedForTokens)
            .map { it.groupValues[1].lowercase().trimEnd('.', ',', '?', '!') }
            .filter { it.length >= 2 }
            .distinct()
            .toList()

        // 4. Resolve date/time window.
        var label: String? = null
        var startMs: Long? = null
        var endMs: Long? = null
        var baseDate: LocalDate = now.toLocalDate()

        val isoDateMatch = Regex("""\b(20\d{2})-(\d{2})-(\d{2})\b""").find(lower)
        val nMinutesMatch = Regex("""\b(?:last|past)\s+(\d{1,3})\s*(?:min|mins|minute|minutes)\b""").find(lower)
        val nHoursMatch = Regex("""\b(?:last|past)\s+(\d{1,2})\s*(?:hr|hrs|hour|hours)\b""").find(lower)
        val nDaysAgoMatch = Regex("""\b(\d{1,2})\s+days?\s+ago\b""").find(lower)
        val nDaysRangeMatch = Regex("""\b(?:last|past)\s+(\d{1,3})\s+days?\b""").find(lower)
        val weekdayMatch = Regex("""\b(?:on|last|this)?\s*(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""").find(lower)

        when {
            isoDateMatch != null -> {
                val y = isoDateMatch.groupValues[1].toIntOrNull()
                val mo = isoDateMatch.groupValues[2].toIntOrNull()
                val d = isoDateMatch.groupValues[3].toIntOrNull()
                if (y != null && mo in 1..12 && d in 1..31) {
                    runCatching { LocalDate.of(y, mo!!, d!!) }.getOrNull()?.let { parsedDate ->
                        baseDate = parsedDate
                        startMs = parsedDate.atStartOfDay(zone).toInstant().toEpochMilli()
                        endMs = parsedDate.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                        label = parsedDate.toString()
                    }
                }
            }
            nMinutesMatch != null -> {
                val mins = (nMinutesMatch.groupValues[1].toLongOrNull() ?: 30L).coerceIn(1L, 720L)
                endMs = now.toInstant().toEpochMilli()
                startMs = endMs - mins * 60_000L
                label = "Last $mins min"
            }
            nHoursMatch != null -> {
                val hrs = (nHoursMatch.groupValues[1].toLongOrNull() ?: 1L).coerceIn(1L, 72L)
                endMs = now.toInstant().toEpochMilli()
                startMs = endMs - hrs * 3_600_000L
                label = if (hrs == 1L) "Last hour" else "Last $hrs hours"
            }
            Regex("""\b(?:last|past)\s+hour\b""").containsMatchIn(lower) -> {
                endMs = now.toInstant().toEpochMilli()
                startMs = endMs - 3_600_000L
                label = "Last hour"
            }
            Regex("""\blast night\b""").containsMatchIn(lower) -> {
                val yest = now.toLocalDate().minusDays(1)
                startMs = yest.atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
                endMs = now.toLocalDate().atTime(5, 0).atZone(zone).toInstant().toEpochMilli()
                label = "Last night"
            }
            nDaysAgoMatch != null -> {
                val days = (nDaysAgoMatch.groupValues[1].toLongOrNull() ?: 1L).coerceIn(1L, 90L)
                baseDate = now.toLocalDate().minusDays(days)
                startMs = baseDate.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = baseDate.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                label = if (days == 1L) "Yesterday" else "$days days ago"
            }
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
            Regex("""\bthis afternoon\b""").containsMatchIn(lower) -> {
                baseDate = now.toLocalDate()
                startMs = baseDate.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
                endMs = baseDate.atTime(17, 0).atZone(zone).toInstant().toEpochMilli()
                label = "This afternoon"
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
            nDaysRangeMatch != null -> {
                val days = (nDaysRangeMatch.groupValues[1].toLongOrNull() ?: 7L).coerceIn(1L, 365L)
                val startDay = now.toLocalDate().minusDays(days)
                startMs = startDay.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = now.toInstant().toEpochMilli()
                label = "Last $days days"
            }
            Regex("""\bthis week\b""").containsMatchIn(lower) -> {
                val startDay = now.toLocalDate().with(DayOfWeek.MONDAY)
                startMs = startDay.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = now.toInstant().toEpochMilli()
                label = "This week"
            }
            Regex("""\blast week\b|\bpast week\b|\bpast 7 days\b""").containsMatchIn(lower) -> {
                val startDay = now.toLocalDate().minusDays(7)
                startMs = startDay.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = now.toInstant().toEpochMilli()
                label = "Last 7 days"
            }
            Regex("""\bthis month\b""").containsMatchIn(lower) -> {
                val startDay = now.toLocalDate().withDayOfMonth(1)
                startMs = startDay.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = now.toInstant().toEpochMilli()
                label = "This month"
            }
            Regex("""\blast month\b""").containsMatchIn(lower) -> {
                val firstPrev = now.toLocalDate().minusMonths(1).withDayOfMonth(1)
                val lastPrev = firstPrev.withDayOfMonth(firstPrev.lengthOfMonth())
                startMs = firstPrev.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = lastPrev.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                label = "Last month"
            }
            weekdayMatch != null -> {
                val targetDow = weekdayMap[weekdayMatch.groupValues[1]]
                if (targetDow != null) {
                    var candidate = now.toLocalDate()
                    if (candidate.dayOfWeek == targetDow && lower.contains("last ")) {
                        candidate = candidate.minusDays(7)
                    } else {
                        while (candidate.dayOfWeek != targetDow) {
                            candidate = candidate.minusDays(1)
                        }
                    }
                    baseDate = candidate
                    startMs = candidate.atStartOfDay(zone).toInstant().toEpochMilli()
                    endMs = candidate.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                    label = targetDow.name.lowercase().replaceFirstChar { it.uppercase() }
                }
            }
        }

        // Time range refinement: "between 2 pm and 4 pm", "from 9:30 am to 11 am"
        val rangeMatch = Regex("""\b(?:between|from)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\s+(?:and|to|-)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""").find(lower)
        if (rangeMatch != null) {
            val h1 = parseHour24(rangeMatch.groupValues[1].toIntOrNull() ?: -1, rangeMatch.groupValues[3])
            val m1 = (rangeMatch.groupValues[2].toIntOrNull() ?: 0).coerceIn(0, 59)
            val h2 = parseHour24(rangeMatch.groupValues[4].toIntOrNull() ?: -1, rangeMatch.groupValues[6])
            val m2 = (rangeMatch.groupValues[5].toIntOrNull() ?: 0).coerceIn(0, 59)
            if (h1 in 0..23 && h2 in 0..23) {
                val startT = baseDate.atTime(h1, m1).atZone(zone).toInstant().toEpochMilli()
                var endT = baseDate.atTime(h2, m2).atZone(zone).toInstant().toEpochMilli()
                if (endT < startT) endT += 24 * 3_600_000L
                startMs = startT
                endMs = endT
                val rangeLbl = "${formatClockDisplay(h1, m1)}–${formatClockDisplay(h2, m2)}"
                label = if (label != null) "$label ($rangeLbl)" else rangeLbl
            }
        } else {
            // Clock time refinement: e.g. "at 9 pm", "around 3:30 pm", "at 21:00"
            val clockMatch = Regex("""\b(?:at|around)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""").find(lower)
            if (clockMatch != null) {
                val hour = parseHour24(clockMatch.groupValues[1].toIntOrNull() ?: -1, clockMatch.groupValues[3])
                val minute = (clockMatch.groupValues[2].toIntOrNull() ?: 0).coerceIn(0, 59)
                if (hour in 0..23) {
                    val center = baseDate.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
                    // +/- 30 minute window around the asked clock time.
                    startMs = center - 30 * 60_000L
                    endMs = center + 30 * 60_000L
                    val ampm = clockMatch.groupValues[3]
                    val displayClock = if (ampm.isNotBlank()) {
                        "${clockMatch.groupValues[1]}${if (clockMatch.groupValues[2].isNotBlank()) ":${clockMatch.groupValues[2]}" else ""} $ampm"
                    } else {
                        "%02d:%02d".format(hour, minute)
                    }
                    label = if (label != null) "$label around $displayClock" else "Around $displayClock"
                }
            }
        }

        // 5. Match app names using word boundaries (longest-first so specific Google products win).
        val apps = mutableListOf<String>()
        var remainingForApps = lowerCleanedForTokens
        for ((_, regex, name) in appTermRegexes) {
            if (regex.containsMatchIn(remainingForApps)) {
                if (name !in apps) apps.add(name)
                remainingForApps = regex.replace(remainingForApps, " ")
            }
        }
        if (Regex("""\bon x\b|\bfrom x\b|\bin x\b|\bx\.com\b""").containsMatchIn(lowerCleanedForTokens) && "X" !in apps) {
            apps.add("X")
        }

        // 6. Follow-up & sequence clauses ("after <App>", "before <App>").
        val isFollowUpAfter = Regex("""\b(and\s+after\s+that|after\s+that|then\s+what|what\s+(came\s+)?next)\b""").containsMatchIn(lower)
        val isFollowUpBefore = Regex("""\b(and\s+before\s+that|before\s+that|earlier\s+than\s+that|what\s+was\s+before\s+that)\b""").containsMatchIn(lower)

        val afterMatch = if (!isFollowUpAfter) {
            Regex("""\bafter\s+([a-z0-9 ]+?)(?:\?|$|\b(?:today|yesterday|this|last|at|around|between|on)\b)""").find(lower)
        } else null
        val afterApp = afterMatch?.let { m ->
            val phrase = m.groupValues[1].trim()
            appTermRegexes.firstOrNull { (_, rx, _) -> rx.containsMatchIn(phrase) }?.third
                ?: if (phrase == "x") "X" else null
        }

        val beforeMatch = if (!isFollowUpBefore) {
            Regex("""\bbefore\s+([a-z0-9 ]+?)(?:\?|$|\b(?:today|yesterday|this|last|at|around|between|on)\b)""").find(lower)
        } else null
        val beforeApp = beforeMatch?.let { m ->
            val phrase = m.groupValues[1].trim()
            appTermRegexes.firstOrNull { (_, rx, _) -> rx.containsMatchIn(phrase) }?.third
                ?: if (phrase == "x") "X" else null
        }

        // 7. Numeric top/first/last limits ("top 5", "first 3", "last 5").
        val topLimitMatch = Regex("""\b(?:top|first|last|latest|best)\s+(\d{1,2})\b""").find(lower)
        val topLimit = topLimitMatch?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 50)
        val sortOldestFirst = Regex("""\b(?:first|earliest|oldest)\b""").containsMatchIn(lower)

        // 8. Intent classification (specific analytics & sequence intents before generic).
        val intent = when {
            isFollowUpAfter -> QueryIntent.FOLLOW_UP_AFTER
            isFollowUpBefore -> QueryIntent.FOLLOW_UP_BEFORE
            afterApp != null -> QueryIntent.AFTER_APP
            beforeApp != null -> QueryIntent.BEFORE_APP
            Regex("""\bhow long\b|\btime spent\b|\btotal time\b|\bscreen time\b|\bduration\b""").containsMatchIn(lower) -> QueryIntent.TIME_SPENT
            Regex("""\btop\s+(?:\d+\s+)?apps?\b|\bmost used apps?\b|\bfavourite apps?\b|\bfavorite apps?\b""").containsMatchIn(lower) -> QueryIntent.TOP_APPS
            Regex("""\btop\s+(?:\d+\s+)?(?:creators?|channels?|accounts?)\b|\bwho did i watch most\b|\bmost watched creators?\b""").containsMatchIn(lower) -> QueryIntent.TOP_CREATORS
            Regex("""\bhow many\b|\bcount\b|\bnumber of\b|\btotal\s+(?:reels?|videos?|items?|visits?|posts?|saved|notifications?|alerts?)\b""").containsMatchIn(lower) -> QueryIntent.COUNT_SUMMARY
            Regex("""\bfirst\s+(?:app|thing|video|reel|item)\b|\bearliest\b|\bwhat started\b""").containsMatchIn(lower) -> QueryIntent.FIRST_ACTIVITY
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
        } else if (intent != QueryIntent.UNFINISHED && intent != QueryIntent.TIME_SPENT && intent != QueryIntent.TOP_APPS) {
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
            if (Regex("""\b(?:articles?|blogs?|webpages?|pages?)\b""").containsMatchIn(lower)) {
                types.add("page")
            }
            if (Regex("""\b(?:chats?|dms?|direct messages?)\b""").containsMatchIn(lower)) {
                types.add("chat")
            }
            if (Regex("""\b(?:files?|pdfs?|documents?|docs?)\b""").containsMatchIn(lower) && "Google Docs" !in apps) {
                types.add("file")
            }
        }

        val directLinksOnly = Regex("""\b(?:with\s+(?:exact\s+|direct\s+)?links?|exact\s+links?|direct\s+links?|only\s+links?)\b""")
            .containsMatchIn(lower)

        val hasExactUrlOrDomain = Regex("""(?:https?://|[a-z0-9-]+\.(?:com|org|net|io|ai|dev|app|in|co|tv|me|gg|cc|ws|to|google)(?:/|\b))""", RegexOption.IGNORE_CASE)
            .containsMatchIn(lowerCleanedForTokens)
        val lowerForTokens = if (accounts.isNotEmpty()) {
            lowerCleanedForTokens.replace(Regex("""@[a-z0-9._-]{2,40}"""), " ")
        } else {
            lowerCleanedForTokens
        }
        val tokens = lowerForTokens
            .replace(if (hasExactUrlOrDomain) Regex("""[^a-z0-9@._:/?=&\s-]""") else Regex("""[^a-z0-9@\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.length >= 2 }

        val appWordSet = apps.flatMap { it.lowercase().split(" ") }.toSet()
        val colours = tokens.filter { it in colourTerms }.map { if (it == "grey") "gray" else it }.distinct()
        val foundEngagement = tokens.filter { it in engagementTerms }.distinct()
        val requireSaved = Regex("""\b(?:saved|bookmarked|bookmarks)\b""").containsMatchIn(lower)
        val accountTokenSet = accounts.flatMap { listOf(it, "@$it") }.toSet()
        val weekdaySet = weekdayMap.keys
        val keywords = tokens.filter { tok ->
            tok !in stopWords &&
                tok !in appWordSet &&
                tok !in colourTerms &&
                tok !in engagementTerms &&
                tok !in accountTokenSet &&
                tok !in weekdaySet &&
                !tok.startsWith("@") &&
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
            beforeApp = beforeApp,
            exactPhrases = exactPhrases,
            accounts = accounts,
            excludedKeywords = excluded.distinct(),
            directLinksOnly = directLinksOnly,
            topLimit = topLimit,
            sortOldestFirst = sortOldestFirst,
        )
    }

    private fun parseHour24(rawHour: Int, ampm: String): Int {
        if (rawHour < 0) return -1
        var h = rawHour
        if (ampm == "pm" && h in 1..11) h += 12
        if (ampm == "am" && h == 12) h = 0
        return h
    }

    private fun formatClockDisplay(hour24: Int, minute: Int): String {
        val ampm = if (hour24 >= 12) "pm" else "am"
        val h12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return if (minute == 0) "$h12 $ampm" else "$h12:%02d $ampm".format(minute)
    }
}

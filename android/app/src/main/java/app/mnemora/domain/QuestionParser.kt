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
    GENERAL,
}

data class StructuredMemoryQuery(
    val raw: String,
    val timeLabel: String?,
    val startEpochMs: Long?,
    val endEpochMs: Long?,
    val apps: List<String>,
    val contentTypes: List<String>,
    val returnAll: Boolean,
    val intent: QueryIntent,
)

/**
 * Ported pure Kotlin structured question parser resolving relative times in the phone's local time zone.
 */
object QuestionParser {

    private val appTerms = listOf(
        "google photos" to "Google Photos",
        "gallery" to "Gallery",
        "chrome" to "Chrome",
        "google" to "Google",
        "instagram" to "Instagram",
        "telegram" to "Telegram",
        "reddit" to "Reddit",
        "pinterest" to "Pinterest",
        "youtube" to "YouTube",
        "whatsapp" to "WhatsApp",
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

        when {
            Regex("""\byesterday\b""").containsMatchIn(lower) -> {
                val y = now.toLocalDate().minusDays(1)
                startMs = y.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = y.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                label = "Yesterday"
            }
            Regex("""\bthis morning\b""").containsMatchIn(lower) -> {
                val today: LocalDate = now.toLocalDate()
                startMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
                label = "This morning"
            }
            Regex("""\btoday\b""").containsMatchIn(lower) -> {
                val today = now.toLocalDate()
                startMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = today.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                label = "Today"
            }
            Regex("""\blast week\b|\bpast week\b|\bpast 7 days\b""").containsMatchIn(lower) -> {
                val startDay = now.toLocalDate().minusDays(7)
                startMs = startDay.atStartOfDay(zone).toInstant().toEpochMilli()
                endMs = now.toInstant().toEpochMilli()
                label = "Last 7 days"
            }
        }

        val apps = mutableListOf<String>()
        for ((term, name) in appTerms) {
            if (lower.contains(term)) {
                if (name == "Google" && lower.contains("google photos") && !lower.contains("search")) {
                    continue
                }
                if (name !in apps) apps.add(name)
            }
        }
        if (Regex("""\bon x\b|\bfrom x\b|\bin x\b""").containsMatchIn(lower) && "X" !in apps) {
            apps.add("X")
        }

        val intent = when {
            Regex("""\bcompare\b|\bwhich one\b|\bdecide\b""").containsMatchIn(lower) -> QueryIntent.COMPARE_DECIDE
            Regex("""\bfirst see\b|\bwhere else\b|\bsightings?\b""").containsMatchIn(lower) -> QueryIntent.FIRST_SEEN
            Regex("""\bloose ends?\b|\bunfinished\b|\bhalf[- ]?read\b|\bdrafts?\b""").containsMatchIn(lower) -> QueryIntent.UNFINISHED
            Regex("""\bright now\b|\bjust before\b|\bcurrent(ly)?\b""").containsMatchIn(lower) -> QueryIntent.NOW_CONTEXT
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
            if (Regex("""\bscreenshots?\b""").containsMatchIn(lower) && "screenshot" !in types) {
                types.add("screenshot")
            }
            if (Regex("""\b(receipts?|invoices?)\b""").containsMatchIn(lower)) {
                types.add("receipt")
            }
        }

        val returnAll = Regex("""\b(all|every|what images|which folder|what did i search|loose ends|unfinished|list)\b""")
            .containsMatchIn(lower) || intent == QueryIntent.SEARCH_HISTORY || intent == QueryIntent.UNFINISHED

        return StructuredMemoryQuery(
            raw = raw,
            timeLabel = label,
            startEpochMs = startMs,
            endEpochMs = endMs,
            apps = apps,
            contentTypes = types.distinct(),
            returnAll = returnAll,
            intent = intent,
        )
    }
}

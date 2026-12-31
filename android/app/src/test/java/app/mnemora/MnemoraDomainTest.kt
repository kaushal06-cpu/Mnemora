package app.mnemora

import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.AppSwitchSequence
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.CaptureGapRecord
import app.mnemora.domain.DayBookBuilder
import app.mnemora.domain.HashingAndSafety
import app.mnemora.domain.ImageAnalysisResult
import app.mnemora.domain.MemoryQueryAnswer
import app.mnemora.domain.MemoryQueryEngine
import app.mnemora.domain.Phase5Insights
import app.mnemora.domain.QueryIntent
import app.mnemora.domain.QuestionParser
import app.mnemora.domain.ScreenItemRecord
import app.mnemora.domain.ScreenItemRules
import app.mnemora.domain.YouTubeCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pure JVM unit tests. Test fixtures live strictly here in src/test and are never shipped.
 */
class MnemoraDomainTest {

    @Test
    fun sha256AndDHashAreDeterministic() {
        val data = "mnemora-test".encodeToByteArray()
        val h1 = HashingAndSafety.sha256Hex(data)
        val h2 = HashingAndSafety.sha256Hex(data)
        assertEquals(h1, h2)
        assertEquals(64, h1.length)

        val lum = IntArray(72) { (it % 9) * 20 }
        val d1 = HashingAndSafety.dHashFromLuminance(lum)
        assertEquals(16, d1.length)
        assertEquals(0, HashingAndSafety.hammingDistance(d1, d1))
    }

    @Test
    fun faceClusterNeverMergesAmbiguousPeople() {
        val merge = HashingAndSafety.assignFaceCluster(0.92f, 0.70f)
        assertEquals(HashingAndSafety.FaceClusterAction.MERGE, merge.action)

        val unsure = HashingAndSafety.assignFaceCluster(0.87f, 0.83f)
        assertEquals(HashingAndSafety.FaceClusterAction.UNSURE, unsure.action)

        val separate = HashingAndSafety.assignFaceCluster(0.55f, 0.40f)
        assertEquals(HashingAndSafety.FaceClusterAction.NEW_CLUSTER, separate.action)
    }

    @Test
    fun questionParserResolvesYesterdayAndReturnAll() {
        val now = ZonedDateTime.of(2026, 12, 31, 10, 0, 0, 0, ZoneId.of("UTC"))
        val q = QuestionParser.parse("What images did I open yesterday on Chrome?", now)
        assertEquals("Yesterday", q.timeLabel)
        assertTrue(q.returnAll)
        assertTrue("Chrome" in q.apps)
        assertTrue("photo" in q.contentTypes)

        val searchQ = QuestionParser.parse("What did I search on Reddit last week?", now)
        assertEquals(QueryIntent.SEARCH_HISTORY, searchQ.intent)
        assertTrue("Reddit" in searchQ.apps)
    }

    @Test
    fun appSwitchFormatterMatchesFullTimestampSpec() {
        val ts = ZonedDateTime.of(2026, 12, 31, 15, 59, 12, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals("Thursday, 31 December 2026, 3:59:12 pm", AppSwitchFormatter.formatFullTimestamp(ts, "UTC"))
        assertEquals("12 s", AppSwitchFormatter.formatDuration(12_000L))
        assertEquals("2 m 05 s", AppSwitchFormatter.formatDuration(125_000L))
        assertEquals("1 h 03 m", AppSwitchFormatter.formatDuration(3_780_000L))
    }

    @Test
    fun appSwitchSequenceKeepsOrderAndAddsNewStepOnReturn() {
        val base = 1_798_732_752_000L
        val raw = listOf(
            AppSwitchRecord("1", 0, "com.android.chrome", "Chrome", base, null, "UTC", "accessibility"),
            AppSwitchRecord("dup", 0, "com.android.chrome", "Chrome", base + 500L, null, "UTC", "usage_events"),
            AppSwitchRecord("2", 0, "com.google.android.youtube", "YouTube", base + 10_000L, null, "UTC", "accessibility"),
            AppSwitchRecord("3", 0, "com.android.chrome", "Chrome", base + 25_000L, null, "UTC", "accessibility"),
        )
        val normalized = AppSwitchSequence.normalizeAndNumber(raw)
        assertEquals(3, normalized.size)
        assertEquals(listOf(1, 2, 3), normalized.map { it.stepNumber })
        assertEquals(listOf("Chrome", "YouTube", "Chrome"), normalized.map { it.appLabel })
        assertEquals(10_000L, normalized[0].durationMs())
        assertEquals(15_000L, normalized[1].durationMs())
    }

    @Test
    fun dayBookBuildsTotalsArrowsGapsAndRelatedLinks() {
        val utc = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 31)
        val t1 = ZonedDateTime.of(2026, 12, 31, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        val t2 = t1 + 30_000L
        val t3 = t2 + 45_000L
        val records = listOf(
            AppSwitchRecord("a", 0, "com.android.chrome", "Chrome", t1, t2, "UTC", "accessibility"),
            AppSwitchRecord("b", 0, "com.google.android.youtube", "YouTube", t2, t3, "UTC", "accessibility", openedViaLink = true),
            AppSwitchRecord("c", 0, "com.android.chrome", "Chrome", t3, t3 + 20_000L, "UTC", "accessibility"),
        )
        val gaps = listOf(
            CaptureGapRecord("g1", t2 + 5_000L, t2 + 15_000L, "paused"),
        )

        val page = DayBookBuilder.build(day, records, gaps, utc)
        assertEquals(3, page.sessions.size)
        assertEquals(listOf(1, 2, 3), page.sessions.map { it.stepNumber })

        assertEquals("Chrome", page.appTotals.first().appLabel)
        assertEquals(50_000L, page.appTotals.first().totalDurationMs)
        assertEquals(2, page.appTotals.first().visitCount)

        assertEquals(2, page.arrows.size)
        assertTrue(page.arrows[0].openedViaLink)
        assertNotNull(page.arrows[1].gapBefore)
        assertEquals("paused", page.arrows[1].gapBefore?.reason)

        assertTrue(page.relatedLinks.any { it.reason.contains("Same app revisited") })
        assertTrue(page.relatedLinks.any { it.reason.contains("Opened via link") })
    }

    @Test
    fun screenItemRulesDetectSkimmedPartialUrlAndChanges() {
        assertTrue(ScreenItemRules.isSkimmed(1_000L, 3_500L))
        assertEquals(false, ScreenItemRules.isSkimmed(1_000L, 5_000L))

        assertEquals("chrome_bar", ScreenItemRules.classifyChromeUrl("https://example.com/article"))
        assertEquals("chrome_bar_partial", ScreenItemRules.classifyChromeUrl("example.com/arti…"))
        assertEquals("chrome_bar_partial", ScreenItemRules.classifyChromeUrl("example.com"))

        val sigA = ScreenItemRules.buildItemSignature("Instagram", "Sunset reel", "@alice", "Warm evening", null, null)
        val sigB = ScreenItemRules.buildItemSignature("Instagram", "City reel", "@bob", "Night lights", null, null)
        assertEquals(false, ScreenItemRules.isNewItem("com.instagram.android", sigA, "com.instagram.android", sigA))
        assertTrue(ScreenItemRules.isNewItem("com.instagram.android", sigA, "com.instagram.android", sigB))
        assertTrue(ScreenItemRules.isNewItem("com.instagram.android", sigA, "com.pinterest", sigA))
    }

    @Test
    fun browserAndYouTubeRulesWorkCorrectly() {
        assertEquals("reel", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.youtube.com/shorts/abc123"))
        assertEquals("reel", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.instagram.com/reel/xyz/"))
        assertEquals("video", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.youtube.com/watch?v=123"))
        assertEquals("pin", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.pinterest.com/pin/987/"))

        assertEquals(3_750_000L, BrowserAndLinkRules.parseIso8601DurationMs("PT1H2M30S"))
        assertEquals(45_000L, BrowserAndLinkRules.parseIso8601DurationMs("PT45S"))

        val candidates = listOf(
            YouTubeCandidate("id1", "Learn Kotlin Fast", "Channel A", 120_000L),
            YouTubeCandidate("id2", "Learn Kotlin Fast", "Channel A", 301_000L),
        )
        val best = BrowserAndLinkRules.selectBestYouTubeCandidate(candidates, "Learn Kotlin Fast", "Channel A", 300_000L)
        assertNotNull(best)
        assertEquals("id2", best?.first?.videoId)
        assertTrue(best?.second?.startsWith("matched by search") == true)

        assertEquals("https://www.instagram.com/alice/", BrowserAndLinkRules.buildOpenAccountUrl("Instagram", "@alice"))
        assertTrue(BrowserAndLinkRules.buildSearchUrl("Pinterest", "red chair")?.contains("pinterest.com/search") == true)
    }

    @Test
    fun memoryQueryEngineAnswersRealQuestions() {
        val utc = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 12, 31, 22, 0, 0, 0, utc)
        val at9pm = ZonedDateTime.of(2026, 12, 31, 21, 5, 0, 0, utc).toInstant().toEpochMilli()

        val switches = listOf(
            AppSwitchRecord("s1", 1, "org.telegram.messenger", "Telegram", at9pm - 60_000L, at9pm - 30_000L, "UTC", "accessibility"),
            AppSwitchRecord("s2", 2, "com.google.android.youtube", "YouTube", at9pm - 30_000L, at9pm + 10_000L, "UTC", "accessibility"),
        )
        val items = listOf(
            ScreenItemRecord(
                id = "yt-1", eventKind = "screen_item", contentType = "reel",
                packageName = "com.google.android.youtube", appLabel = "YouTube",
                title = "Fast Kotlin tips", caption = null, accountOrChannel = "@dev",
                folder = null, fileName = null, urlOrDeepLink = null, linkOrigin = "not_captured",
                searchWords = null, startTimeMs = at9pm, endTimeMs = at9pm + 12_000L,
                timezoneId = "UTC", sourceOrigin = "accessibility",
                uniqueImageId = "img-1", encryptedSnapshotPath = null,
                mediaDurationMs = 15_000L, mediaPositionMs = 5_000L, skimmed = false, uncertain = false,
            ),
        )
        val analyses = mapOf(
            "img-1" to ImageAnalysisResult("img-1", listOf("red", "black"), "vertical dark image, mostly red, black", true, at9pm)
        )

        val shortAns = MemoryQueryEngine.answer("Which YouTube Short was I watching at 9 pm?", switches, items, emptyList(), analyses, now)
        assertEquals(1, shortAns.matches.size)
        assertEquals("Fast Kotlin tips", shortAns.matches.first().title)

        val afterAns = MemoryQueryEngine.answer("What did I open after Telegram?", switches, items, emptyList(), analyses, now)
        assertEquals(1, afterAns.matches.size)
        assertEquals("YouTube", afterAns.matches.first().appLabel)

        val colourAns = MemoryQueryEngine.answer("the reel with a red car", switches, items, emptyList(), analyses, now)
        assertEquals(0, colourAns.matches.size) // "car" not present — never invent a match!

        val redReelAns = MemoryQueryEngine.answer("red reel", switches, items, emptyList(), analyses, now)
        assertEquals(1, redReelAns.matches.size)
    }

    @Test
    fun phase5InsightsComputeRealSummaries() {
        val utc = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 31)
        val t1 = ZonedDateTime.of(2026, 12, 31, 12, 0, 0, 0, utc).toInstant().toEpochMilli()
        val lastYearMs = ZonedDateTime.of(2025, 12, 31, 12, 0, 0, 0, utc).toInstant().toEpochMilli()

        val switches = listOf(
            AppSwitchRecord("ly", 1, "com.android.chrome", "Chrome", lastYearMs, lastYearMs + 60_000L, "UTC", "accessibility"),
            AppSwitchRecord("a", 2, "org.telegram.messenger", "Telegram", t1 - 15 * 60_000L, t1 - 12 * 60_000L, "UTC", "accessibility"),
            AppSwitchRecord("b", 3, "com.instagram.android", "Instagram", t1 - 12 * 60_000L, t1, "UTC", "accessibility", openedViaLink = true),
        )
        val items = listOf(
            ScreenItemRecord(
                id = "vid-1", eventKind = "screen_item", contentType = "video",
                packageName = "com.google.android.youtube", appLabel = "YouTube",
                title = "Long Kotlin talk", caption = null, accountOrChannel = "@kotlin",
                folder = null, fileName = null, urlOrDeepLink = "https://www.youtube.com/watch?v=1",
                linkOrigin = "browser", searchWords = "kotlin coroutines",
                startTimeMs = t1 + 1_000L, endTimeMs = t1 + 60_000L,
                timezoneId = "UTC", sourceOrigin = "browser",
                uniqueImageId = null, encryptedSnapshotPath = null,
                mediaDurationMs = 600_000L, mediaPositionMs = 120_000L, skimmed = false, uncertain = false,
            ),
            ScreenItemRecord(
                id = "pg-1", eventKind = "screen_item", contentType = "page",
                packageName = "app.mnemora", appLabel = "Mnemora Browser",
                title = "Coroutines guide", caption = null, accountOrChannel = null,
                folder = null, fileName = null, urlOrDeepLink = "https://kotlinlang.org/docs/coroutines-overview.html",
                linkOrigin = "browser", searchWords = "Kotlin Coroutines",
                startTimeMs = t1 + 2_000L, endTimeMs = t1 + 40_000L,
                timezoneId = "UTC", sourceOrigin = "browser",
                uniqueImageId = null, encryptedSnapshotPath = null,
                mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
            ),
        )
        val history = listOf(
            MemoryQueryAnswer("q1", "kotlin coroutines", "summary", emptyList(), emptyList(), t1 + 5_000L),
        )

        val cont = Phase5Insights.continueItems(items)
        assertEquals(2, cont.size)

        val chain = Phase5Insights.whatLedMeHere(t1 - 12 * 60_000L, switches)
        assertEquals("Telegram", chain.last().appLabel)

        val spells = Phase5Insights.scrollingSpells(switches)
        assertEquals(1, spells.size)
        assertEquals("Instagram", spells.first().appLabel)

        val repeated = Phase5Insights.askedAgain(history, items)
        assertEquals(1, repeated.size)
        assertEquals(3, repeated.first().count)

        val daily = Phase5Insights.dailyRecap(today, switches, items, utc)
        assertTrue(daily.detail.contains("2 app visit(s)"))
        assertTrue(daily.detail.contains("Long scrolling spells (≥10 min): 1"))

        val weekly = Phase5Insights.weeklyStory(today, switches, items, utc)
        assertTrue(weekly.detail.contains("Instagram"))

        val otd = Phase5Insights.onThisDay(today, switches, utc)
        assertNotNull(otd)
        assertTrue(otd?.title?.contains("2025") == true)
    }
}

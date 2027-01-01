package app.mnemora

import app.mnemora.capture.AppAdapterRegistry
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
import app.mnemora.domain.Phase6Insights
import app.mnemora.domain.QueryIntent
import app.mnemora.domain.QuestionParser
import app.mnemora.domain.ScreenItemRecord
import app.mnemora.domain.ScreenItemRules
import app.mnemora.domain.YouTubeCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun paymentAppsAreAlwaysExcludedByExactPackage() {
        assertTrue(AppAdapterRegistry.isAlwaysExcludedPackage("com.phonepe.app"))
        assertTrue(AppAdapterRegistry.isAlwaysExcludedPackage("com.google.android.apps.nbu.paisa.user"))
        assertTrue(AppAdapterRegistry.isAlwaysExcludedPackage("com.sbi.lotusintouch"))
        assertTrue(AppAdapterRegistry.isExcludedPackage("com.phonepe.app", emptySet()))
        assertTrue(AppAdapterRegistry.isExcludedPackage("com.google.android.apps.nbu.paisa.user", emptySet()))
        assertTrue(AppAdapterRegistry.isExcludedPackage("com.sbi.lotusintouch", emptySet()))
        assertFalse(AppAdapterRegistry.isAlwaysExcludedPackage("com.android.chrome"))
        assertTrue(AppAdapterRegistry.isExcludedPackage("com.example.privatechat", setOf("com.example.privatechat")))
    }

    @Test
    fun windowPrivacyGuardRejectsMismatchesAndExcludedWindows() {
        val excluded = { pkg: String -> AppAdapterRegistry.isExcludedPackage(pkg, setOf("com.example.secret")) }
        assertTrue(ScreenItemRules.shouldInspectWindow("com.android.chrome", "com.android.chrome", "app.mnemora", "com.gboard", excluded))
        assertFalse(ScreenItemRules.shouldInspectWindow("com.android.chrome", "com.phonepe.app", "app.mnemora", "com.gboard", excluded))
        assertFalse(ScreenItemRules.shouldInspectWindow("com.android.chrome", null, "app.mnemora", "com.gboard", excluded))
        assertFalse(ScreenItemRules.shouldInspectWindow("com.phonepe.app", "com.phonepe.app", "app.mnemora", "com.gboard", excluded))
        assertFalse(ScreenItemRules.shouldInspectWindow("com.example.secret", "com.example.secret", "app.mnemora", "com.gboard", excluded))
        assertFalse(ScreenItemRules.shouldInspectWindow("app.mnemora", "app.mnemora", "app.mnemora", "com.gboard", excluded))
        assertFalse(ScreenItemRules.shouldInspectWindow("com.gboard", "com.gboard", "app.mnemora", "com.gboard", excluded))
    }

    @Test
    fun activeItemClosesOnAppChangeIncludingExcludedApps() {
        assertTrue(ScreenItemRules.shouldCloseActiveItemOnAppChange("com.instagram.android", "com.phonepe.app", "com.gboard"))
        assertTrue(ScreenItemRules.shouldCloseActiveItemOnAppChange("com.instagram.android", "app.mnemora", "com.gboard"))
        assertTrue(ScreenItemRules.shouldCloseActiveItemOnAppChange("com.instagram.android", "com.android.chrome", "com.gboard"))
        assertFalse(ScreenItemRules.shouldCloseActiveItemOnAppChange("com.instagram.android", "com.gboard", "com.gboard"))
        assertFalse(ScreenItemRules.shouldCloseActiveItemOnAppChange("com.instagram.android", "com.android.systemui", "com.gboard"))
        assertFalse(ScreenItemRules.shouldCloseActiveItemOnAppChange("com.instagram.android", "com.instagram.android", "com.gboard"))
    }

    @Test
    fun screenOffLockGapIsNotCountedInAppDuration() {
        val t0 = 1_798_732_752_000L
        val raw = listOf(
            AppSwitchRecord("before-lock", 0, "com.android.chrome", "Chrome", t0, t0 + 60_000L, "UTC", "accessibility"),
            AppSwitchRecord("after-lock", 0, "com.android.chrome", "Chrome", t0 + 360_000L, t0 + 420_000L, "UTC", "accessibility"),
        )
        val normalized = AppSwitchSequence.normalizeAndNumber(raw)
        assertEquals(2, normalized.size)
        assertEquals(60_000L, normalized[0].durationMs())
        assertEquals(60_000L, normalized[1].durationMs())
    }

    @Test
    fun mediaAreasRankAboveSmallChromeNodes() {
        val videoScore = ScreenItemRules.nodePriorityScore("android.view.SurfaceView", 1080, 720, false, true, false)
        val containerScore = ScreenItemRules.nodePriorityScore("androidx.recyclerview.widget.RecyclerView", 1080, 1800, false, true, false)
        val buttonScore = ScreenItemRules.nodePriorityScore("android.widget.Button", 80, 80, false, false, false)
        assertTrue(videoScore > containerScore)
        assertTrue(containerScore > buttonScore)
    }

    @Test
    fun followUpsMomentsSeenBeforeOcrAndEveningSummaryWork() {
        val utc = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 31)
        val now = ZonedDateTime.of(2026, 12, 31, 20, 0, 0, 0, utc)
        val t1 = ZonedDateTime.of(2026, 12, 31, 15, 0, 0, 0, utc).toInstant().toEpochMilli()

        val switches = listOf(
            AppSwitchRecord("s1", 1, "com.android.chrome", "Chrome", t1, t1 + 60_000L, "UTC", "accessibility"),
            AppSwitchRecord("s2", 2, "com.google.android.youtube", "YouTube", t1 + 60_000L, t1 + 180_000L, "UTC", "accessibility"),
            AppSwitchRecord("s3", 3, "com.instagram.android", "Instagram", t1 + 180_000L, t1 + 240_000L, "UTC", "accessibility"),
        )
        val items = listOf(
            ScreenItemRecord(
                id = "i1", eventKind = "screen_item", contentType = "search",
                packageName = "com.google.android.googlequicksearchbox", appLabel = "Google",
                title = "Pixel camera comparison", caption = null, accountOrChannel = null,
                folder = null, fileName = null, urlOrDeepLink = null, linkOrigin = "not_captured",
                searchWords = "pixel camera", startTimeMs = t1 + 10_000L, endTimeMs = t1 + 30_000L,
                timezoneId = "UTC", sourceOrigin = "accessibility",
                uniqueImageId = "same-img", encryptedSnapshotPath = null,
                mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
            ),
            ScreenItemRecord(
                id = "i2", eventKind = "screen_item", contentType = "video",
                packageName = "com.google.android.youtube", appLabel = "YouTube",
                title = "Pixel 10 camera test", caption = null, accountOrChannel = "@tech",
                folder = null, fileName = null, urlOrDeepLink = "https://www.youtube.com/watch?v=9",
                linkOrigin = "youtube_search", searchWords = null,
                startTimeMs = t1 + 90_000L, endTimeMs = t1 + 150_000L,
                timezoneId = "UTC", sourceOrigin = "media_session",
                uniqueImageId = "same-img", encryptedSnapshotPath = null,
                mediaDurationMs = 600_000L, mediaPositionMs = 120_000L, skimmed = false, uncertain = false,
            ),
            ScreenItemRecord(
                id = "i3", eventKind = "screen_item", contentType = "reel",
                packageName = "com.instagram.android", appLabel = "Instagram",
                title = "Cooking pasta", caption = "Quick dinner", accountOrChannel = "@chef",
                folder = null, fileName = null, urlOrDeepLink = null, linkOrigin = "not_captured",
                searchWords = null, startTimeMs = t1 + 200_000L, endTimeMs = t1 + 220_000L,
                timezoneId = "UTC", sourceOrigin = "accessibility",
                uniqueImageId = "pasta-img", encryptedSnapshotPath = null,
                mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
            ),
        )
        val analyses = mapOf(
            "pasta-img" to ImageAnalysisResult(
                uniqueImageId = "pasta-img",
                dominantColours = listOf("orange"),
                description = "vertical bright image",
                uncertain = false,
                analyzedAtMs = t1 + 210_000L,
                ocrText = "basil sauce recipe",
                labels = listOf("food", "spaghetti"),
            ),
        )

        // OCR text & image labels are searchable.
        val ocrAns = MemoryQueryEngine.answer("spaghetti", switches, items, emptyList(), analyses, now)
        assertEquals(1, ocrAns.matches.size)
        assertEquals("i3", ocrAns.matches.first().id)

        // Follow-up: "and after that?" uses the previous answer's time & app.
        val firstAns = MemoryQueryEngine.answer("YouTube", switches, items, emptyList(), analyses, now)
        val followAfter = MemoryQueryEngine.answer("and after that?", switches, items, emptyList(), analyses, now, previousAnswer = firstAns)
        assertEquals(1, followAfter.matches.size)
        assertEquals("Instagram", followAfter.matches.first().appLabel)

        val followBefore = MemoryQueryEngine.answer("before that?", switches, items, emptyList(), analyses, now, previousAnswer = firstAns)
        assertEquals(1, followBefore.matches.size)
        assertEquals("Chrome", followBefore.matches.first().appLabel)

        // Moments groups Google + YouTube on matched words ("pixel", "camera"), excludes unrelated pasta reel.
        val moments = Phase6Insights.buildMoments(items, analyses)
        assertEquals(1, moments.size)
        assertTrue(moments.first().apps.containsAll(listOf("Google", "YouTube")))
        assertTrue(moments.first().reason.contains("pixel"))

        // Seen before lists the other sighting sharing "same-img".
        val sightings = Phase6Insights.seenBefore(items[0], items)
        assertEquals(1, sightings.size)
        assertEquals("i2", sightings.first().id)

        // Evening summary reports real app count and unfinished item count.
        val evening = Phase6Insights.buildEveningSummary(today, switches, items, utc)
        assertEquals(3, evening.appCount)
        assertEquals(1, evening.unfinishedCount)
        assertTrue(evening.body.contains("1 unfinished item(s)"))
    }

    @Test
    fun v5YouTubeTopThreeLinkBadgesShareParserAndWeeklyTotalsWork() {
        // Confident YouTube winner vs unsure top-3 tie
        val clearCandidates = listOf(
            YouTubeCandidate("win1", "Deep Dive Into Loom Weaving", "Craft Studio", 600_000L),
            YouTubeCandidate("alt1", "Quick Sketching", "Other Channel", 90_000L),
        )
        val clearRanked = BrowserAndLinkRules.rankYouTubeCandidates(clearCandidates, "Deep Dive Into Loom Weaving", "Craft Studio", 601_000L)
        assertTrue(clearRanked.first().isConfident)
        assertEquals("win1", clearRanked.first().candidate.videoId)

        val ambiguousCandidates = listOf(
            YouTubeCandidate("a1", "Kotlin Tips", "Dev A", 300_000L),
            YouTubeCandidate("a2", "Kotlin Tips", "Dev B", 300_000L),
            YouTubeCandidate("a3", "Kotlin Tips", "Dev C", 300_000L),
            YouTubeCandidate("a4", "Unrelated", "Other", 60_000L),
        )
        val ambRanked = BrowserAndLinkRules.rankYouTubeCandidates(ambiguousCandidates, "Kotlin Tips", null, null)
        assertEquals(3, ambRanked.size)
        assertFalse(ambRanked.first().isConfident)

        // Standardized v5 link labels
        assertEquals("exact", BrowserAndLinkRules.linkBadgeLabel("https://example.com", "browser"))
        assertEquals("exact", BrowserAndLinkRules.linkBadgeLabel("https://instagram.com/reel/abc/", "exact_share"))
        assertEquals("matched", BrowserAndLinkRules.linkBadgeLabel("https://www.youtube.com/watch?v=1", "youtube_search"))
        assertEquals("partial", BrowserAndLinkRules.linkBadgeLabel("example.com/art…", "chrome_bar_partial"))
        assertEquals("not available", BrowserAndLinkRules.linkBadgeLabel(null, "not_captured"))

        // Share > Mnemora accepts Instagram/Pinterest only
        val ig = BrowserAndLinkRules.extractShareableSocialUrl("Check this reel https://www.instagram.com/reel/XYZ123/!")
        assertEquals("Instagram", ig?.second)
        assertEquals("https://www.instagram.com/reel/XYZ123/", ig?.first)
        val pin = BrowserAndLinkRules.extractShareableSocialUrl("https://pin.it/abc123")
        assertEquals("Pinterest", pin?.second)
        assertEquals(null, BrowserAndLinkRules.extractShareableSocialUrl("https://example.com/article"))

        // Weekly totals span trailing 7 days and exclude older days
        val utc = ZoneId.of("UTC")
        val endDate = LocalDate.of(2026, 12, 31)
        val threeDaysAgo = ZonedDateTime.of(2026, 12, 28, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        val todayMs = ZonedDateTime.of(2026, 12, 31, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        val tenDaysAgo = ZonedDateTime.of(2026, 12, 21, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        val records = listOf(
            AppSwitchRecord("old", 1, "com.android.chrome", "Chrome", tenDaysAgo, tenDaysAgo + 600_000L, "UTC", "accessibility"),
            AppSwitchRecord("d1", 2, "com.android.chrome", "Chrome", threeDaysAgo, threeDaysAgo + 120_000L, "UTC", "accessibility"),
            AppSwitchRecord("d2", 3, "com.android.chrome", "Chrome", todayMs, todayMs + 180_000L, "UTC", "accessibility"),
            AppSwitchRecord("d3", 4, "com.pinterest", "Pinterest", todayMs + 180_000L, todayMs + 240_000L, "UTC", "accessibility"),
        )
        val weekly = DayBookBuilder.weeklyAppTotals(endDate, records, utc)
        assertEquals("Chrome", weekly.first().appLabel)
        assertEquals(300_000L, weekly.first().totalDurationMs)
        assertEquals(2, weekly.first().visitCount)
        assertEquals("Pinterest", weekly[1].appLabel)
    }

    @Test
    fun nowContextNoiseFilterAndInstagramParsingWork() {
        val utc = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 12, 31, 18, 45, 0, 0, utc)
        val t1 = now.minusMinutes(2).toInstant().toEpochMilli()

        val q1 = QuestionParser.parse("what I am doing now", now)
        assertEquals(QueryIntent.NOW_CONTEXT, q1.intent)
        val q2 = QuestionParser.parse("last app", now)
        assertEquals(QueryIntent.NOW_CONTEXT, q2.intent)

        val switches = listOf(
            AppSwitchRecord("s1", 1, "com.android.chrome", "Chrome", t1, null, "UTC", "accessibility"),
        )
        val ans = MemoryQueryEngine.answer("what I am doing now", switches, emptyList(), emptyList(), emptyMap(), now)
        assertTrue(ans.summary.contains("Chrome"))

        assertEquals("profile", BrowserAndLinkRules.linkBadgeLabel("https://www.instagram.com/alice/", "profile_handle"))
        assertEquals("https://www.instagram.com/stories/alice/", BrowserAndLinkRules.buildOpenAccountUrl("Instagram", "@alice", "story"))
        assertTrue(AppAdapterRegistry.isNoisyScreenItemPackage("com.android.launcher3"))
        assertFalse(AppAdapterRegistry.isNoisyScreenItemPackage("com.instagram.android"))

        val igAdapter = AppAdapterRegistry.forPackage("com.instagram.android")
        val postWithLocation = igAdapter.extract(
            visibleTexts = listOf("null", "Pointer,Page 4 of 7", "POLO FOREST", "10 photos by Pravin Mali at row 1, column 1"),
            viewIds = mapOf("com.instagram.android:id/row_feed_photo_secondary_label" to "POLO FOREST"),
        )
        assertEquals("Pravin Mali", postWithLocation.accountOrChat)
        assertEquals(null, postWithLocation.urlOrDeepLink)
        assertEquals("not_captured", postWithLocation.linkOrigin)

        val storyWithHandle = igAdapter.extract(
            visibleTexts = listOf("Send message", "alice_creates's story"),
            viewIds = mapOf("com.instagram.android:id/reel_viewer_title" to "alice_creates"),
        )
        assertEquals("story", storyWithHandle.contentType)
        assertEquals("@alice_creates", storyWithHandle.accountOrChat)
        assertEquals("https://www.instagram.com/stories/alice_creates/", storyWithHandle.urlOrDeepLink)
        assertEquals("profile_handle", storyWithHandle.linkOrigin)
    }

    @Test
    fun v6MissCountingStoryDetectionHandleStrictnessAndFlowGroupingWork() {
        val utc = ZoneId.of("UTC")
        val day = LocalDate.of(2026, 12, 31)
        val t0 = ZonedDateTime.of(2026, 12, 31, 10, 0, 0, 0, utc).toInstant().toEpochMilli()
        val prevDay = ZonedDateTime.of(2026, 12, 30, 23, 55, 0, 0, utc).toInstant().toEpochMilli()

        // Zero-node miss daily counter
        val misses = listOf(
            app.mnemora.domain.CaptureMissRecord(prevDay, "com.example.game", "GameActivity"),
            app.mnemora.domain.CaptureMissRecord(t0, "com.example.app", "WebActivity"),
            app.mnemora.domain.CaptureMissRecord(t0 + 5_000L, "com.example.app", "WebActivity"),
        )
        assertEquals(2, app.mnemora.domain.CaptureMissRules.countForDate(misses, day, utc))

        // Package name validator
        assertTrue(AppAdapterRegistry.isValidAndroidPackageName("com.whatsapp"))
        assertTrue(AppAdapterRegistry.isValidAndroidPackageName("org.telegram.messenger"))
        assertFalse(AppAdapterRegistry.isValidAndroidPackageName("bad package name"))
        assertFalse(AppAdapterRegistry.isValidAndroidPackageName("singleword"))

        // Strict handle-only URL builder rejects display names & unknown chars across ALL apps
        assertEquals(null, BrowserAndLinkRules.buildOpenAccountUrl("Instagram", "POLO FOREST"))
        assertEquals(null, BrowserAndLinkRules.buildOpenAccountUrl("Pinterest", "Design Studio"))
        assertEquals(null, BrowserAndLinkRules.buildOpenAccountUrl("YouTube", "My Channel!"))
        assertEquals(null, BrowserAndLinkRules.buildOpenAccountUrl("X", "hello world"))
        assertEquals("https://www.pinterest.com/craft_lab/", BrowserAndLinkRules.buildOpenAccountUrl("Pinterest", "@craft_lab"))

        // Instagram Story via reply_composer / "Reply to "
        val ig = AppAdapterRegistry.forPackage("com.instagram.android")
        val igStory = ig.extract(
            visibleTexts = listOf("Reply to bob.studio", "Your story"),
            viewIds = mapOf("com.instagram.android:id/reply_composer" to "Reply to bob.studio"),
        )
        assertEquals("story", igStory.contentType)

        // Pinterest Story / Idea Pin detection (never guesses a URL)
        val pin = AppAdapterRegistry.forPackage("com.pinterest")
        val pinStory = pin.extract(
            visibleTexts = listOf("Idea Pin", "Cozy pottery studio", "@clay_notes"),
            viewIds = mapOf("com.pinterest:id/story_pin_title" to "Cozy pottery studio"),
        )
        assertEquals("story", pinStory.contentType)
        assertEquals(null, pinStory.urlOrDeepLink)
        assertEquals("not_captured", pinStory.linkOrigin)

        // Flow consecutive short-switch grouping (< 10s runs collapse into one group)
        val switches = listOf(
            AppSwitchRecord("a", 1, "com.android.chrome", "Chrome", t0, t0 + 60_000L, "UTC", "accessibility"),
            AppSwitchRecord("b", 2, "com.whatsapp", "WhatsApp", t0 + 60_000L, t0 + 64_000L, "UTC", "accessibility"),
            AppSwitchRecord("c", 3, "com.instagram.android", "Instagram", t0 + 64_000L, t0 + 69_000L, "UTC", "accessibility"),
            AppSwitchRecord("d", 4, "com.google.android.youtube", "YouTube", t0 + 69_000L, t0 + 189_000L, "UTC", "accessibility"),
        )
        val grouped = DayBookBuilder.groupConsecutiveShortSwitches(switches, shortThresholdMs = 10_000L)
        assertEquals(3, grouped.size)
        assertTrue(grouped[0] is app.mnemora.domain.FlowEntry.Single)
        assertTrue(grouped[1] is app.mnemora.domain.FlowEntry.ShortGroup)
        val g = grouped[1] as app.mnemora.domain.FlowEntry.ShortGroup
        assertEquals(2, g.sessions.size)
        assertEquals(9_000L, g.totalDurationMs)
        assertTrue(grouped[2] is app.mnemora.domain.FlowEntry.Single)
    }
}


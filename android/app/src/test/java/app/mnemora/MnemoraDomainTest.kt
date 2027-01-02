package app.mnemora

import app.mnemora.capture.AppAdapterRegistry
import app.mnemora.domain.AppPinRules
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.AppSwitchSequence
import app.mnemora.domain.AppUpdateRules
import app.mnemora.domain.AutoFindCandidateChoice
import app.mnemora.domain.AutoFindMatcher
import app.mnemora.domain.AutoFindTarget
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.CaptureCompleteness
import app.mnemora.domain.CaptureCompletenessRules
import app.mnemora.domain.CaptureGapRecord
import app.mnemora.domain.ContextReconstructor
import app.mnemora.domain.DayBookBuilder
import app.mnemora.domain.EngagementMetrics
import app.mnemora.domain.EngagementMetricsRules
import app.mnemora.domain.ExactFindActionSafety
import app.mnemora.domain.ExactFindAdapterRegistry
import app.mnemora.domain.ExactFindOutcome
import app.mnemora.domain.ExactFindPipeline
import app.mnemora.domain.ExactFindScreenSnapshot
import app.mnemora.domain.ExactFindSessionLog
import app.mnemora.domain.ExactFindShortlistItem
import app.mnemora.domain.ExactFindStep
import app.mnemora.domain.GitHubReleaseAsset
import app.mnemora.domain.GoogleAppNameResolver
import app.mnemora.domain.HashingAndSafety
import app.mnemora.domain.ImageAnalysisResult
import app.mnemora.domain.IntruderAlertRecord
import app.mnemora.domain.IntruderAlertRules
import app.mnemora.domain.LocalSemanticEngine
import app.mnemora.domain.MetricCompareStatus
import app.mnemora.domain.NavigationTier
import app.mnemora.domain.MemoryQueryAnswer
import app.mnemora.domain.MemoryQueryEngine
import app.mnemora.domain.Phase5Insights
import app.mnemora.domain.Phase6Insights
import app.mnemora.domain.QueryIntent
import app.mnemora.domain.QuestionParser
import app.mnemora.domain.CapturedNotificationRecord
import app.mnemora.domain.NotificationCaptureRules
import app.mnemora.domain.RecordingAppMarker
import app.mnemora.domain.RecordingQuality
import app.mnemora.domain.ScreenItemRecord
import app.mnemora.domain.ScreenItemRules
import app.mnemora.domain.ScreenRecordingRecord
import app.mnemora.domain.ScreenRecordingRules
import app.mnemora.domain.SmartInsightsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun browserAndLinkRulesOpenExactContentAcrossApps() {
        assertEquals("reel", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.youtube.com/shorts/abc123"))
        assertEquals("reel", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.instagram.com/reel/xyz/"))
        assertEquals("video", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.youtube.com/watch?v=123"))
        assertEquals("pin", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.pinterest.com/pin/987/"))
        assertEquals("post", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.linkedin.com/posts/alice_kotlin-123"))

        assertEquals("alice_dev", BrowserAndLinkRules.strictHandleOrNull("@alice_dev"))
        assertNull(BrowserAndLinkRules.strictHandleOrNull("Alice Dev"))
        assertNull(BrowserAndLinkRules.strictHandleOrNull("123456"))

        assertEquals("https://www.instagram.com/alice/", BrowserAndLinkRules.buildOpenAccountUrl("Instagram", "@alice"))
        assertEquals("https://www.youtube.com/@kotlin", BrowserAndLinkRules.buildOpenAccountUrl("YouTube", "@kotlin"))
        assertTrue(BrowserAndLinkRules.buildSearchUrl("Pinterest", "red chair")?.contains("pinterest.com/search") == true)
        assertTrue(BrowserAndLinkRules.buildSearchUrl("YouTube", "Kotlin talk Dev")?.contains("youtube.com/results?search_query=") == true)
        assertTrue(BrowserAndLinkRules.buildSearchUrl("LinkedIn", "Alice Kotlin")?.contains("linkedin.com/search/results/all/?keywords=") == true)
        assertNull(BrowserAndLinkRules.buildSearchUrl("WhatsApp", "Mom"))

        val ytQuery = BrowserAndLinkRules.buildExactContentQuery(
            appLabel = "YouTube",
            contentType = "video",
            title = "Build fast Compose UI",
            accountOrChannel = "@AndroidDevelopers",
            caption = null,
            searchWords = null,
        )
        assertEquals("Build fast Compose UI AndroidDevelopers", ytQuery)
        assertEquals("Find exact Short in YouTube", BrowserAndLinkRules.findActionLabel("YouTube", "reel"))
        assertEquals("Find exact chat in WhatsApp", BrowserAndLinkRules.findActionLabel("WhatsApp", "chat"))
        assertEquals("Find exact post on LinkedIn", BrowserAndLinkRules.findActionLabel("LinkedIn", "post"))
        assertEquals("Find ad in Instagram", BrowserAndLinkRules.findActionLabel("Instagram", "ad"))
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
    fun linkBadgesShareParserAndWeeklyTotalsWork() {
        // Standardized link labels
        assertEquals("exact", BrowserAndLinkRules.linkBadgeLabel("https://example.com", "browser"))
        assertEquals("exact", BrowserAndLinkRules.linkBadgeLabel("https://instagram.com/reel/abc/", "exact_share"))
        assertEquals("matched", BrowserAndLinkRules.linkBadgeLabel("https://www.youtube.com/watch?v=1", "youtube_search"))
        assertEquals("partial", BrowserAndLinkRules.linkBadgeLabel("example.com/art…", "chrome_bar_partial"))
        assertEquals("not available", BrowserAndLinkRules.linkBadgeLabel(null, "not_captured"))

        // Share > Mnemora supports Instagram, Pinterest, YouTube, and LinkedIn
        val ig = BrowserAndLinkRules.extractShareableSocialUrl("Check this reel https://www.instagram.com/reel/XYZ123/!")
        assertEquals("Instagram", ig?.second)
        assertEquals("https://www.instagram.com/reel/XYZ123/", ig?.first)
        val pin = BrowserAndLinkRules.extractShareableSocialUrl("https://pin.it/abc123")
        assertEquals("Pinterest", pin?.second)
        val yt = BrowserAndLinkRules.extractShareableSocialUrl("Watch https://youtu.be/dQw4w9WgXcQ")
        assertEquals("YouTube", yt?.second)
        val li = BrowserAndLinkRules.extractShareableSocialUrl("Post https://www.linkedin.com/posts/alice_dev-123")
        assertEquals("LinkedIn", li?.second)
        assertNull(BrowserAndLinkRules.extractShareableSocialUrl("https://example.com/article"))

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

    @Test
    fun appAdaptersCaptureExactFieldsWithoutFakeUrls() {
        // YouTube video & Short + ad detection (never fabricates /watch?v= link)
        val yt = AppAdapterRegistry.forPackage("com.google.android.youtube")
        val ytVideo = yt.extract(
            visibleTexts = listOf("Mastering Coroutines", "@kotlin_official", "Subscribe"),
            viewIds = mapOf(
                "com.google.android.youtube:id/video_title" to "Mastering Coroutines",
                "com.google.android.youtube:id/channel_name" to "@kotlin_official",
            ),
        )
        assertEquals("video", ytVideo.contentType)
        assertEquals("Mastering Coroutines", ytVideo.title)
        assertEquals("@kotlin_official", ytVideo.accountOrChat)
        assertNull(ytVideo.urlOrDeepLink)
        assertNull(ytVideo.searchQuery)
        assertEquals(
            "Mastering Coroutines kotlin_official",
            BrowserAndLinkRules.buildExactContentQuery(
                appLabel = "YouTube",
                contentType = ytVideo.contentType,
                title = ytVideo.title,
                accountOrChannel = ytVideo.accountOrChat,
                caption = ytVideo.caption,
                searchWords = ytVideo.searchQuery,
            ),
        )

        val ytShort = yt.extract(
            visibleTexts = listOf("Shorts", "One-minute Compose tip", "@dev_tips"),
            viewIds = mapOf(
                "com.google.android.youtube:id/reel_player_title" to "One-minute Compose tip",
                "com.google.android.youtube:id/reel_player_channel" to "@dev_tips",
            ),
        )
        assertEquals("reel", ytShort.contentType)
        assertNull(ytShort.urlOrDeepLink)

        val ytAd = yt.extract(
            visibleTexts = listOf("Sponsored", "Try Cloud Backup", "@backup_co"),
            viewIds = mapOf("com.google.android.youtube:id/ad_badge" to "Sponsored"),
        )
        assertEquals("ad", ytAd.contentType)

        // Instagram ad detection + display name safety
        val ig = AppAdapterRegistry.forPackage("com.instagram.android")
        val igAd = ig.extract(
            visibleTexts = listOf("Paid partnership", "New running shoes drop", "@stride_lab"),
            viewIds = mapOf("com.instagram.android:id/row_feed_photo_profile_name" to "stride_lab"),
        )
        assertEquals("ad", igAd.contentType)
        assertEquals("@stride_lab", igAd.accountOrChat)
        assertEquals("https://www.instagram.com/stride_lab/", igAd.urlOrDeepLink)

        // WhatsApp contact + message snippet (never guesses wa.me phone URL)
        val wa = AppAdapterRegistry.forPackage("com.whatsapp")
        val waChat = wa.extract(
            visibleTexts = listOf("Family Group", "online", "Meet at 7pm near station"),
            viewIds = mapOf(
                "com.whatsapp:id/conversation_contact_name" to "Family Group",
                "com.whatsapp:id/message_text" to "Meet at 7pm near station",
            ),
        )
        assertEquals("chat", waChat.contentType)
        assertEquals("Family Group", waChat.accountOrChat)
        assertEquals("Meet at 7pm near station", waChat.caption)
        assertNull(waChat.urlOrDeepLink)
        assertEquals("not_captured", waChat.linkOrigin)

        // LinkedIn post & promoted ad (never fabricates post ID URL)
        val li = AppAdapterRegistry.forPackage("com.linkedin.android")
        val liPost = li.extract(
            visibleTexts = listOf("Priya Nair", "Excited to share our Android 15 migration notes"),
            viewIds = mapOf(
                "com.linkedin.android:id/feed_render_item_actor_name" to "Priya Nair",
                "com.linkedin.android:id/feed_render_item_text" to "Excited to share our Android 15 migration notes",
            ),
        )
        assertEquals("post", liPost.contentType)
        assertEquals("Priya Nair", liPost.accountOrChat)
        assertEquals("Excited to share our Android 15 migration notes", liPost.caption)
        assertNull(liPost.urlOrDeepLink)

        val liAd = li.extract(
            visibleTexts = listOf("Promoted", "Acme Tools", "Cut build times in half"),
            viewIds = emptyMap(),
        )
        assertEquals("ad", liAd.contentType)
    }

    @Test
    fun notificationCaptureRulesRedactOtpsFilterDeduplicateAndSearchInAsk() {
        val utc = ZoneId.of("UTC")
        val today = LocalDate.of(2026, 12, 31)
        val now = ZonedDateTime.of(2026, 12, 31, 14, 0, 0, 0, utc)
        val t0 = now.minusMinutes(10).toInstant().toEpochMilli()
        val yesterdayMs = now.minusDays(1).toInstant().toEpochMilli()

        // Skip rules
        assertTrue(NotificationCaptureRules.shouldSkipNotification("app.mnemora", "app.mnemora", false, false, null, { false }, "Hi", "Body", null))
        assertTrue(NotificationCaptureRules.shouldSkipNotification("com.android.systemui", "app.mnemora", false, false, null, { false }, "Hi", "Body", null))
        assertTrue(NotificationCaptureRules.shouldSkipNotification("com.whatsapp", "app.mnemora", true, false, null, { false }, "Call", "Ongoing", null))
        assertTrue(NotificationCaptureRules.shouldSkipNotification("com.whatsapp", "app.mnemora", false, true, null, { false }, "2 messages", null, null))
        assertTrue(NotificationCaptureRules.shouldSkipNotification("com.phonepe.app", "app.mnemora", false, false, null, { AppAdapterRegistry.isAlwaysExcludedPackage(it) }, "Paid", "100", null))
        assertTrue(NotificationCaptureRules.shouldSkipNotification("com.whatsapp", "app.mnemora", false, false, null, { false }, null, null, null))
        assertFalse(NotificationCaptureRules.shouldSkipNotification("com.whatsapp", "app.mnemora", false, false, "msg", { false }, "Mom", "Reach home safely", null))

        // OTP / 2FA redaction
        assertTrue(NotificationCaptureRules.containsSensitiveAuthCode("Your OTP is 482913"))
        assertTrue(NotificationCaptureRules.containsSensitiveAuthCode("Security verification code: 774122"))
        assertFalse(NotificationCaptureRules.containsSensitiveAuthCode("Mom", "Dinner at 7:30 pm"))

        val redacted = NotificationCaptureRules.sanitizeForStorage(
            title = "Login code 918273",
            text = "Do not share this OTP 918273 with anyone",
            subText = "auth@example.com",
            conversationTitle = null,
            messagesSummary = "OTP 918273",
        )
        assertTrue(redacted.isRedacted)
        assertFalse(redacted.text.orEmpty().contains("918273"))
        assertNull(redacted.messagesSummary)

        val cleanLines = NotificationCaptureRules.buildMessageLines(listOf("Alice" to "See you soon", "Bob" to "On my way"))
        assertEquals("Alice: See you soon\nBob: On my way", cleanLines)

        val key1 = NotificationCaptureRules.buildDedupKey("com.whatsapp", "k1", "Alice", "See you soon", cleanLines)
        val key2 = NotificationCaptureRules.buildDedupKey("com.whatsapp", "k1", "Alice", "See you soon", cleanLines)
        assertEquals(key1, key2)

        val n1 = CapturedNotificationRecord(
            id = "n1", packageName = "com.whatsapp", appLabel = "WhatsApp",
            title = "Alice", text = "Flight landed at gate 14", subText = null,
            conversationTitle = "Travel Group", messagesSummary = "Alice: Flight landed at gate 14",
            channelId = "messages", category = "msg", postedAtMs = t0,
            timezoneId = "UTC", dedupKey = key1, isRedacted = false,
        )
        val n2 = CapturedNotificationRecord(
            id = "n2", packageName = "org.telegram.messenger", appLabel = "Telegram",
            title = "Design Team", text = "Updated Figma link", subText = null,
            conversationTitle = null, messagesSummary = null,
            channelId = "groups", category = "msg", postedAtMs = yesterdayMs,
            timezoneId = "UTC", dedupKey = "other", isRedacted = false,
        )
        assertEquals(1, NotificationCaptureRules.countForDate(listOf(n1, n2), today, utc))
        assertEquals(1, NotificationCaptureRules.filterNotifications(listOf(n1, n2), "gate 14").size)
        assertEquals(1, NotificationCaptureRules.filterNotifications(listOf(n1, n2), "", "Telegram").size)
        assertTrue(NotificationCaptureRules.formatNotificationDetails(n1).contains("Conversation: Travel Group"))

        // Ask searches captured notifications and carries packageName
        val askAns = MemoryQueryEngine.answer(
            question = "gate 14",
            switches = emptyList(),
            items = emptyList(),
            gaps = emptyList(),
            now = now,
            notifications = listOf(n1, n2),
        )
        assertEquals(1, askAns.matches.size)
        assertEquals("notification", askAns.matches.first().contentType)
        assertEquals("com.whatsapp", askAns.matches.first().packageName)
    }

    @Test
    fun fourDigitFlowStepNumbersStayIntact() {
        val base = 1_798_732_752_000L
        val raw = (0 until 1005).map { idx ->
            val pkg = if (idx % 2 == 0) "com.android.chrome" else "com.whatsapp"
            val label = if (idx % 2 == 0) "Chrome" else "WhatsApp"
            AppSwitchRecord("s-$idx", 0, pkg, label, base + idx * 15_000L, base + (idx + 1) * 15_000L, "UTC", "accessibility")
        }
        val normalized = AppSwitchSequence.normalizeAndNumber(raw)
        assertEquals(1005, normalized.size)
        assertEquals(1000, normalized[999].stepNumber)
        assertEquals(1005, normalized.last().stepNumber)
        val grouped = DayBookBuilder.groupConsecutiveShortSwitches(normalized, shortThresholdMs = 10_000L)
        assertEquals(1005, grouped.size)
    }

    @Test
    fun sequentialRenumberingRemovesSkippedNumbersWhilePreservingIds() {
        val base = 1_798_732_752_000L
        val filtered = listOf(
            AppSwitchRecord("id-1540", 1540, "com.miui.gallery", "Albums", base, base + 4_000L, "UTC", "accessibility"),
            AppSwitchRecord("id-1542", 1542, "com.miui.gallery", "Albums", base + 5_000L, base + 7_000L, "UTC", "accessibility"),
            AppSwitchRecord("id-1545", 1545, "com.miui.gallery", "Albums", base + 8_000L, base + 13_000L, "UTC", "accessibility"),
            AppSwitchRecord("id-1549", 1549, "com.android.dialer", "Phone", base + 14_000L, base + 21_000L, "UTC", "accessibility"),
            AppSwitchRecord("id-1551", 1551, "com.android.dialer", "Phone", base + 22_000L, base + 29_000L, "UTC", "accessibility"),
        )
        val renumbered = DayBookBuilder.renumberSequentially(filtered)
        assertEquals(listOf(1, 2, 3, 4, 5), renumbered.map { it.stepNumber })
        assertEquals(listOf("id-1540", "id-1542", "id-1545", "id-1549", "id-1551"), renumbered.map { it.id })

        val grouped = DayBookBuilder.groupConsecutiveShortSwitches(renumbered, shortThresholdMs = 10_000L)
        assertEquals(1, grouped.size)
        val g = grouped.first() as app.mnemora.domain.FlowEntry.ShortGroup
        assertEquals(1, g.sessions.minOf { it.stepNumber })
        assertEquals(5, g.sessions.maxOf { it.stepNumber })
    }

    @Test
    fun canonicalUrlsVideoIdsShareExtractionAndNewAdaptersWork() {
        // Canonicalization strips tracking params while preserving IDs and normalizing mobile/short hosts
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42",
            BrowserAndLinkRules.cleanCanonicalUrl("https://youtu.be/dQw4w9WgXcQ?si=abc123&t=42"),
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc123XYZ_-&list=PL123",
            BrowserAndLinkRules.cleanCanonicalUrl("https://m.youtube.com/watch?v=abc123XYZ_-&list=PL123&feature=share&pp=xyz"),
        )
        assertEquals(
            "https://www.instagram.com/reel/C9xyz123/",
            BrowserAndLinkRules.cleanCanonicalUrl("https://instagram.com/reel/C9xyz123/?igsh=TRACKING"),
        )
        assertEquals(
            "https://www.facebook.com/permalink.php?story_fbid=12345&id=67890",
            BrowserAndLinkRules.cleanCanonicalUrl("https://m.facebook.com/permalink.php?story_fbid=12345&id=67890&mibextid=abc&fbclid=zzz"),
        )
        assertEquals(
            "https://www.reddit.com/r/androiddev/comments/abc123/compose_tips/",
            BrowserAndLinkRules.cleanCanonicalUrl("https://old.reddit.com/r/androiddev/comments/abc123/compose_tips/?utm_source=share"),
        )
        assertEquals(
            "https://x.com/kotlin/status/1234567890",
            BrowserAndLinkRules.cleanCanonicalUrl("https://twitter.com/kotlin/status/1234567890?s=20&t=abc"),
        )

        // YouTube video ID extraction across watch, shorts, youtu.be, live, embed
        assertEquals("dQw4w9WgXcQ", BrowserAndLinkRules.extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", BrowserAndLinkRules.extractYouTubeVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", BrowserAndLinkRules.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?t=12"))
        assertEquals("dQw4w9WgXcQ", BrowserAndLinkRules.extractYouTubeVideoId("https://www.youtube.com/live/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", BrowserAndLinkRules.extractYouTubeVideoId("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertNull(BrowserAndLinkRules.extractYouTubeVideoId("https://www.youtube.com/@kotlin"))

        // Share extraction across Facebook, Reddit, X, Threads, TikTok, Spotify
        assertEquals("Facebook", BrowserAndLinkRules.extractShareableSocialUrl("https://fb.watch/abc123/")?.second)
        assertEquals("Reddit", BrowserAndLinkRules.extractShareableSocialUrl("https://redd.it/xyz789")?.second)
        assertEquals("X", BrowserAndLinkRules.extractShareableSocialUrl("https://x.com/dev/status/999")?.second)
        assertEquals("Threads", BrowserAndLinkRules.extractShareableSocialUrl("https://www.threads.net/@alice/post/123")?.second)
        assertEquals("TikTok", BrowserAndLinkRules.extractShareableSocialUrl("https://www.tiktok.com/@bob/video/456")?.second)
        assertEquals("Spotify", BrowserAndLinkRules.extractShareableSocialUrl("https://open.spotify.com/track/789")?.second)
        assertNull(BrowserAndLinkRules.extractShareableSocialUrl("https://example.com/article"))

        // Manual Paste Exact Link accepts any safe web URL and canonicalizes it
        assertEquals(
            "https://example.com/article",
            BrowserAndLinkRules.extractExactAttachableUrl("Read https://example.com/article?utm_source=x"),
        )

        // Visible URL extraction ignores truncated ellipses
        assertNull(BrowserAndLinkRules.extractFirstVisibleUrl(listOf("https://www.youtube.com/watch?v=abc…"), "youtu"))
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            BrowserAndLinkRules.extractFirstVisibleUrl(listOf("Check out https://youtu.be/dQw4w9WgXcQ?si=1"), "youtu"),
        )

        // Noise stripping in exact content query
        assertEquals(
            "Compose Layout Tips AndroidDevelopers",
            BrowserAndLinkRules.buildExactContentQuery(
                appLabel = "YouTube",
                contentType = "video",
                title = "Compose Layout Tips 1.2M views 3 days ago - YouTube",
                accountOrChannel = "@AndroidDevelopers",
                caption = null,
                searchWords = null,
            ),
        )

        // New adapters + alt browsers
        val fb = AppAdapterRegistry.forPackage("com.facebook.katana")
        val fbPost = fb.extract(
            visibleTexts = listOf("Alice", "Great weekend hike up the ridge"),
            viewIds = emptyMap(),
        )
        assertEquals("Facebook", fbPost.appLabel)
        assertEquals("post", fbPost.contentType)
        assertNull(fbPost.urlOrDeepLink)

        val threads = AppAdapterRegistry.forPackage("com.instagram.barcelona")
        val thPost = threads.extract(
            visibleTexts = listOf("@alice_dev", "Shipping Kotlin 2.0 updates today"),
            viewIds = emptyMap(),
        )
        assertEquals("Threads", thPost.appLabel)
        assertEquals("https://www.threads.net/@alice_dev", thPost.urlOrDeepLink)

        val tiktok = AppAdapterRegistry.forPackage("com.zhiliaoapp.musically")
        val ttReel = tiktok.extract(
            visibleTexts = listOf("@chef_bob", "Quick five minute ramen recipe"),
            viewIds = emptyMap(),
        )
        assertEquals("TikTok", ttReel.appLabel)
        assertEquals("reel", ttReel.contentType)
        assertEquals("https://www.tiktok.com/@chef_bob", ttReel.urlOrDeepLink)

        val spotify = AppAdapterRegistry.forPackage("com.spotify.music")
        val spTrack = spotify.extract(
            visibleTexts = listOf("Night Drive", "Synthwave Artist"),
            viewIds = mapOf(
                "com.spotify.music:id/track_title" to "Night Drive",
                "com.spotify.music:id/artist" to "Synthwave Artist",
            ),
        )
        assertEquals("Spotify", spTrack.appLabel)
        assertEquals("Night Drive", spTrack.title)
        assertEquals("Synthwave Artist", spTrack.accountOrChat)

        val brave = AppAdapterRegistry.forPackage("com.brave.browser")
        val bravePage = brave.extract(
            visibleTexts = listOf("Kotlin Docs"),
            viewIds = mapOf("com.brave.browser:id/url_bar" to "https://youtu.be/dQw4w9WgXcQ?si=strip"),
        )
        assertEquals("Brave", bravePage.appLabel)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", bravePage.urlOrDeepLink)
        assertEquals("chrome_bar", bravePage.linkOrigin)
    }

    @Test
    fun appUpdateRulesValidateTagsUrlsAssetsAndChecksums() {
        assertEquals(26, AppUpdateRules.parseBuildNumberFromTag("build-26"))
        assertEquals(27, AppUpdateRules.parseBuildNumberFromTag("build-27"))
        assertEquals(42, AppUpdateRules.parseBuildNumberFromTag("v0.1.0-build-42"))
        assertNull(AppUpdateRules.parseBuildNumberFromTag("latest"))
        assertNull(AppUpdateRules.parseBuildNumberFromTag("build-0"))

        assertTrue(AppUpdateRules.isUpdateAvailable(26, 27))
        assertFalse(AppUpdateRules.isUpdateAvailable(26, 26))
        assertFalse(AppUpdateRules.isUpdateAvailable(27, 26))

        // Strict HTTPS GitHub host allowlist
        assertTrue(AppUpdateRules.isAllowedUpdateUrl("https://api.github.com/repos/kaushal06-cpu/Mnemora/releases/latest"))
        assertTrue(AppUpdateRules.isAllowedUpdateUrl("https://github.com/kaushal06-cpu/Mnemora/releases/download/build-27/app-debug.apk"))
        assertTrue(AppUpdateRules.isAllowedUpdateUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(AppUpdateRules.isAllowedUpdateUrl("https://release-assets.githubusercontent.com/github-production-release-asset/123"))
        assertFalse(AppUpdateRules.isAllowedUpdateUrl("http://github.com/kaushal06-cpu/Mnemora/releases/latest"))
        assertFalse(AppUpdateRules.isAllowedUpdateUrl("https://evil.com/app-debug.apk"))
        assertFalse(AppUpdateRules.isAllowedUpdateUrl("https://github.com.evil.com/app-debug.apk"))
        assertFalse(AppUpdateRules.isAllowedUpdateUrl("https://user@github.com/app-debug.apk"))
        assertFalse(AppUpdateRules.isAllowedUpdateUrl("https://github.com:8443/app-debug.apk"))
        assertFalse(AppUpdateRules.isAllowedUpdateUrl("javascript:alert(1)"))

        val assets = listOf(
            GitHubReleaseAsset("../evil.apk", "https://github.com/kaushal06-cpu/Mnemora/releases/download/build-27/evil.apk", 100L),
            GitHubReleaseAsset("insecure.apk", "http://github.com/kaushal06-cpu/Mnemora/releases/download/build-27/insecure.apk", 100L),
            GitHubReleaseAsset("app-debug.apk", "https://github.com/kaushal06-cpu/Mnemora/releases/download/build-27/app-debug.apk", 12_345_678L),
            GitHubReleaseAsset("app-debug.apk.sha256", "https://github.com/kaushal06-cpu/Mnemora/releases/download/build-27/app-debug.apk.sha256", 65L),
        )
        val pickedApk = AppUpdateRules.selectApkAsset(assets)
        assertEquals("app-debug.apk", pickedApk?.name)
        val pickedSha = AppUpdateRules.selectSha256Asset(assets, pickedApk!!.name)
        assertEquals("app-debug.apk.sha256", pickedSha?.name)

        val validHash = "a3f5c01234567890abcdef1234567890abcdef1234567890abcdef1234567890"
        assertEquals(validHash, AppUpdateRules.parseSha256FromAsset(validHash))
        assertEquals(validHash, AppUpdateRules.parseSha256FromAsset("$validHash  app-debug.apk\n"))
        assertNull(AppUpdateRules.parseSha256FromAsset("not-a-hash"))

        assertTrue(AppUpdateRules.verifySha256Hex(validHash, validHash.uppercase()))
        assertFalse(AppUpdateRules.verifySha256Hex(validHash, "0".repeat(64)))
        assertFalse(AppUpdateRules.verifySha256Hex("short", validHash))
    }

    @Test
    fun exactContentQueriesCopySummaryAndIntruderAlertRulesWork() {
        // WhatsApp includes BOTH profile/group name AND exact written chat snippet.
        val waQ = BrowserAndLinkRules.buildExactContentQuery(
            appLabel = "WhatsApp",
            contentType = "chat",
            title = "Family Group",
            accountOrChannel = "Family Group",
            caption = "Meet at 7pm near station gate 2",
            searchWords = null,
        )
        assertEquals("Family Group Meet at 7pm near station gate 2", waQ)

        // Instagram ad/reel/story/post include author + written caption/title (never generic "Ad by" prefix).
        val igAdQ = BrowserAndLinkRules.buildExactContentQuery(
            appLabel = "Instagram",
            contentType = "ad",
            title = "Ad by @stride_lab",
            accountOrChannel = "@stride_lab",
            caption = "New running shoes drop today",
            searchWords = null,
        )
        assertEquals("stride_lab New running shoes drop today", igAdQ)

        val igStoryQ = BrowserAndLinkRules.buildExactContentQuery(
            appLabel = "Instagram",
            contentType = "story",
            title = "Story by @alice",
            accountOrChannel = "@alice",
            caption = "Morning coffee view",
            searchWords = null,
        )
        assertEquals("alice Morning coffee view", igStoryQ)

        // Facebook & LinkedIn include author name + written post text.
        val fbQ = BrowserAndLinkRules.buildExactContentQuery(
            appLabel = "Facebook",
            contentType = "post",
            title = "Alice",
            accountOrChannel = "Alice",
            caption = "Great weekend hike up the ridge",
            searchWords = null,
        )
        assertEquals("Alice Great weekend hike up the ridge", fbQ)

        val liQ = BrowserAndLinkRules.buildExactContentQuery(
            appLabel = "LinkedIn",
            contentType = "post",
            title = "Excited to share Android 15 notes",
            accountOrChannel = "Priya Nair",
            caption = "Excited to share Android 15 notes",
            searchWords = null,
        )
        assertEquals("Priya Nair Excited to share Android 15 notes", liQ)

        // Copyable summary includes safe URL and skips unsafe schemes.
        val summarySafe = BrowserAndLinkRules.formatCopyableSummary(
            appLabel = "YouTube",
            accountOrChannel = "@AndroidDevelopers",
            title = "Compose tips",
            caption = "Compose tips",
            url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        )
        assertEquals(
            "YouTube — @AndroidDevelopers — Compose tips — https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            summarySafe,
        )
        val summaryUnsafe = BrowserAndLinkRules.formatCopyableSummary(
            appLabel = "YouTube",
            accountOrChannel = null,
            title = "Compose tips",
            caption = null,
            url = "javascript:alert(1)",
        )
        assertEquals("YouTube — Compose tips", summaryUnsafe)

        // Intruder alert rules: explicit opt-in, permission check, threshold, cooldown, pruning.
        assertFalse(IntruderAlertRules.shouldCaptureAlert(false, true, 5, null, 100_000L))
        assertFalse(IntruderAlertRules.shouldCaptureAlert(true, false, 5, null, 100_000L))
        assertFalse(IntruderAlertRules.shouldCaptureAlert(true, true, 1, null, 100_000L))
        assertTrue(IntruderAlertRules.shouldCaptureAlert(true, true, 2, null, 100_000L))
        assertFalse(IntruderAlertRules.shouldCaptureAlert(true, true, 3, 95_000L, 100_000L))
        assertTrue(IntruderAlertRules.shouldCaptureAlert(true, true, 3, 70_000L, 100_000L))

        val many = (1..40).map { idx ->
            IntruderAlertRecord("a-$idx", idx * 1_000L, "UTC", "failed_auth", 2, null)
        }
        val pruned = IntruderAlertRules.pruneAlerts(many, maxCount = 30)
        assertEquals(30, pruned.size)
        assertEquals("a-40", pruned.first().id)
        assertEquals("Biometric locked out (3 failed)", IntruderAlertRules.formatReasonLabel("lockout", 3))
    }

    @Test
    fun noisyFeedFilteringAndExactSearchQueriesWork() {
        // WhatsApp ignores status/date noise, keeps contact + written message, and leaves searchQuery null when no search was typed.
        val wa = AppAdapterRegistry.forPackage("com.whatsapp")
        val waNoisy = wa.extract(
            visibleTexts = listOf("Today", "Unread", "Pinned", "End-to-end encrypted", "Mom", "online", "Bring milk home at 8", "✓✓"),
            viewIds = mapOf(
                "com.whatsapp:id/conversation_contact_name" to "Mom",
                "com.whatsapp:id/message_text" to "Bring milk home at 8",
            ),
        )
        assertEquals("Mom", waNoisy.accountOrChat)
        assertEquals("Bring milk home at 8", waNoisy.caption)
        assertNull(waNoisy.searchQuery)
        assertEquals(
            "Mom Bring milk home at 8",
            BrowserAndLinkRules.buildExactContentQuery("WhatsApp", waNoisy.contentType, waNoisy.title, waNoisy.accountOrChat, waNoisy.caption, waNoisy.searchQuery),
        )

        // Instagram reel/ad builds exact open query without boilerplate/UI noise and leaves searchQuery null.
        val ig = AppAdapterRegistry.forPackage("com.instagram.android")
        val igNoisy = ig.extract(
            visibleTexts = listOf("Suggested for you", "Follow", "Sponsored", "Original audio", "See translation", "@coffee_roast", "Best pour-over beans in town", "1,234 likes", "View all 89 comments"),
            viewIds = mapOf(
                "com.instagram.android:id/clips_author_username" to "coffee_roast",
                "com.instagram.android:id/clips_caption" to "Best pour-over beans in town",
                "com.instagram.android:id/caption_toggle" to "Captions",
            ),
        )
        assertEquals("ad", igNoisy.contentType)
        assertEquals("@coffee_roast", igNoisy.accountOrChat)
        assertEquals("Best pour-over beans in town", igNoisy.caption)
        assertNull(igNoisy.searchQuery)
        assertEquals(
            "coffee_roast Best pour-over beans in town",
            BrowserAndLinkRules.buildExactContentQuery("Instagram", igNoisy.contentType, igNoisy.title, igNoisy.accountOrChat, igNoisy.caption, igNoisy.searchQuery),
        )

        // LinkedIn ignores "1st", "Visible to anyone", "Reposted", "see more" and leaves searchQuery null.
        val li = AppAdapterRegistry.forPackage("com.linkedin.android")
        val liNoisy = li.extract(
            visibleTexts = listOf("Reposted", "1st", "Visible to anyone", "see more", "Rohan Patel", "How we cut Android cold start time by 60%"),
            viewIds = mapOf(
                "com.linkedin.android:id/feed_render_item_actor_name" to "Rohan Patel",
                "com.linkedin.android:id/feed_render_item_text" to "How we cut Android cold start time by 60%",
            ),
        )
        assertEquals("Rohan Patel", liNoisy.accountOrChat)
        assertNull(liNoisy.searchQuery)
        assertEquals(
            "Rohan Patel How we cut Android cold start time by 60%",
            BrowserAndLinkRules.buildExactContentQuery("LinkedIn", liNoisy.contentType, liNoisy.title, liNoisy.accountOrChat, liNoisy.caption, liNoisy.searchQuery),
        )

        // Facebook ignores "Suggested for you", "Public", "Reels and short videos" and leaves searchQuery null.
        val fb = AppAdapterRegistry.forPackage("com.facebook.katana")
        val fbNoisy = fb.extract(
            visibleTexts = listOf("Suggested for you", "Public", "Reels and short videos", "Travel Club", "Hidden waterfall trail near Lonavala"),
            viewIds = emptyMap(),
        )
        assertEquals("Travel Club", fbNoisy.accountOrChat)
        assertNull(fbNoisy.searchQuery)
        assertEquals(
            "Travel Club Hidden waterfall trail near Lonavala",
            BrowserAndLinkRules.buildExactContentQuery("Facebook", fbNoisy.contentType, fbNoisy.title, fbNoisy.accountOrChat, fbNoisy.caption, fbNoisy.searchQuery),
        )

        // YouTube Shorts ignores "Remix", "Clip", "Download", "Live", "Mix" and leaves searchQuery null.
        val yt = AppAdapterRegistry.forPackage("com.google.android.youtube")
        val ytNoisy = yt.extract(
            visibleTexts = listOf("Shorts", "Remix", "Clip", "Download", "Live", "Mix", "Build smoother Compose animations", "@ComposeTips", "Double tap to play", "Show transcript"),
            viewIds = mapOf(
                "com.google.android.youtube:id/reel_player_overlay_title" to "Build smoother Compose animations",
                "com.google.android.youtube:id/byline" to "@ComposeTips",
            ),
        )
        assertEquals("reel", ytNoisy.contentType)
        assertEquals("Build smoother Compose animations", ytNoisy.title)
        assertEquals("@ComposeTips", ytNoisy.accountOrChat)
        assertNull(ytNoisy.searchQuery)
        assertEquals(
            "Build smoother Compose animations ComposeTips",
            BrowserAndLinkRules.buildExactContentQuery("YouTube", ytNoisy.contentType, ytNoisy.title, ytNoisy.accountOrChat, ytNoisy.caption, ytNoisy.searchQuery),
        )
    }

    @Test
    fun engagementMetricsExtractionAndExactSearchWork() {
        // Parsing diverse human-formatted engagement strings.
        val parsed = EngagementMetricsRules.extractFromLines(
            listOf(
                "1,234 likes",
                "View all 89 comments",
                "18 shares",
                "9 reposts",
            ),
        )
        assertEquals(1234L, parsed.likes)
        assertEquals(89L, parsed.comments)
        assertEquals(18L, parsed.shares)
        assertEquals(9L, parsed.reposts)
        assertEquals("1,234 likes · 18 shares · 89 comments · 9 reposts", parsed.formatSummary())

        val ytMetrics = EngagementMetricsRules.extractFromLines(
            listOf(
                "Like this video along with 3,412 other people",
                "Comment, 14 comments",
                "Share, 22 shares",
                "4.1K retweets",
            ),
        )
        assertEquals(3412L, ytMetrics.likes)
        assertEquals(14L, ytMetrics.comments)
        assertEquals(22L, ytMetrics.shares)
        assertEquals(4100L, ytMetrics.reposts)
        assertEquals("4.1K", ytMetrics.repostsRaw)

        val igLikedBy = EngagementMetricsRules.extractFromLines(listOf("Liked by alice and 1,200 others", "12.5K likes"))
        assertEquals(1200L, igLikedBy.likes)

        val compact = EngagementMetricsRules.extractFromLines(listOf("12.5K likes"))
        assertEquals(12500L, compact.likes)
        assertEquals("12.5K", compact.likesRaw)

        // Noise lines are rejected while legitimate captions are kept.
        assertTrue(EngagementMetricsRules.isEngagementOrUiNoise("1,234 likes"))
        assertTrue(EngagementMetricsRules.isEngagementOrUiNoise("View all 89 comments"))
        assertTrue(EngagementMetricsRules.isEngagementOrUiNoise("Double tap to play"))
        assertTrue(EngagementMetricsRules.isEngagementOrUiNoise("Video player"))
        assertTrue(EngagementMetricsRules.isEngagementOrUiNoise("Tap to unmute"))
        assertTrue(EngagementMetricsRules.isEngagementOrUiNoise("Go to channel"))
        assertTrue(EngagementMetricsRules.isEngagementOrUiNoise("Show transcript"))
        assertFalse(EngagementMetricsRules.isEngagementOrUiNoise("Liked this tutorial"))
        assertFalse(EngagementMetricsRules.isEngagementOrUiNoise("Share your thoughts in the comments"))

        // mergeWith preserves previously captured counts when a later snapshot sees only partial metrics.
        val merged = EngagementMetrics(likes = 1234L, likesRaw = "1,234", comments = 89L, commentsRaw = "89")
            .mergeWith(EngagementMetrics(shares = 18L, sharesRaw = "18", reposts = 9L, repostsRaw = "9"))
        assertEquals(1234L, merged.likes)
        assertEquals(89L, merged.comments)
        assertEquals(18L, merged.shares)
        assertEquals(9L, merged.reposts)

        // Adapter extraction captures engagement cleanly without polluting captions or searchQuery.
        val igExtract = AppAdapterRegistry.forPackage("com.instagram.android").extract(
            visibleTexts = listOf("@coffee_roast", "Best pour-over beans in town", "1,234 likes", "View all 89 comments", "18 shares", "9 reposts"),
            viewIds = mapOf(
                "com.instagram.android:id/clips_author_username" to "coffee_roast",
                "com.instagram.android:id/clips_caption" to "Best pour-over beans in town",
            ),
        )
        assertEquals("Best pour-over beans in town", igExtract.caption)
        assertNull(igExtract.searchQuery)
        assertEquals(1234L, igExtract.engagement?.likes)
        assertEquals(89L, igExtract.engagement?.comments)
        assertEquals(18L, igExtract.engagement?.shares)
        assertEquals(9L, igExtract.engagement?.reposts)

        val redditExtract = AppAdapterRegistry.forPackage("com.reddit.frontpage").extract(
            visibleTexts = listOf("r/androiddev", "Compose performance tips", "245 upvotes", "31 comments", "12 shares"),
            viewIds = emptyMap(),
        )
        assertEquals(245L, redditExtract.engagement?.likes)
        assertEquals(31L, redditExtract.engagement?.comments)
        assertEquals(12L, redditExtract.engagement?.shares)
        assertNull(redditExtract.searchQuery)

        // Seen exact multi-field search matches account + exact counts and rejects off-by-one counts.
        val t0 = 1_798_732_752_000L
        val igItem = ScreenItemRecord(
            id = "ig-1", eventKind = "screen_item", contentType = "reel",
            packageName = "com.instagram.android", appLabel = "Instagram",
            title = "Best pour-over beans in town", caption = "Best pour-over beans in town",
            accountOrChannel = "@coffee_roast", folder = null, fileName = null,
            urlOrDeepLink = "https://www.instagram.com/coffee_roast/", linkOrigin = "profile_handle",
            searchWords = null, startTimeMs = t0, endTimeMs = t0 + 15_000L, timezoneId = "UTC",
            sourceOrigin = "accessibility", uniqueImageId = null, encryptedSnapshotPath = null,
            mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
            engagement = parsed,
        )
        val xItem = igItem.copy(
            id = "x-1", packageName = "com.twitter.android", appLabel = "X",
            contentType = "post", accountOrChannel = "@kotlin_dev",
            title = "Kotlin 2.1 release notes", caption = "Kotlin 2.1 release notes",
            urlOrDeepLink = null, linkOrigin = "not_captured",
            engagement = EngagementMetrics(likes = 12500L, likesRaw = "12.5K", comments = 40L, commentsRaw = "40", shares = 7L, sharesRaw = "7", reposts = 4100L, repostsRaw = "4.1K"),
        )
        assertTrue(EngagementMetricsRules.matchesItemSearch(igItem, "@coffee_roast 1234 likes 89 comments 18 shares 9 reposts"))
        assertTrue(EngagementMetricsRules.matchesItemSearch(igItem, "coffee_roast 1,234 likes 9 reposts"))
        assertFalse(EngagementMetricsRules.matchesItemSearch(igItem, "@coffee_roast 1235 likes"))
        assertFalse(EngagementMetricsRules.matchesItemSearch(igItem, "88 comments"))
        assertTrue(EngagementMetricsRules.matchesItemSearch(xItem, "@kotlin_dev 12.5K likes 4.1K reposts"))

        // Ask (MemoryQueryEngine) honors exact engagement counts and skips unrelated notifications/switches.
        val now = ZonedDateTime.of(2026, 12, 31, 16, 0, 0, 0, ZoneId.of("UTC"))
        val igNotif = CapturedNotificationRecord(
            id = "n-ig", packageName = "com.instagram.android", appLabel = "Instagram",
            title = "coffee_roast", text = "Started a live video", subText = null,
            conversationTitle = null, messagesSummary = null, channelId = "live", category = "social",
            postedAtMs = t0, timezoneId = "UTC", dedupKey = "n-ig-k", isRedacted = false,
        )
        val igSwitch = AppSwitchRecord("sw-ig", 1, "com.instagram.android", "Instagram", t0, t0 + 20_000L, "UTC", "accessibility")
        val exactAns = MemoryQueryEngine.answer(
            question = "Instagram @coffee_roast 1234 likes 89 comments 18 shares 9 reposts",
            switches = listOf(igSwitch),
            items = listOf(igItem, xItem),
            gaps = emptyList(),
            now = now,
            notifications = listOf(igNotif),
        )
        assertEquals(1, exactAns.matches.size)
        assertEquals("ig-1", exactAns.matches.first().id)

        val wrongCountAns = MemoryQueryEngine.answer(
            question = "Instagram 1235 likes",
            switches = listOf(igSwitch),
            items = listOf(igItem, xItem),
            gaps = emptyList(),
            now = now,
            notifications = listOf(igNotif),
        )
        assertTrue(wrongCountAns.matches.isEmpty())

        val compactAns = MemoryQueryEngine.answer(
            question = "X @kotlin_dev 12.5K likes 4.1K reposts",
            switches = emptyList(),
            items = listOf(igItem, xItem),
            gaps = emptyList(),
            now = now,
        )
        assertEquals(1, compactAns.matches.size)
        assertEquals("x-1", compactAns.matches.first().id)
    }

    @Test
    fun reviewRoadmapFixesAndIntelligenceEngineWork() {
        // 1. Unknown linkOrigin NEVER claims "exact".
        assertEquals("unverified", BrowserAndLinkRules.linkBadgeLabel("https://example.com/p", "mystery_origin"))
        assertEquals("unverified", BrowserAndLinkRules.linkBadgeLabel("https://example.com/p", null))
        assertEquals("exact", BrowserAndLinkRules.linkBadgeLabel("https://example.com/p", "exact_share"))
        assertEquals(
            NavigationTier.EXACT_DESTINATION,
            BrowserAndLinkRules.navigationTier("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "exact_share", true),
        )
        assertEquals(
            NavigationTier.TARGETED_SEARCH,
            BrowserAndLinkRules.navigationTier(null, "not_captured", hasSearchableContent = true),
        )
        assertEquals(
            NavigationTier.NOT_CAPTURED,
            BrowserAndLinkRules.navigationTier(null, "not_captured", hasSearchableContent = false),
        )

        // 2. Strict hostname routing blocks spoofed URLs containing another domain in the query/path.
        assertNull(BrowserAndLinkRules.extractShareableSocialUrl("https://evil.example/?r=youtube.com/watch?v=123"))
        assertNull(BrowserAndLinkRules.extractShareableSocialUrl("https://notyoutube.com/watch?v=123"))
        assertEquals("YouTube", BrowserAndLinkRules.extractShareableSocialUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ")?.second)
        assertEquals("page", BrowserAndLinkRules.classifyVisitedUrlContentType("https://evil.example/youtube.com/shorts/abc"))
        assertEquals("reel", BrowserAndLinkRules.classifyVisitedUrlContentType("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertTrue(BrowserAndLinkRules.hostMatchesUrl("https://m.instagram.com/reel/abc/", "instagram.com"))
        assertFalse(BrowserAndLinkRules.hostMatchesUrl("https://evil-instagram.com/reel/abc/", "instagram.com"))

        // 3. buildExactContentQuery keeps BOTH typed searchWords AND captured title/author/caption.
        val mergedQuery = BrowserAndLinkRules.buildExactContentQuery(
            appLabel = "YouTube",
            contentType = "video",
            title = "Compose Performance Deep Dive",
            accountOrChannel = "@AndroidDevelopers",
            caption = null,
            searchWords = "compose jank",
        )
        assertEquals("compose jank Compose Performance Deep Dive AndroidDevelopers", mergedQuery)

        // 4. Abbreviated engagement counts ("12.5K") are marked approximate and never masquerade as exact integers.
        val approx = EngagementMetricsRules.extractFromLines(listOf("12.5K likes", "89 comments"))
        assertTrue(approx.isLikesApproximate())
        assertFalse(approx.isCommentsApproximate())
        assertTrue(approx.hasAnyApproximate())
        assertEquals("≈12.5K likes · 89 comments", approx.formatSummary())
        assertTrue(EngagementMetricsRules.parseSearchFilter("12.5K likes").matches(approx))
        assertFalse(EngagementMetricsRules.parseSearchFilter("12500 likes").matches(approx))
        assertTrue(EngagementMetricsRules.parseSearchFilter("89 comments").matches(approx))

        // 5. LocalSemanticEngine + MemoryQueryEngine hybrid search finds meaning without exact wording.
        val utc = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2026, 12, 31, 18, 0, 0, 0, utc)
        val tBase = now.minusHours(2).toInstant().toEpochMilli()

        val sneakerAd = ScreenItemRecord(
            id = "ad-1", eventKind = "screen_item", contentType = "ad",
            packageName = "com.instagram.android", appLabel = "Instagram",
            title = "Ad by @stride_lab", caption = "Black running sneakers drop today",
            accountOrChannel = "@stride_lab", folder = null, fileName = null,
            urlOrDeepLink = "https://www.instagram.com/stride_lab/", linkOrigin = "profile_handle",
            searchWords = null, startTimeMs = tBase, endTimeMs = tBase + 10_000L, timezoneId = "UTC",
            sourceOrigin = "accessibility", uniqueImageId = null, encryptedSnapshotPath = null,
            mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
        )
        val mountainPhoto = ScreenItemRecord(
            id = "pic-1", eventKind = "screen_item", contentType = "photo",
            packageName = "com.pinterest", appLabel = "Pinterest",
            title = "Snowy ridge trail at sunrise", caption = "Scenic hike in the Alps",
            accountOrChannel = "@alpine_views", folder = null, fileName = null,
            urlOrDeepLink = null, linkOrigin = "not_captured",
            searchWords = null, startTimeMs = tBase + 60_000L, endTimeMs = tBase + 85_000L, timezoneId = "UTC",
            sourceOrigin = "accessibility", uniqueImageId = null, encryptedSnapshotPath = null,
            mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
        )

        val adScore = LocalSemanticEngine.scoreDocument(
            listOf("black", "shoes", "advertisement"),
            "instagram ad black running sneakers drop today",
        )
        assertTrue(adScore.isMatch)
        assertTrue(adScore.directMatches.contains("black"))
        assertTrue(adScore.conceptMatches.isNotEmpty())

        val adAns = MemoryQueryEngine.answer(
            question = "that black shoes advertisement I saw today",
            switches = emptyList(),
            items = listOf(sneakerAd, mountainPhoto),
            gaps = emptyList(),
            now = now,
        )
        assertTrue(adAns.matches.any { it.id == "ad-1" })
        assertEquals("ad-1", adAns.matches.first().id)

        val mountainAns = MemoryQueryEngine.answer(
            question = "Where was that beautiful mountain picture?",
            switches = emptyList(),
            items = listOf(sneakerAd, mountainPhoto),
            gaps = emptyList(),
            now = now,
        )
        assertTrue(mountainAns.matches.any { it.id == "pic-1" })

        // 6. CaptureCompleteness honestly classifies complete, partial, and limited items.
        val completeItem = sneakerAd.copy(
            urlOrDeepLink = "https://www.instagram.com/p/ABC123/",
            linkOrigin = "exact_share",
        )
        val limitedItem = sneakerAd.copy(
            title = null, caption = null, accountOrChannel = null,
            urlOrDeepLink = null, linkOrigin = "not_captured", uncertain = true,
        )
        assertEquals(CaptureCompleteness.COMPLETE, CaptureCompletenessRules.assess(completeItem).level)
        assertEquals(CaptureCompleteness.PARTIAL, CaptureCompletenessRules.assess(sneakerAd).level)
        assertEquals(CaptureCompleteness.LIMITED, CaptureCompletenessRules.assess(limitedItem).level)

        // 7. ContextReconstructor builds ordered before -> target -> after chains with timestamps.
        val beforeSwitch = AppSwitchRecord("sw-0", 1, "com.google.android.youtube", "YouTube", tBase - 120_000L, tBase - 30_000L, "UTC", "accessibility")
        val afterSearch = ScreenItemRecord(
            id = "ch-1", eventKind = "screen_item", contentType = "search",
            packageName = "com.android.chrome", appLabel = "Chrome",
            title = "stride lab shoes", caption = null, accountOrChannel = null, folder = null, fileName = null,
            urlOrDeepLink = "https://www.google.com/search?q=stride+lab", linkOrigin = "chrome_bar",
            searchWords = "stride lab shoes", startTimeMs = tBase + 25_000L, endTimeMs = tBase + 55_000L,
            timezoneId = "UTC", sourceOrigin = "accessibility", uniqueImageId = null, encryptedSnapshotPath = null,
            mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
        )
        val ctx = ContextReconstructor.reconstructAround(
            targetId = sneakerAd.id,
            targetAppLabel = sneakerAd.appLabel,
            targetContentType = sneakerAd.contentType,
            targetSummary = sneakerAd.title.orEmpty(),
            targetStartMs = sneakerAd.startTimeMs,
            targetEndMs = sneakerAd.endTimeMs,
            targetTimezoneId = sneakerAd.timezoneId,
            switches = listOf(beforeSwitch),
            items = listOf(sneakerAd, afterSearch),
        )
        assertEquals(1, ctx.before.size)
        assertEquals("YouTube", ctx.before.first().appLabel)
        assertEquals(1, ctx.after.size)
        assertEquals("Chrome", ctx.after.first().appLabel)
        assertTrue(ctx.after.first().summary.contains("stride lab shoes"))
        assertTrue(ctx.formatCompactChain().contains("→ [Instagram]"))
    }

    @Test
    fun autoFindMatcherScoresAccountAndEngagementMetricsWork() {
        val target = AutoFindTarget(
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            contentType = "reel",
            accountOrChannel = "@chef_maya",
            title = "Crispy garlic ramen noodles",
            caption = "Five minute late night dinner",
            targetEngagement = EngagementMetrics(
                likes = 12_500L,
                likesRaw = "12.5K",
                comments = 342L,
                commentsRaw = "342",
                shares = 89L,
                sharesRaw = "89",
                reposts = 14L,
                repostsRaw = "14",
            ),
            searchQuery = null,
        )

        val exactLines = listOf(
            "@chef_maya",
            "Crispy garlic ramen noodles",
            "Five minute late night dinner",
            "12.5K likes",
            "342 comments",
            "89 shares",
            "14 reposts",
        )
        val exactScore = AutoFindMatcher.scoreCandidate(
            target = target,
            visibleTexts = exactLines,
            liveEngagement = EngagementMetricsRules.extractFromLines(exactLines),
        )
        assertTrue(exactScore.isExactMatch)
        assertTrue(exactScore.matchedFields.contains("account"))
        assertTrue(exactScore.matchedFields.contains("likes"))
        assertTrue(exactScore.matchedFields.contains("comments"))
        assertTrue(exactScore.matchedFields.contains("shares"))
        assertTrue(exactScore.matchedFields.contains("reposts"))

        // Same account but different reel / engagement metrics must NOT match.
        val otherReelLines = listOf(
            "@chef_maya",
            "Homemade sourdough loaf",
            "1.2K likes",
            "19 comments",
            "3 shares",
        )
        val otherReelScore = AutoFindMatcher.scoreCandidate(
            target = target,
            visibleTexts = otherReelLines,
            liveEngagement = EngagementMetricsRules.extractFromLines(otherReelLines),
        )
        assertFalse(otherReelScore.isExactMatch)
        assertTrue(exactScore.score > otherReelScore.score)

        // Wrong account must be rejected even with matching caption and numbers.
        val wrongAccountLines = listOf(
            "@other_creator",
            "Crispy garlic ramen noodles",
            "12.5K likes",
            "342 comments",
            "89 shares",
            "14 reposts",
        )
        val wrongAccountScore = AutoFindMatcher.scoreCandidate(
            target = target,
            visibleTexts = wrongAccountLines,
            liveEngagement = EngagementMetricsRules.extractFromLines(wrongAccountLines),
        )
        assertFalse(wrongAccountScore.isExactMatch)

        // Abbreviated vs exact comparison tolerance.
        assertTrue(AutoFindMatcher.engagementValueMatches(12_500L, "12.5K", 12_489L, "12,489"))
        assertFalse(AutoFindMatcher.engagementValueMatches(12_500L, "12.5K", 12_900L, "12,900"))
        assertTrue(AutoFindMatcher.engagementValueMatches(342L, "342", 342L, "342"))
        assertFalse(AutoFindMatcher.engagementValueMatches(342L, "342", 343L, "343"))

        // Preferred tab labels per platform/content type.
        assertEquals(listOf("Reels"), AutoFindMatcher.preferredTabLabels("Instagram", "reel"))
        assertEquals(listOf("Shorts"), AutoFindMatcher.preferredTabLabels("YouTube", "reel"))
        assertEquals(listOf("Videos"), AutoFindMatcher.preferredTabLabels("YouTube", "video"))
        assertEquals(listOf("Posts", "Activity"), AutoFindMatcher.preferredTabLabels("LinkedIn", "post"))
    }

    @Test
    fun engagementViewIdExtractionAndNoteSearchWork() {
        val viewIds = mapOf(
            "com.instagram.android:id/clips_like_count" to "1,23,456",
            "com.instagram.android:id/comment_count" to "342",
            "com.instagram.android:id/direct_share_count" to "1.5K",
            "com.instagram.android:id/repost_count" to "18",
            "com.instagram.android:id/follower_count" to "999K",
            "com.instagram.android:id/timestamp_text" to "45",
        )
        val extracted = EngagementMetricsRules.extractFromLinesAndViewIds(
            lines = listOf("@chef_maya", "Crispy noodles"),
            viewIds = viewIds,
        )
        assertEquals(123_456L, extracted.likes)
        assertEquals("1,23,456", extracted.likesRaw)
        assertEquals(342L, extracted.comments)
        assertEquals(1_500L, extracted.shares)
        assertEquals("1.5K", extracted.sharesRaw)
        assertEquals(18L, extracted.reposts)

        val verbal = EngagementMetricsRules.extractFromLines(
            listOf("Like number is 48.2K", "View 120 comments", "Send number is 14", "Reshare 7"),
        )
        assertEquals(48_200L, verbal.likes)
        assertEquals(120L, verbal.comments)
        assertEquals(14L, verbal.shares)
        assertEquals(7L, verbal.reposts)

        val item = ScreenItemRecord(
            id = "note-item-1",
            eventKind = "screen_item",
            contentType = "reel",
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            title = null,
            caption = "Late night ramen",
            accountOrChannel = "@chef_maya",
            folder = null,
            fileName = null,
            urlOrDeepLink = null,
            linkOrigin = "not_captured",
            searchWords = null,
            startTimeMs = 1000L,
            endTimeMs = 6000L,
            timezoneId = "UTC",
            sourceOrigin = "accessibility",
            uniqueImageId = null,
            encryptedSnapshotPath = null,
            mediaDurationMs = null,
            mediaPositionMs = null,
            skimmed = false,
            uncertain = false,
            engagement = extracted,
        )
        assertTrue(EngagementMetricsRules.matchesItemSearch(item, "weekend dinner", extraText = "try for weekend dinner"))
        assertFalse(EngagementMetricsRules.matchesItemSearch(item, "weekend dinner", extraText = ""))
    }

    @Test
    fun autoFindPreventsRepostTabAndScoresInAccountReels() {
        assertTrue(AutoFindMatcher.isForbiddenTabLabel("Reposts"))
        assertTrue(AutoFindMatcher.isForbiddenTabLabel("Reposts tab"))
        assertTrue(AutoFindMatcher.isForbiddenTabLabel("Tagged, tab 4 of 4"))
        assertFalse(AutoFindMatcher.isForbiddenTabLabel("Reels"))
        assertFalse(AutoFindMatcher.isForbiddenTabLabel("Shorts"))

        assertTrue(
            AutoFindMatcher.isProfileGridScreen(
                visibleTexts = listOf("@chef_maya", "Posts", "Reels", "Reposts", "Tagged"),
                viewIds = emptyMap(),
            ),
        )
        assertFalse(
            AutoFindMatcher.isProfileGridScreen(
                visibleTexts = listOf("@chef_maya", "12.5K likes", "342 comments", "Audio original"),
                viewIds = mapOf("com.instagram.android:id/clips_like_count" to "12.5K"),
            ),
        )

        assertTrue(
            AutoFindMatcher.isPreferredTabNode(
                appLabel = "Instagram",
                contentType = "reel",
                text = "",
                desc = "Reels, tab 2 of 4",
                viewId = "com.instagram.android:id/profile_tab_clips",
            ),
        )
        assertFalse(
            AutoFindMatcher.isPreferredTabNode(
                appLabel = "Instagram",
                contentType = "reel",
                text = "Reposts",
                desc = "Reposts tab",
                viewId = "com.instagram.android:id/profile_tab_reposts",
            ),
        )
        assertTrue(
            AutoFindMatcher.isGridThumbnailLabel(
                contentType = "reel",
                text = "",
                desc = "Reel by chef_maya at row 1, column 1",
                viewId = "com.instagram.android:id/clips_grid_item_imageview",
            ),
        )

        val target = AutoFindTarget(
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            contentType = "reel",
            accountOrChannel = "@chef_maya",
            title = null,
            caption = "Garlic ramen noodles",
            targetEngagement = EngagementMetrics(
                likes = 12_500L, likesRaw = "12.5K",
                comments = 342L, commentsRaw = "342",
                shares = 89L, sharesRaw = "89",
                reposts = 14L, repostsRaw = "14",
            ),
            searchQuery = null,
        )
        val liveEngOnly = EngagementMetrics(
            likes = 12_490L, likesRaw = "12,490",
            comments = 342L, commentsRaw = "342",
            shares = 89L, sharesRaw = "89",
            reposts = 14L, repostsRaw = "14",
        )
        // Rejected when account is not confirmed outside an account session.
        val outsideSession = AutoFindMatcher.scoreCandidate(
            target = target,
            visibleTexts = listOf("Garlic ramen noodles"),
            liveEngagement = liveEngOnly,
            allowEngagementOnlyInAccount = false,
        )
        assertFalse(outsideSession.isExactMatch)

        // Accepted inside verified target account session when 3+ metrics match with 0 mismatches.
        val insideSession = AutoFindMatcher.scoreCandidate(
            target = target,
            visibleTexts = listOf("Garlic ramen noodles"),
            liveEngagement = liveEngOnly,
            allowEngagementOnlyInAccount = true,
        )
        assertTrue(insideSession.isExactMatch)
    }

    @Test
    fun appPinRulesValidateHashAndVerifySafely() {
        assertFalse(AppPinRules.isValidPin("123"))
        assertFalse(AppPinRules.isValidPin("1234567"))
        assertFalse(AppPinRules.isValidPin("12ab"))
        assertTrue(AppPinRules.isValidPin("2580"))
        assertTrue(AppPinRules.isValidPin("904217"))

        val first = AppPinRules.createCredential("2580")
        val second = AppPinRules.createCredential("2580")
        assertTrue(first.saltBase64 != second.saltBase64)
        assertTrue(first.hashBase64 != second.hashBase64)
        assertTrue(AppPinRules.verifyPin("2580", first.saltBase64, first.hashBase64))
        assertFalse(AppPinRules.verifyPin("2581", first.saltBase64, first.hashBase64))
        assertFalse(AppPinRules.verifyPin("2580", null, first.hashBase64))
    }

    @Test
    fun googleAppNameResolverDistinguishesSpecificGoogleTools() {
        assertEquals("Gemini", GoogleAppNameResolver.labelForPackage("com.google.android.apps.bard"))
        assertEquals("Google Slides", GoogleAppNameResolver.labelForPackage("com.google.android.apps.docs.editors.slides"))
        assertEquals("Google Docs", GoogleAppNameResolver.labelForPackage("com.google.android.apps.docs.editors.docs"))
        assertEquals("Google Sheets", GoogleAppNameResolver.labelForPackage("com.google.android.apps.docs.editors.sheets"))
        assertEquals("Gmail", GoogleAppNameResolver.labelForPackage("com.google.android.gm"))

        assertEquals("Google AI Studio", GoogleAppNameResolver.resolveFromUrl("https://aistudio.google.com/prompts/new_chat"))
        assertEquals("Gemini", GoogleAppNameResolver.resolveFromUrl("https://gemini.google.com/app"))
        assertEquals("Google Slides", GoogleAppNameResolver.resolveFromUrl("https://docs.google.com/presentation/d/abc/edit"))
        assertEquals("Google Drive Folder", GoogleAppNameResolver.resolveFromUrl("https://drive.google.com/drive/folders/123"))
        assertEquals("NotebookLM", GoogleAppNameResolver.resolveFromUrl("https://notebooklm.google.com/notebook/xyz"))

        assertEquals(
            "Google AI Studio",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.android.chrome",
                fallbackLabel = "Chrome",
                url = null,
                visibleTexts = listOf("Google AI Studio", "Build apps with Gemini"),
            ),
        )
        assertEquals(
            "Google Drive Folder",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.google.android.apps.docs",
                fallbackLabel = "Google Drive",
                url = null,
                visibleTexts = listOf("My Drive", "Project Assets", "Folders"),
            ),
        )
        assertEquals(
            "Project Assets",
            GoogleAppNameResolver.extractFolderName(listOf("My Drive", "Project Assets", "Shared with me")),
        )
    }

    @Test
    fun engagementOrderedPairsComparisonAndDriftMatchingWork() {
        val fromPairs = EngagementMetricsRules.extractFromOrderedPairs(
            listOf("Like", "12.5K", "Comment", "342", "Share", "89", "Repost", "14"),
        )
        assertEquals(12_500L, fromPairs.likes)
        assertEquals(342L, fromPairs.comments)
        assertEquals(89L, fromPairs.shares)
        assertEquals(14L, fromPairs.reposts)
        assertEquals(4, fromPairs.metricCount())

        val fromNewline = EngagementMetricsRules.extractFromOrderedPairs(listOf("Like\n4.2K", "91\nComments"))
        assertEquals(4_200L, fromNewline.likes)
        assertEquals(91L, fromNewline.comments)

        val live = EngagementMetrics(
            likes = 12_500L, likesRaw = "12.5K",
            comments = 340L, commentsRaw = "340",
        )
        val comparison = EngagementMetricsRules.formatComparison(fromPairs, live)
        assertTrue(comparison.contains("L 12.5K/12.5K✓"))
        assertTrue(comparison.contains("C 342/340≠"))

        val igTabs = AutoFindMatcher.scanTabOrder("Instagram", "reel")
        assertEquals(listOf("Reels", "Posts", "Reposts", "Tagged"), igTabs)
        assertTrue(AutoFindMatcher.isTabNodeMatchingName("Reposts", "Reposts", "", "com.instagram.android:id/profile_tab_reposts"))
        assertTrue(AutoFindMatcher.isTabNodeMatchingName("Tagged", "", "Tagged tab", ""))

        assertTrue(AutoFindMatcher.engagementValueNearDrift(342L, 346L))
        assertFalse(AutoFindMatcher.engagementValueNearDrift(342L, 340L))
        assertFalse(AutoFindMatcher.engagementValueNearDrift(342L, 450L))

        val target = AutoFindTarget(
            packageName = "com.google.android.youtube",
            appLabel = "YouTube",
            contentType = "reel",
            accountOrChannel = "@creator_one",
            title = "Quick pasta hack",
            caption = "Five minute garlic sauce",
            targetEngagement = fromPairs,
            searchQuery = null,
        )
        val exactByMetrics = AutoFindMatcher.scoreCandidate(
            target = target,
            visibleTexts = listOf("Five minute garlic sauce"),
            liveEngagement = fromPairs,
            allowEngagementOnlyInAccount = true,
        )
        assertTrue(exactByMetrics.isExactMatch)
        assertEquals(4, exactByMetrics.matchedMetricCount)

        val conflictingHandle = AutoFindMatcher.scoreCandidate(
            target = target,
            visibleTexts = listOf("@someone_else", "Five minute garlic sauce"),
            liveEngagement = fromPairs,
            allowEngagementOnlyInAccount = true,
        )
        assertFalse(conflictingHandle.isExactMatch)
    }

    @Test
    fun appSwitchFormatterDisplaysSubSecondMillisecondDurations() {
        assertEquals("420 ms", AppSwitchFormatter.formatDuration(420L))
        assertEquals("1.4 s", AppSwitchFormatter.formatDuration(1_400L))
        assertEquals("12 s", AppSwitchFormatter.formatDuration(12_000L))
    }

    @Test
    fun autoFindMatchesYouTubeListItemsAndWhatsAppChats() {
        val ytTarget = AutoFindTarget(
            packageName = "com.google.android.youtube",
            appLabel = "YouTube",
            contentType = "video",
            accountOrChannel = "@AndroidDevelopers",
            title = "Build fast Compose UI animations",
            caption = null,
            targetEngagement = EngagementMetrics(),
            searchQuery = "Build fast Compose UI animations",
        )
        assertTrue(
            AutoFindMatcher.isMatchingContentListItem(
                target = ytTarget,
                rowText = "Build fast Compose UI animations - Android Developers - 120K views",
                rowDesc = "",
            ),
        )
        assertFalse(
            AutoFindMatcher.isMatchingContentListItem(
                target = ytTarget,
                rowText = "Shorts",
                rowDesc = "Shorts tab",
            ),
        )
        assertFalse(
            AutoFindMatcher.isMatchingContentListItem(
                target = ytTarget,
                rowText = "How to bake sourdough bread at home",
                rowDesc = "",
            ),
        )

        assertTrue(AutoFindMatcher.matchesWhatsAppChatName("Alice", "Alice"))
        assertTrue(AutoFindMatcher.matchesWhatsAppChatName("Alice", "Alice, 10:42 pm"))
        assertTrue(AutoFindMatcher.matchesWhatsAppChatName("Alice", "Alice online"))
        assertTrue(AutoFindMatcher.matchesWhatsAppChatName("Family Group", "Family Group · 3 unread messages"))
        assertFalse(AutoFindMatcher.matchesWhatsAppChatName("Alice", "Bob Smith"))

        assertTrue(
            AutoFindMatcher.isWhatsAppConversationOpen(
                targetContact = "Alice",
                visibleTexts = listOf("Alice", "online", "Type a message"),
                viewIds = mapOf("com.whatsapp:id/conversation_contact_name" to "Alice"),
            ),
        )
        assertTrue(
            AutoFindMatcher.isWhatsAppConversationOpen(
                targetContact = "Family Group",
                visibleTexts = listOf("Family Group", "Message"),
                viewIds = mapOf("com.whatsapp:id/entry" to ""),
            ),
        )
        assertFalse(
            AutoFindMatcher.isWhatsAppConversationOpen(
                targetContact = "Alice",
                visibleTexts = listOf("WhatsApp", "Alice", "Bob"),
                viewIds = mapOf("com.whatsapp:id/conversations_row_contact_name" to "Alice"),
            ),
        )
    }

    @Test
    fun appUpdateRulesParseTitleBuildNumberAndPreferReleaseApk() {
        assertEquals(58, AppUpdateRules.parseBuildNumberFromTitle("Build 58"))
        assertEquals(61, AppUpdateRules.parseBuildNumberFromTitle("Mnemora Build #61"))
        assertNull(AppUpdateRules.parseBuildNumberFromTitle("Latest release notes"))

        val release = GitHubReleaseAsset(
            name = "app-release.apk",
            downloadUrl = "https://github.com/kaushal06-cpu/Mnemora/releases/download/build-61/app-release.apk",
            sizeBytes = 12_000_000L,
        )
        val debug = GitHubReleaseAsset(
            name = "app-debug.apk",
            downloadUrl = "https://github.com/kaushal06-cpu/Mnemora/releases/download/build-61/app-debug.apk",
            sizeBytes = 14_000_000L,
        )
        assertEquals(release, AppUpdateRules.selectApkAsset(listOf(debug, release)))
        assertEquals(debug, AppUpdateRules.selectApkAsset(listOf(debug)))
    }

    @Test
    fun whatsappAvatarSafetyUpdatesTabAndReelPairLookaheadWork() {
        assertTrue(
            AutoFindMatcher.isWhatsAppAvatarOrPhotoNode(
                className = "android.widget.ImageView",
                viewId = "com.whatsapp:id/contact_photo",
                rightPx = 180,
                screenWidthPx = 1080,
            ),
        )
        assertTrue(
            AutoFindMatcher.isWhatsAppAvatarOrPhotoNode(
                className = "android.view.View",
                viewId = "com.whatsapp:id/row_content",
                rightPx = 160,
                screenWidthPx = 1080,
            ),
        )
        assertFalse(
            AutoFindMatcher.isWhatsAppAvatarOrPhotoNode(
                className = "android.widget.TextView",
                viewId = "com.whatsapp:id/conversations_row_contact_name",
                rightPx = 720,
                screenWidthPx = 1080,
            ),
        )

        assertTrue(
            AutoFindMatcher.isWhatsAppProfilePhotoDialog(
                visibleTexts = listOf("Alice", "Message", "Voice call", "Video call", "Info"),
                viewIds = emptyMap(),
            ),
        )
        assertFalse(
            AutoFindMatcher.isWhatsAppProfilePhotoDialog(
                visibleTexts = listOf("Alice", "Message", "Voice call", "Video call", "Info"),
                viewIds = mapOf("com.whatsapp:id/entry" to ""),
            ),
        )

        assertTrue(AutoFindMatcher.isWhatsAppUpdatesTabNode("Updates", "", ""))
        assertTrue(AutoFindMatcher.isWhatsAppUpdatesTabNode("", "Status tab", ""))
        assertTrue(AutoFindMatcher.isWhatsAppUpdatesTabNode("", "", "com.whatsapp:id/updates_tab"))
        assertFalse(AutoFindMatcher.isWhatsAppUpdatesTabNode("Chats", "Chats tab", ""))

        val withConnector = EngagementMetricsRules.extractFromOrderedPairs(
            listOf("Like", "button", "14.2K", "Comment", "icon", "512", "Share", "button", "99", "Repost", "count", "21"),
        )
        assertEquals(14_200L, withConnector.likes)
        assertEquals(512L, withConnector.comments)
        assertEquals(99L, withConnector.shares)
        assertEquals(21L, withConnector.reposts)
        assertTrue(EngagementMetricsRules.formatTargetChecklist(withConnector).contains("Likes: 14.2K"))

        val target = AutoFindTarget(
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            contentType = "reel",
            accountOrChannel = "@chef_maya",
            title = null,
            caption = "Crispy tofu bowl",
            targetEngagement = withConnector,
            searchQuery = null,
        )
        val compactMatched = AutoFindMatcher.scoreCandidate(
            target = target,
            visibleTexts = listOf("Chef Maya", "Crispy tofu bowl"),
            liveEngagement = withConnector,
            allowEngagementOnlyInAccount = false,
        )
        assertTrue(compactMatched.isExactMatch)
        assertTrue("account" in compactMatched.matchedFields)
    }

    @Test
    fun googleAppNamingIsStrictAndWhatsAppCommunitiesDetectionWorks() {
        // Chrome New Tab Page with "Ask Gemini" shortcut must stay Chrome.
        assertEquals(
            "Chrome",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.android.chrome",
                fallbackLabel = "Chrome",
                url = null,
                visibleTexts = listOf("Search or type web address", "Ask Gemini", "Gemini"),
            ),
        )
        // Google Search app with "Ask Gemini" or Discover card mentioning Google Drive must stay Google.
        assertEquals(
            "Google",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.google.android.googlequicksearchbox",
                fallbackLabel = "Google",
                url = null,
                visibleTexts = listOf("Search", "Ask Gemini", "Open Google Drive"),
            ),
        )
        // Dedicated native Google apps keep their own exact name regardless of body text.
        assertEquals(
            "Gmail",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.google.android.gm",
                fallbackLabel = "Gmail",
                url = null,
                visibleTexts = listOf("Gemini update", "Google Drive link shared"),
            ),
        )
        assertEquals(
            "Google Keep",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.google.android.keep",
                fallbackLabel = "Google Keep",
                url = null,
                visibleTexts = listOf("Try Gemini", "Google Slides notes"),
            ),
        )
        assertEquals("Google Forms", GoogleAppNameResolver.labelForPackage("com.google.android.apps.docs.editors.forms"))
        assertEquals("Google Tasks", GoogleAppNameResolver.labelForPackage("com.google.android.apps.tasks"))
        assertEquals("Gemini", GoogleAppNameResolver.labelForPackage("com.google.android.apps.gemini"))
        assertEquals("Chrome", GoogleAppNameResolver.labelForPackage("com.android.chrome"))
        // Real Gemini URL in Chrome still resolves to Gemini.
        assertEquals(
            "Gemini",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.android.chrome",
                fallbackLabel = "Chrome",
                url = "https://gemini.google.com/app",
                visibleTexts = listOf("Gemini"),
            ),
        )

        // WhatsApp Communities tab and avatar safety.
        assertTrue(AutoFindMatcher.isWhatsAppCommunitiesTabNode("Communities", "", ""))
        assertTrue(AutoFindMatcher.isWhatsAppCommunitiesTabNode("", "Communities tab", ""))
        assertTrue(AutoFindMatcher.isWhatsAppCommunitiesTabNode("", "", "com.whatsapp:id/communities_tab"))
        assertFalse(AutoFindMatcher.isWhatsAppCommunitiesTabNode("Updates", "Updates tab", ""))
        assertTrue(
            AutoFindMatcher.isWhatsAppAvatarOrPhotoNode(
                className = "android.view.View",
                viewId = "com.whatsapp:id/community_icon",
                rightPx = 400,
                screenWidthPx = 1080,
            ),
        )
        assertTrue(
            AutoFindMatcher.isWhatsAppAvatarOrPhotoNode(
                className = "android.view.View",
                viewId = "com.whatsapp:id/row_content",
                rightPx = 250,
                screenWidthPx = 1080,
            ),
        )
        assertTrue(
            AutoFindMatcher.isWhatsAppProfilePhotoDialog(
                visibleTexts = listOf("Profile photo", "Share"),
                viewIds = emptyMap(),
            ),
        )
        assertTrue(
            AutoFindMatcher.describeStrategyHint("WhatsApp", "community").contains("Communities"),
        )
        assertTrue(
            AutoFindMatcher.describeStrategyHint("WhatsApp", "story").contains("Updates"),
        )
    }

    @Test
    fun rejectionReasonsAbbreviatedDriftActivityNamingAndBriefSwitchesWork() {
        // 1. Abbreviated and large positive count growth match as near drift; drops/huge jumps do not.
        assertTrue(AutoFindMatcher.engagementValueNearDrift(1_200L, 1_300L, "1.2K", "1.3K"))
        assertTrue(AutoFindMatcher.engagementValueNearDrift(3_000_000L, 3_100_000L, "3M", "3.1M"))
        assertFalse(AutoFindMatcher.engagementValueNearDrift(1_200L, 1_100L, "1.2K", "1.1K"))
        assertFalse(AutoFindMatcher.engagementValueNearDrift(342L, 450L, "342", "450"))
        assertTrue(AutoFindMatcher.engagementValueNearDrift(12_400L, 12_620L, "12,400", "12,620"))

        // 2. scoreCandidate records explicit rejection reasons instead of silently returning false.
        val reelTarget = AutoFindTarget(
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            contentType = "reel",
            accountOrChannel = "@creator_one",
            title = null,
            caption = "Sunset drone shot",
            targetEngagement = EngagementMetrics(likes = 12_400L, likesRaw = "12.4K", comments = 320L, commentsRaw = "320", shares = 85L, sharesRaw = "85", reposts = 12L, repostsRaw = "12"),
            searchQuery = null,
        )
        val wrongHandle = AutoFindMatcher.scoreCandidate(
            target = reelTarget,
            visibleTexts = listOf("@someone_else", "Sunset drone shot"),
            liveEngagement = EngagementMetrics(likes = 12_400L, likesRaw = "12.4K", comments = 320L, commentsRaw = "320", shares = 85L, sharesRaw = "85", reposts = 12L, repostsRaw = "12"),
            allowEngagementOnlyInAccount = true,
        )
        assertFalse(wrongHandle.isExactMatch)
        assertEquals("wrong_account_handle", wrongHandle.rejectionReason)

        val empty = AutoFindMatcher.scoreCandidate(reelTarget, emptyList(), null)
        assertFalse(empty.isExactMatch)
        assertEquals("empty_screen", empty.rejectionReason)

        val mismatch = AutoFindMatcher.scoreCandidate(
            target = reelTarget,
            visibleTexts = listOf("@creator_one", "Different video"),
            liveEngagement = EngagementMetrics(likes = 500L, likesRaw = "500", comments = 12L, commentsRaw = "12", shares = 1L, sharesRaw = "1", reposts = 0L, repostsRaw = "0"),
            allowEngagementOnlyInAccount = true,
        )
        assertFalse(mismatch.isExactMatch)
        assertEquals("metric_mismatch", mismatch.rejectionReason)

        // 3. Gemini opened inside Google app is distinguished via Activity class name, while Chrome stays Chrome.
        assertEquals(
            "Gemini",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.google.android.googlequicksearchbox",
                fallbackLabel = "Google",
                url = null,
                visibleTexts = listOf("Ask anything"),
                activityClassName = "com.google.android.apps.search.assistant.surfaces.voice.robin.main.MainActivity",
            ),
        )
        assertEquals(
            "Google",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.google.android.googlequicksearchbox",
                fallbackLabel = "Google",
                url = null,
                visibleTexts = listOf("Search", "Ask Gemini"),
                activityClassName = "com.google.android.googlequicksearchbox.SearchActivity",
            ),
        )
        assertEquals(
            "Chrome",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.android.chrome",
                fallbackLabel = "Chrome",
                url = null,
                visibleTexts = listOf("New tab", "Ask Gemini"),
                activityClassName = "org.chromium.chrome.browser.ChromeTabbedActivity",
            ),
        )

        // 4. Brief 120ms app switch between two visits to the same app is preserved, while duplicate sources merge.
        val raw = listOf(
            AppSwitchRecord("sw-1", 0, "com.instagram.android", "Instagram", 1_000L, 2_000L, "UTC", "accessibility"),
            AppSwitchRecord("ue-1", 0, "com.instagram.android", "Instagram", 1_020L, 2_000L, "UTC", "usage_events"),
            AppSwitchRecord("ue-2", 0, "com.whatsapp", "WhatsApp", 2_000L, 2_120L, "UTC", "usage_events"),
            AppSwitchRecord("sw-3", 0, "com.instagram.android", "Instagram", 2_120L, 5_000L, "UTC", "accessibility"),
        )
        val seq = AppSwitchSequence.normalizeAndNumber(raw)
        assertEquals(3, seq.size)
        assertEquals("com.instagram.android", seq[0].packageName)
        assertEquals("com.whatsapp", seq[1].packageName)
        assertEquals(120L, (seq[1].endTimeMs ?: 0L) - seq[1].startTimeMs)
        assertEquals("com.instagram.android", seq[2].packageName)
        assertEquals(1, seq[0].stepNumber)
        assertEquals(2, seq[1].stepNumber)
        assertEquals(3, seq[2].stepNumber)
    }

    @Test
    fun exactFindViewsIndianUnitsAndStrictOrderWork() {
        // 1. Unknown counts stay null (never coerced to 0).
        val onlyViews = EngagementMetricsRules.extractFromLines(listOf("1.5 lakh views"))
        assertEquals(150_000L, onlyViews.views)
        assertEquals("1.5 lakh", onlyViews.viewsRaw)
        assertNull(onlyViews.likes)
        assertNull(onlyViews.shares)
        assertNull(onlyViews.comments)
        assertNull(onlyViews.reposts)
        assertEquals(1, onlyViews.metricCount())

        // 2. Indian units (lakh, lac, cr, crore) parse accurately and mark approximate.
        assertEquals(200_000L, EngagementMetricsRules.extractFromLines(listOf("2 lac views")).views)
        assertEquals(12_000_000L, EngagementMetricsRules.extractFromLines(listOf("1.2 cr views")).views)
        assertEquals(30_000_000L, EngagementMetricsRules.extractFromLines(listOf("3 crore plays")).views)
        assertTrue(onlyViews.isViewsApproximate())
        assertEquals(5_000L, EngagementMetricsRules.abbreviationToleranceStep("1.5 lakh"))
        assertEquals(500_000L, EngagementMetricsRules.abbreviationToleranceStep("1.2 cr"))

        // 3. Strict display order: Views -> Likes -> Shares -> Comments -> Reposts.
        val want = EngagementMetrics(
            views = 150_000L, viewsRaw = "1.5 lakh",
            likes = 12_400L, likesRaw = "12.4K",
            shares = 85L, sharesRaw = "85",
            comments = 320L, commentsRaw = "320",
            reposts = null,
        )
        val live = EngagementMetrics(
            views = 152_000L, viewsRaw = "152000",
            likes = 12_450L, likesRaw = "12.4K",
            shares = 86L, sharesRaw = "86",
            comments = 321L, commentsRaw = "321",
            reposts = 4L, repostsRaw = "4",
        )
        val line = EngagementMetricsRules.formatComparison(want, live)
        val vIdx = line.indexOf("V ")
        val lIdx = line.indexOf("L ")
        val sIdx = line.indexOf("S ")
        val cIdx = line.indexOf("C ")
        assertTrue(vIdx in 0 until lIdx)
        assertTrue(lIdx < sIdx)
        assertTrue(sIdx < cIdx)
        assertTrue(EngagementMetricsRules.formatTargetChecklist(want).startsWith("Views: 1.5 lakh · Likes: 12.4K · Shares: 85 · Comments: 320"))
        assertFalse(EngagementMetricsRules.formatTargetChecklist(want).contains("Reposts"))
    }

    @Test
    fun exactFindPipelineCompareRankOutcomeAndSafetyWork() {
        // 1. Date extraction.
        assertEquals("3 days ago", ExactFindPipeline.extractPostedDateText(listOf("@creator", "3 days ago")))
        assertEquals("14 Jan 2025", ExactFindPipeline.extractPostedDateText(listOf("Posted 14 Jan 2025")))
        assertNull(ExactFindPipeline.extractPostedDateText(listOf("No date here")))

        // 2. Single metric comparison: MATCH, NEAR_GROWTH, MISMATCH, UNKNOWN.
        assertEquals(
            MetricCompareStatus.UNKNOWN,
            ExactFindPipeline.compareSingleMetric(null, null, 500L, "500"),
        )
        assertEquals(
            MetricCompareStatus.UNKNOWN,
            ExactFindPipeline.compareSingleMetric(1_200L, "1.2K", null, null),
        )
        assertEquals(
            MetricCompareStatus.MATCH,
            ExactFindPipeline.compareSingleMetric(150_000L, "1.5 lakh", 150_000L, "150000"),
        )
        assertEquals(
            MetricCompareStatus.NEAR_GROWTH,
            ExactFindPipeline.compareSingleMetric(1_200L, "1.2K", 1_300L, "1.3K"),
        )
        assertEquals(
            MetricCompareStatus.MISMATCH,
            ExactFindPipeline.compareSingleMetric(1_200L, "1.2K", 900L, "900"),
        )

        // 3. Candidate comparison enforces account verification and strict mismatch reasons.
        val target = AutoFindTarget(
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            contentType = "reel",
            accountOrChannel = "@creator_one",
            title = null,
            caption = "Sunset drone shot over hills",
            targetEngagement = EngagementMetrics(
                views = 150_000L, viewsRaw = "1.5 lakh",
                likes = 12_400L, likesRaw = "12.4K",
                shares = 85L, sharesRaw = "85",
                comments = 320L, commentsRaw = "320",
            ),
            searchQuery = null,
            postedDateText = "3 days ago",
        )
        val snap = ExactFindScreenSnapshot(
            visibleTexts = listOf("@creator_one", "Sunset drone shot over hills", "3 days ago"),
            liveEngagement = EngagementMetrics(
                views = 151_000L, viewsRaw = "1.5 lakh",
                likes = 12_440L, likesRaw = "12.4K",
                shares = 86L, sharesRaw = "86",
                comments = 322L, commentsRaw = "322",
            ),
            postedDateText = "3 days ago",
        )
        val unverified = ExactFindPipeline.compareCandidate(target, snap, accountVerified = false)
        assertFalse(unverified.isCandidateFit)
        assertEquals("account_not_verified", unverified.rejectionReason)

        val verified = ExactFindPipeline.compareCandidate(target, snap, accountVerified = true)
        assertTrue(verified.isCandidateFit)
        assertNull(verified.rejectionReason)
        assertTrue(verified.dateMatched)
        assertEquals(listOf("views", "likes", "shares", "comments", "reposts"), verified.orderedStatuses().map { it.first })
        assertEquals(MetricCompareStatus.UNKNOWN, verified.repostsStatus)

        val badViews = ExactFindPipeline.compareCandidate(
            target = target,
            snapshot = snap.copy(liveEngagement = snap.liveEngagement?.copy(views = 10_000L, viewsRaw = "10K")),
            accountVerified = true,
        )
        assertFalse(badViews.isCandidateFit)
        assertEquals("views_mismatch", badViews.rejectionReason)

        // 4. Shortlist ranking prioritizes views first over likes/caption.
        val ranked = ExactFindPipeline.rankShortlist(
            target = target,
            items = listOf(
                ExactFindShortlistItem(
                    fingerprint = "wrong-views",
                    label = "A",
                    captionSnippet = "Sunset drone shot over hills",
                    engagement = EngagementMetrics(views = 5_000L, viewsRaw = "5K", likes = 12_400L, likesRaw = "12.4K"),
                    postedDateText = null,
                    rankScore = 0.0,
                ),
                ExactFindShortlistItem(
                    fingerprint = "right-views",
                    label = "B",
                    captionSnippet = "Different caption",
                    engagement = EngagementMetrics(views = 150_000L, viewsRaw = "1.5 lakh"),
                    postedDateText = null,
                    rankScore = 0.0,
                ),
            ),
        )
        assertEquals("right-views", ranked.first().fingerprint)

        // 5. Outcome rules: 1 verified -> ExactMatch, 2+ -> AmbiguousMatches, 0 -> Failed(step, reason).
        val c1 = AutoFindCandidateChoice("@creator_one", "Sunset drone", "3 days ago", "V 1.5 lakh/1.5 lakh✓", snap.liveEngagement, verified.score)
        val c2 = AutoFindCandidateChoice("@creator_one", "Sunset drone copy", "3 days ago", "V 1.5 lakh/1.5 lakh✓", snap.liveEngagement, verified.score - 0.5)
        assertTrue(
            ExactFindPipeline.decideOutcome(true, listOf(c1 to verified), ExactFindStep.OPEN_AND_VERIFY, "")
                is ExactFindOutcome.ExactMatch,
        )
        val amb = ExactFindPipeline.decideOutcome(true, listOf(c1 to verified, c2 to verified), ExactFindStep.OPEN_AND_VERIFY, "")
        assertTrue(amb is ExactFindOutcome.AmbiguousMatches)
        assertEquals(2, (amb as ExactFindOutcome.AmbiguousMatches).candidates.size)
        val failed = ExactFindPipeline.decideOutcome(true, emptyList(), ExactFindStep.OPEN_SECTION, "Reels tab missing")
        assertTrue(failed is ExactFindOutcome.Failed)
        assertEquals(ExactFindStep.OPEN_SECTION, (failed as ExactFindOutcome.Failed).step)

        val unverifiedOutcome = ExactFindPipeline.decideOutcome(false, listOf(c1 to verified), ExactFindStep.OPEN_AND_VERIFY, "No header")
        assertTrue(unverifiedOutcome is ExactFindOutcome.Failed)
        assertEquals(ExactFindStep.OPEN_APP_AND_ACCOUNT, (unverifiedOutcome as ExactFindOutcome.Failed).step)

        // 6. Action safety blocks social/mutation actions and WhatsApp profile photos.
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("Like", "", ""))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("", "Comment on post", ""))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("", "", "com.instagram.android:id/clips_share_button"))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("Follow", "", ""))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("Subscribe", "", ""))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("Send", "", ""))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("", "Profile photo", "com.whatsapp:id/contact_photo"))
        assertFalse(ExactFindActionSafety.isForbiddenInteraction("Reels", "Reels tab", "com.instagram.android:id/profile_tab_clips"))

        // 7. Session log records step and rejection reason.
        val log = ExactFindSessionLog()
        log.record(ExactFindStep.COMPARE_METRICS, "candidate_rejected", "views mismatch", "views_mismatch", 1_000L)
        assertEquals(1, log.snapshot().size)
        assertEquals("views_mismatch", log.snapshot().first().rejectionReason)
    }

    @Test
    fun allSevenExactFindAdaptersHaveStrictSectionsLimitsAndHeaderVerification() {
        assertEquals(7, ExactFindAdapterRegistry.all.size)
        ExactFindAdapterRegistry.all.forEach { adapter ->
            assertTrue("${adapter.appLabel} must disclose limits", adapter.knownLimits.isNotEmpty())
        }

        // Strict single-section mapping (active stories map to "Story" for direct viewer or Story ring reopening).
        assertEquals("Reels", ExactFindAdapterRegistry.instagram.strictSectionFor("reel"))
        assertEquals("Posts", ExactFindAdapterRegistry.instagram.strictSectionFor("post"))
        assertEquals("Story", ExactFindAdapterRegistry.instagram.strictSectionFor("story"))

        assertEquals("Reels", ExactFindAdapterRegistry.facebook.strictSectionFor("reel"))
        assertEquals("Videos", ExactFindAdapterRegistry.facebook.strictSectionFor("video"))
        assertEquals("Posts", ExactFindAdapterRegistry.facebook.strictSectionFor("post"))
        assertEquals("Story", ExactFindAdapterRegistry.facebook.strictSectionFor("story"))

        assertEquals("Shorts", ExactFindAdapterRegistry.youtube.strictSectionFor("short"))
        assertEquals("Shorts", ExactFindAdapterRegistry.youtube.strictSectionFor("reel"))
        assertEquals("Videos", ExactFindAdapterRegistry.youtube.strictSectionFor("video"))
        assertEquals("Posts", ExactFindAdapterRegistry.youtube.strictSectionFor("post"))

        assertEquals("Posts", ExactFindAdapterRegistry.linkedin.strictSectionFor("post"))
        assertEquals("Posts", ExactFindAdapterRegistry.linkedin.strictSectionFor("video"))

        assertEquals("Created", ExactFindAdapterRegistry.pinterest.strictSectionFor("pin"))
        assertEquals("Saved", ExactFindAdapterRegistry.pinterest.strictSectionFor("board"))

        assertEquals("Posts", ExactFindAdapterRegistry.reddit.strictSectionFor("post"))
        assertEquals("Posts", ExactFindAdapterRegistry.reddit.strictSectionFor("video"))

        assertEquals("Chats", ExactFindAdapterRegistry.whatsapp.strictSectionFor("chat"))
        assertEquals("Updates", ExactFindAdapterRegistry.whatsapp.strictSectionFor("channel"))
        assertEquals("Communities", ExactFindAdapterRegistry.whatsapp.strictSectionFor("community"))
        assertTrue(ExactFindAdapterRegistry.whatsapp.usesConversationNavigation)

        // Header verification rejects conflicting handles and matches saved accounts.
        val igSnap = ExactFindScreenSnapshot(
            visibleTexts = listOf("@creator_one", "Posts", "Reels"),
            orderedLines = listOf("@creator_one", "Posts", "Reels"),
            viewIds = mapOf("com.instagram.android:id/profile_header_username" to "creator_one"),
        )
        assertTrue(ExactFindAdapterRegistry.instagram.verifyAccountHeader("@creator_one", igSnap))
        assertFalse(ExactFindAdapterRegistry.instagram.verifyAccountHeader("@other_creator", igSnap))

        val redditSnap = ExactFindScreenSnapshot(
            visibleTexts = listOf("r/androiddev", "Posts"),
            orderedLines = listOf("r/androiddev", "Posts"),
        )
        assertTrue(ExactFindAdapterRegistry.reddit.verifyAccountHeader("r/androiddev", redditSnap))
        assertFalse(ExactFindAdapterRegistry.reddit.verifyAccountHeader("r/kotlin", redditSnap))
    }

    @Test
    fun extendedAdaptersGridViewsAndImmediateMatchWork() {
        // 1. All-apps registry covers X, Threads, TikTok, Telegram, Messenger, Spotify, and any other app via fallback.
        assertEquals("Media", ExactFindAdapterRegistry.forAppOrDefault("com.twitter.android", "X").strictSectionFor("video"))
        assertEquals("Posts", ExactFindAdapterRegistry.forAppOrDefault("com.twitter.android", "X").strictSectionFor("post"))
        assertEquals("Threads", ExactFindAdapterRegistry.forAppOrDefault("com.instagram.barcelona", "Threads").strictSectionFor("post"))
        assertEquals("Videos", ExactFindAdapterRegistry.forAppOrDefault("com.zhiliaoapp.musically", "TikTok").strictSectionFor("reel"))
        assertTrue(ExactFindAdapterRegistry.forAppOrDefault("org.telegram.messenger", "Telegram").usesConversationNavigation)
        assertTrue(ExactFindAdapterRegistry.forAppOrDefault("com.facebook.orca", "Messenger").usesConversationNavigation)
        assertEquals("Tracks", ExactFindAdapterRegistry.forAppOrDefault("com.spotify.music", "Spotify").strictSectionFor("video"))
        val generic = ExactFindAdapterRegistry.forAppOrDefault("com.example.someapp", "SomeApp")
        assertEquals("Reels", generic.strictSectionFor("reel"))
        assertEquals("Posts", generic.strictSectionFor("post"))
        assertTrue(generic.knownLimits.isNotEmpty())

        // 2. Pinterest Saved tab is allowed for section navigation while Save/Saved action buttons stay blocked.
        assertTrue(ExactFindAdapterRegistry.pinterest.isSectionTabNode("Saved", "Saved", "Saved tab", ""))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("Saved", "", ""))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("Save", "", ""))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("Saved", "", "com.pinterest:id/save_button", allowNavigationTabLabel = true))

        // 3. Reels/Shorts grid view-count extractor reads compact & Indian counts and skips clock durations.
        assertEquals(150_000L, ExactFindPipeline.extractGridViewCount(listOf("1.5 lakh"))?.first)
        assertEquals(12_400L, ExactFindPipeline.extractGridViewCount(listOf("12.4K"))?.first)
        assertEquals(3_000_000L, ExactFindPipeline.extractGridViewCount(listOf("0:42", "3M"))?.first)
        assertEquals(84_500L, ExactFindPipeline.extractGridViewCount(emptyList(), mapOf("com.instagram.android:id/clips_play_count" to "84.5K"))?.first)
        assertNull(ExactFindPipeline.extractGridViewCount(listOf("0:42", "1:15")))

        // 4. Strong immediate match accepts MATCH + NEAR_GROWTH (0 mismatches) and rejects drops/mismatches.
        val target = AutoFindTarget(
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            contentType = "reel",
            accountOrChannel = "@creator_one",
            title = null,
            caption = "Morning coffee ritual",
            targetEngagement = EngagementMetrics(views = 12_000L, viewsRaw = "12K", likes = 500L, likesRaw = "500"),
            searchQuery = null,
        )
        val grownComp = ExactFindPipeline.compareCandidate(
            target = target,
            snapshot = ExactFindScreenSnapshot(
                visibleTexts = listOf("@creator_one", "Morning coffee ritual"),
                liveEngagement = EngagementMetrics(views = 12_000L, viewsRaw = "12K", likes = 515L, likesRaw = "515"),
            ),
            accountVerified = true,
        )
        assertTrue(grownComp.isStrongImmediateMatch(targetMetricCount = 2))

        val dropComp = ExactFindPipeline.compareCandidate(
            target = target,
            snapshot = ExactFindScreenSnapshot(
                visibleTexts = listOf("@creator_one", "Morning coffee ritual"),
                liveEngagement = EngagementMetrics(views = 12_000L, viewsRaw = "12K", likes = 420L, likesRaw = "420"),
            ),
            accountVerified = true,
        )
        assertFalse(dropComp.isStrongImmediateMatch(targetMetricCount = 2))

        // 5. Account header check finds handle at index 11 past toolbar icons/stats.
        val deepHeader = ExactFindScreenSnapshot(
            visibleTexts = listOf("Back", "More", "Share", "120", "posts", "14K", "followers", "300", "following", "Follow", "Message", "creator_one"),
            orderedLines = listOf("Back", "More", "Share", "120", "posts", "14K", "followers", "300", "following", "Follow", "Message", "creator_one"),
        )
        assertTrue(ExactFindAdapterRegistry.instagram.verifyAccountHeader("@creator_one", deepHeader))
    }

    @Test
    fun storySectionViewerRingSafetyAndExpiryWork() {
        // 1. Instagram, Facebook, and Generic apps map "story" to "Story" instead of aborting.
        assertEquals("Story", ExactFindAdapterRegistry.instagram.strictSectionFor("story"))
        assertEquals("Story", ExactFindAdapterRegistry.facebook.strictSectionFor("story"))
        assertEquals("Story", ExactFindAdapterRegistry.forAppOrDefault("com.example.someapp", "SomeApp").strictSectionFor("story"))
        assertTrue(ExactFindPipeline.isStoryContentType("story"))
        assertTrue(ExactFindPipeline.isStoryContentType("Story"))
        assertFalse(ExactFindPipeline.isStoryContentType("reel"))

        // 2. Story viewer detection recognizes active IG/FB stories and rejects profile grids.
        val igStoryViewer = ExactFindScreenSnapshot(
            visibleTexts = listOf("creator_one", "2h", "Send message"),
            orderedLines = listOf("creator_one", "2h", "Send message"),
            viewIds = mapOf("com.instagram.android:id/reply_composer" to "Send message"),
            isProfileGrid = false,
        )
        assertTrue(ExactFindAdapterRegistry.instagram.isOpenContentScreen("story", igStoryViewer))
        assertFalse(ExactFindAdapterRegistry.instagram.isOpenContentScreen("story", igStoryViewer.copy(isProfileGrid = true)))

        val igStoryByReplyText = ExactFindScreenSnapshot(
            visibleTexts = listOf("creator_one", "Reply to creator_one..."),
            orderedLines = listOf("creator_one", "Reply to creator_one..."),
            isProfileGrid = false,
        )
        assertTrue(ExactFindAdapterRegistry.instagram.isOpenContentScreen("story", igStoryByReplyText))

        val fbStoryViewer = ExactFindScreenSnapshot(
            visibleTexts = listOf("Creator Page", "Send message"),
            viewIds = mapOf("com.facebook.katana:id/story_viewer_root" to ""),
            isProfileGrid = false,
        )
        assertTrue(ExactFindAdapterRegistry.facebook.isOpenContentScreen("story", fbStoryViewer))

        // 3. Story unavailable / expired detection.
        assertTrue(ExactFindPipeline.isStoryUnavailableScreen(listOf("This story is unavailable.")))
        assertTrue(ExactFindPipeline.isStoryUnavailableScreen(listOf("Story unavailable")))
        assertTrue(ExactFindPipeline.isStoryUnavailableScreen(listOf("This story is no longer available")))
        assertFalse(ExactFindPipeline.isStoryUnavailableScreen(listOf("creator_one", "Sunset coffee", "2h")))

        // 4. Story ring opening allowed ONLY on non-conversation apps; WhatsApp/photos/actions remain blocked.
        assertTrue(ExactFindActionSafety.isAllowedStoryRingNode("", "creator_one's story", "com.instagram.android:id/row_profile_header_imageview", isConversationApp = false))
        assertTrue(ExactFindActionSafety.isAllowedStoryRingNode("", "View story", "", isConversationApp = false))
        assertTrue(ExactFindAdapterRegistry.instagram.isSectionTabNode("Story", "", "creator_one's story", ""))
        assertFalse(ExactFindActionSafety.isAllowedStoryRingNode("", "creator_one's story", "", isConversationApp = true))
        assertFalse(ExactFindActionSafety.isAllowedStoryRingNode("", "Profile photo", "com.whatsapp:id/contact_photo", isConversationApp = false))
        assertFalse(ExactFindActionSafety.isAllowedStoryRingNode("Follow", "", "", isConversationApp = false))
        assertFalse(ExactFindActionSafety.isAllowedStoryRingNode("Send message", "", "com.instagram.android:id/reply_composer", isConversationApp = false))
        assertTrue(ExactFindActionSafety.isForbiddenInteraction("", "Profile photo", "com.whatsapp:id/contact_photo"))
    }

    @Test
    fun screenRecordingRulesTimelineAndPruningWork() {
        // 1. Scaled dimensions preserve aspect ratio and stay even for H.264 encoders.
        val (w, h) = ScreenRecordingRules.computeScaledSize(1080, 2400, RecordingQuality.BALANCED_720P)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
        assertTrue(w <= 720 && h <= 1280)

        // 2. Oldest clips are pruned first while active clip is never deleted.
        val c1 = ScreenRecordingRecord("r1", "/tmp/r1.mp4", 1_000L, 11_000L, 10_000L, 400L, 720, 1280, 30, "720p")
        val c2 = ScreenRecordingRecord("r2", "/tmp/r2.mp4", 12_000L, 22_000L, 10_000L, 400L, 720, 1280, 30, "720p")
        val c3 = ScreenRecordingRecord("r3", "/tmp/r3.mp4", 23_000L, 33_000L, 10_000L, 400L, 720, 1280, 30, "720p")
        val pruned = ScreenRecordingRules.selectClipsToPrune(listOf(c1, c2, c3), maxBytes = 850L, activeFilePath = "/tmp/r3.mp4")
        assertEquals(listOf("r1"), pruned.map { it.id })

        // 3. Timestamp seek finds exact clip and clamped offset.
        val hit = ScreenRecordingRules.findRecordingForTimestamp(listOf(c1, c2, c3), timestampMs = 17_000L)
        assertNotNull(hit)
        assertEquals("r2", hit?.recording?.id)
        assertEquals(5_000L, hit?.offsetMs)
        assertNull(ScreenRecordingRules.findRecordingForTimestamp(listOf(c1, c2), timestampMs = 99_000L))

        // 4. Marker deduplication avoids spam for identical consecutive screens.
        val markers = listOf(
            RecordingAppMarker(offsetMs = 0L, timestampMs = 1_000L, appLabel = "Instagram", packageName = "com.instagram.android", contentType = "reel", title = "Sunset"),
        )
        assertFalse(ScreenRecordingRules.shouldAppendMarker(markers, "Instagram", "reel", "Sunset", 2_000L))
        assertTrue(ScreenRecordingRules.shouldAppendMarker(markers, "Instagram", "reel", "Coffee", 2_500L))
        assertTrue(ScreenRecordingRules.shouldAppendMarker(markers, "YouTube", "video", "Tutorial", 3_000L))

        // 5. Formatting helpers.
        assertEquals("0:05", ScreenRecordingRules.formatOffsetClock(5_000L))
        assertEquals("1:05:09", ScreenRecordingRules.formatOffsetClock(3_909_000L))
        assertEquals("1.5 MB", ScreenRecordingRules.formatFileSize((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun googleAppResolutionAndDirectUrlRulesWork() {
        // 1. Package-level distinction across Google apps.
        assertEquals("Google AI Studio", GoogleAppNameResolver.resolveExactLabel("com.android.chrome", "Chrome", url = "https://aistudio.google.com/prompts/new_chat"))
        assertEquals("Gemini", GoogleAppNameResolver.resolveExactLabel("com.google.android.apps.bard", "Gemini"))
        assertEquals("Gemini", GoogleAppNameResolver.resolveExactLabel("com.android.chrome", "Chrome", url = "https://gemini.google.com/app/abc123"))
        assertEquals("NotebookLM", GoogleAppNameResolver.resolveExactLabel("com.google.android.apps.labs.language.tailwind", "NotebookLM"))
        assertEquals("Google Slides", GoogleAppNameResolver.resolveExactLabel("com.google.android.apps.docs.editors.punch", "Google Slides"))
        assertEquals("Google Docs", GoogleAppNameResolver.resolveExactLabel("com.google.android.apps.docs.editors.kix", "Google Docs"))
        assertEquals("Google Sheets", GoogleAppNameResolver.resolveExactLabel("com.google.android.apps.docs.editors.trix", "Google Sheets"))
        assertEquals("Files by Google", GoogleAppNameResolver.resolveExactLabel("com.google.android.apps.nbu.files", "Files by Google"))
        assertEquals("Google Drive Folder", GoogleAppNameResolver.resolveExactLabel("com.android.chrome", "Chrome", url = "https://drive.google.com/drive/folders/xyz"))
        assertEquals("Google Drive", GoogleAppNameResolver.resolveExactLabel("com.android.chrome", "Chrome", url = "https://drive.google.com/file/d/xyz/view"))
        assertEquals("Google Chat", GoogleAppNameResolver.resolveExactLabel("com.google.android.apps.dynamite", "Google Chat"))
        assertEquals("Google Cloud", GoogleAppNameResolver.resolveExactLabel("com.google.android.apps.cloudconsole", "Google Cloud"))
        assertEquals("Firebase Studio", GoogleAppNameResolver.resolveExactLabel("com.android.chrome", "Chrome", url = "https://firebase.studio/project/1"))
        assertEquals("Google Scholar", GoogleAppNameResolver.resolveExactLabel("com.android.chrome", "Chrome", url = "https://scholar.google.com/scholar?q=kotlin"))
        assertEquals("Google Slides", GoogleAppNameResolver.resolveExactLabel("com.android.chrome", "Chrome", url = "https://slides.new"))
        assertEquals("Chrome", GoogleAppNameResolver.resolveExactLabel("com.chrome.canary", "Chrome", url = "https://example.com/article"))

        // 2. Title fallback skips browser toolbar noise and ignores "Ask Gemini" shortcuts.
        assertEquals(
            "Google AI Studio",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.android.chrome",
                fallbackLabel = "Chrome",
                url = null,
                visibleTexts = listOf("Close", "Share", "More options", "4", "Home", "Google AI Studio - Build"),
            ),
        )
        assertEquals(
            "Chrome",
            GoogleAppNameResolver.resolveExactLabel(
                packageName = "com.android.chrome",
                fallbackLabel = "Chrome",
                url = null,
                visibleTexts = listOf("New tab", "Ask Gemini", "Search or type web address"),
            ),
        )

        // 3. Generic bare-domain canonicalization + truncation rejection.
        assertEquals("https://aistudio.google.com/prompts/12345", BrowserAndLinkRules.cleanCanonicalUrl("aistudio.google.com/prompts/12345"))
        assertEquals("https://docs.google.com/presentation/d/abc/edit", BrowserAndLinkRules.cleanCanonicalUrl("docs.google.com/presentation/d/abc/edit"))
        assertEquals("https://github.com/kaushal06-cpu/Mnemora", BrowserAndLinkRules.cleanCanonicalUrl("github.com/kaushal06-cpu/Mnemora"))
        assertNull(BrowserAndLinkRules.cleanCanonicalUrl("aistudio.google.com/prompts/abc…"))

        // 4. Direct content URL distinguishes exact items from homepages/search pages.
        assertTrue(BrowserAndLinkRules.isDirectContentUrl("https://www.instagram.com/reel/ABC123/"))
        assertTrue(BrowserAndLinkRules.isDirectContentUrl("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertTrue(BrowserAndLinkRules.isDirectContentUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(BrowserAndLinkRules.isDirectContentUrl("https://www.linkedin.com/posts/user_topic-12345"))
        assertTrue(BrowserAndLinkRules.isDirectContentUrl("https://www.pinterest.com/pin/123456789/"))
        assertTrue(BrowserAndLinkRules.isDirectContentUrl("https://x.com/user/status/987654321"))
        assertTrue(BrowserAndLinkRules.isDirectContentUrl("https://www.reddit.com/r/androiddev/comments/xyz/post/"))
        assertTrue(BrowserAndLinkRules.isDirectContentUrl("https://aistudio.google.com/prompts/12345"))
        assertFalse(BrowserAndLinkRules.isDirectContentUrl("https://www.instagram.com/creator_one/"))
        assertFalse(BrowserAndLinkRules.isDirectContentUrl("https://www.youtube.com/results?search_query=kotlin"))
        assertFalse(BrowserAndLinkRules.isDirectContentUrl("https://www.google.com/search?q=mnemora"))
        assertFalse(BrowserAndLinkRules.isDirectContentUrl("https://example.com/"))

        // 5. Universal share/clipboard extractor accepts social, Google, and generic web pages.
        val igPair = BrowserAndLinkRules.extractShareableAnyUrl("Check this https://www.instagram.com/reel/ABC123/?igsh=xyz")
        assertEquals("https://www.instagram.com/reel/ABC123/", igPair?.first)
        assertEquals("Instagram", igPair?.second)
        val aiStudioPair = BrowserAndLinkRules.extractShareableAnyUrl("aistudio.google.com/prompts/my-prompt")
        assertEquals("https://aistudio.google.com/prompts/my-prompt", aiStudioPair?.first)
        assertEquals("Google AI Studio", aiStudioPair?.second)
        val genericPair = BrowserAndLinkRules.extractShareableAnyUrl("Read https://developer.android.com/guide?utm_source=x")
        assertEquals("https://developer.android.com/guide", genericPair?.first)
        assertNull(genericPair?.second)
    }

    @Test
    fun allAppsEngagementChecklistCoversAllFiveMetrics() {
        val target = EngagementMetrics(
            views = 150_000L, viewsRaw = "1.5 lakh",
            likes = 12_400L, likesRaw = "12.4K",
            shares = 410L, sharesRaw = "410",
            comments = 98L, commentsRaw = "98",
            reposts = 27L, repostsRaw = "27",
        )
        val checklist = EngagementMetricsRules.formatTargetChecklist(target)
        assertEquals("Views: 1.5 lakh · Likes: 12.4K · Shares: 410 · Comments: 98 · Reposts: 27", checklist)
        // Verify AutoFindTarget supports directUrl.
        val afTarget = AutoFindTarget(
            packageName = "com.android.chrome",
            appLabel = "Google AI Studio",
            contentType = "page",
            accountOrChannel = null,
            title = "Prompt",
            caption = null,
            targetEngagement = target,
            searchQuery = null,
            directUrl = "https://aistudio.google.com/prompts/123",
        )
        assertEquals("https://aistudio.google.com/prompts/123", afTarget.directUrl)
    }

    @Test
    fun savedEngagementExtractsFormatsAndMatchesAcrossApps() {
        val extracted = EngagementMetricsRules.extractFromLines(
            listOf("42.1K views", "3.2K likes", "120 shares", "85 comments", "19 reposts", "640 saved"),
        )
        assertEquals(640L, extracted.saved)
        assertTrue(extracted.isSaved)
        assertTrue(extracted.formatSummary().contains("640 saved"))
        assertTrue(EngagementMetricsRules.formatTargetChecklist(extracted).contains("Saved: 640"))

        val bookmarked = EngagementMetricsRules.extractFromLines(listOf("Remove from saved"))
        assertTrue(bookmarked.isSaved)
        assertTrue(bookmarked.formatSummary().contains("Saved"))

        // Plain action button label "Save" must not falsely mark an item as saved.
        val unsavedAction = EngagementMetricsRules.extractFromLines(listOf("Save", "12 likes"))
        assertFalse(unsavedAction.isSaved)
        assertNull(unsavedAction.saved)

        val filter = EngagementMetricsRules.parseSearchFilter("saved 640 likes 3.2K")
        assertEquals(640L, filter.saved)
        assertEquals(3_200L, filter.likes)
        assertTrue(filter.matches(extracted))
        assertFalse(filter.matches(unsavedAction))

        val savedComparison = EngagementMetricsRules.formatComparison(extracted, extracted)
        assertTrue(savedComparison.contains("Sv 640/640✓"))
    }

    @Test
    fun googleAppsAndStreamingAppsAreProperlyDisambiguated() {
        assertEquals("Google AI Studio", QuestionParser.parse("What did I open in Google AI Studio?").apps.single())
        assertEquals("Files by Google", QuestionParser.parse("Show Google Files today").apps.single())
        assertEquals("Google Slides", QuestionParser.parse("Find my Google Slides presentation").apps.single())
        assertEquals("Gemini", QuestionParser.parse("Show Gemini chats").apps.single())
        assertEquals("NetMirror", QuestionParser.parse("Which movie did I watch on NetMirror?").apps.single())
        assertTrue(QuestionParser.parse("Which movie did I watch on NetMirror?").contentTypes.contains("movie"))
        assertTrue(QuestionParser.parse("Saved reels on Instagram").requireSaved)
        assertTrue(GoogleAppNameResolver.isGoogleFamilyLabel("Google AI Studio"))
        assertTrue(GoogleAppNameResolver.isGoogleFamilyLabel("Files by Google"))
        assertFalse(GoogleAppNameResolver.isGoogleFamilyLabel("NetMirror"))

        val resolvedFiles = GoogleAppNameResolver.resolveExactLabel(
            packageName = "com.google.android.apps.nbu.files",
            fallbackLabel = "Google",
        )
        assertEquals("Files by Google", resolvedFiles)
    }

    @Test
    fun streamingMovieSeriesParserAndExactFindAdapterRouteNetMirror() {
        assertTrue(BrowserAndLinkRules.isStreamingPackageOrLabel("com.netmirror.app", "NetMirror"))
        val adapter = ExactFindAdapterRegistry.forApp("com.netmirror.app", "NetMirror")
        assertNotNull(adapter)
        assertEquals("streaming", adapter?.appId)
        assertEquals("Movies", adapter?.strictSectionFor("movie"))
        assertEquals("Series", adapter?.strictSectionFor("series"))

        val seriesInfo = BrowserAndLinkRules.parseMovieOrSeriesDetails(
            rawLines = listOf("Skip Intro", "1080p", "Breaking Bad", "S02E05 (2009)", "Episodes", "0:42 / 47:10"),
            appLabel = "NetMirror",
        )
        assertNotNull(seriesInfo)
        assertEquals("series", seriesInfo?.mediaType)
        assertEquals("Breaking Bad", seriesInfo?.cleanTitle)
        assertEquals(2, seriesInfo?.season)
        assertEquals(5, seriesInfo?.episode)
        assertEquals(2009, seriesInfo?.year)
        assertEquals("Find exact series in NetMirror", BrowserAndLinkRules.findActionLabel("NetMirror", "series"))
        assertEquals("Find exact movie in NetMirror", BrowserAndLinkRules.findActionLabel("NetMirror", "movie"))
        val imdbFallback = BrowserAndLinkRules.buildSearchUrl("NetMirror", "Interstellar", "movie")
        assertTrue(imdbFallback?.startsWith("https://www.imdb.com/find/?q=") == true)
    }

    @Test
    fun memoryQueryEngineSearchesExactLinksSavedAndMostLiked() {
        val now = ZonedDateTime.of(2027, 1, 2, 12, 0, 0, 0, ZoneId.of("UTC"))
        val ts = now.toInstant().toEpochMilli()
        val ytItem = ScreenItemRecord(
            id = "yt-1",
            eventKind = "screen_item",
            contentType = "video",
            packageName = "com.google.android.youtube",
            appLabel = "YouTube",
            title = "Kotlin Deep Dive",
            caption = null,
            accountOrChannel = "@kotlin",
            folder = null,
            fileName = null,
            urlOrDeepLink = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            linkOrigin = "exact_share",
            searchWords = null,
            startTimeMs = ts - 60_000L,
            endTimeMs = ts,
            timezoneId = "UTC",
            sourceOrigin = "accessibility",
            uniqueImageId = null,
            encryptedSnapshotPath = null,
            mediaDurationMs = null,
            mediaPositionMs = null,
            skimmed = false,
            uncertain = false,
            engagement = EngagementMetrics(likes = 5_000L, likesRaw = "5K", saved = 250L, savedRaw = "250", isSaved = true),
        )
        val liItem = ytItem.copy(
            id = "li-1",
            packageName = "com.linkedin.android",
            appLabel = "LinkedIn",
            title = "Compose tips",
            urlOrDeepLink = "https://www.linkedin.com/posts/dev_compose-123",
            engagement = EngagementMetrics(likes = 12_000L, likesRaw = "12K", comments = 400L, commentsRaw = "400"),
        )
        val savedAnswer = MemoryQueryEngine.answer(
            question = "Show saved items",
            switches = emptyList(),
            items = listOf(ytItem, liItem),
            gaps = emptyList(),
            now = now,
        )
        assertEquals(listOf("yt-1"), savedAnswer.matches.map { it.id })

        val mostLiked = MemoryQueryEngine.answer(
            question = "Most liked posts across all apps",
            switches = emptyList(),
            items = listOf(ytItem, liItem),
            gaps = emptyList(),
            now = now,
        )
        assertEquals("li-1", mostLiked.matches.firstOrNull()?.id)

        assertTrue(EngagementMetricsRules.matchesItemSearch(ytItem, "dQw4w9WgXcQ"))
        assertTrue(EngagementMetricsRules.matchesItemSearch(ytItem, "saved"))
        assertFalse(EngagementMetricsRules.matchesItemSearch(liItem, "saved"))
    }

    @Test
    fun exactReelComparisonCoversAllSixSignals() {
        val fullTarget = AutoFindTarget(
            packageName = "com.instagram.android",
            appLabel = "Instagram",
            contentType = "reel",
            accountOrChannel = "@creator_six",
            title = "Six metric reel",
            caption = "Street food night",
            targetEngagement = EngagementMetrics(
                views = 42_100L, viewsRaw = "42.1K",
                likes = 3_200L, likesRaw = "3.2K",
                shares = 120L, sharesRaw = "120",
                comments = 85L, commentsRaw = "85",
                reposts = 19L, repostsRaw = "19",
                saved = 640L, savedRaw = "640",
                isSaved = true,
            ),
            searchQuery = null,
        )
        val live = EngagementMetrics(
            views = 42_100L, viewsRaw = "42.1K",
            likes = 3_200L, likesRaw = "3.2K",
            shares = 120L, sharesRaw = "120",
            comments = 85L, commentsRaw = "85",
            reposts = 19L, repostsRaw = "19",
            saved = 640L, savedRaw = "640",
            isSaved = true,
        )

        val matcherScore = AutoFindMatcher.scoreCandidate(
            target = fullTarget,
            visibleTexts = listOf("@creator_six", "Street food night"),
            liveEngagement = live,
            allowEngagementOnlyInAccount = true,
        )
        assertTrue(matcherScore.isExactMatch)
        assertEquals(6, matcherScore.matchedMetricCount)
        assertTrue(matcherScore.matchedFields.containsAll(listOf("views", "likes", "shares", "comments", "reposts", "saved")))

        val pipelineComp = ExactFindPipeline.compareCandidate(
            target = fullTarget,
            snapshot = ExactFindScreenSnapshot(
                visibleTexts = listOf("@creator_six", "Street food night"),
                liveEngagement = live,
            ),
            accountVerified = true,
        )
        assertTrue(pipelineComp.isCandidateFit)
        assertEquals(6, pipelineComp.matchedCount)
        assertEquals(MetricCompareStatus.MATCH, pipelineComp.savedStatus)
        assertEquals(listOf("views", "likes", "shares", "comments", "reposts", "saved"), pipelineComp.allSixStatuses().map { it.first })

        // Boolean-only saved state still matches when numeric save count is absent on screen.
        val boolSavedTarget = fullTarget.copy(
            targetEngagement = EngagementMetrics(likes = 3_200L, likesRaw = "3.2K", isSaved = true),
        )
        val boolSavedComp = ExactFindPipeline.compareCandidate(
            target = boolSavedTarget,
            snapshot = ExactFindScreenSnapshot(
                visibleTexts = listOf("@creator_six", "Street food night"),
                liveEngagement = EngagementMetrics(likes = 3_200L, likesRaw = "3.2K", isSaved = true),
            ),
            accountVerified = true,
        )
        assertEquals(MetricCompareStatus.MATCH, boolSavedComp.savedStatus)
        assertEquals(2, boolSavedComp.matchedCount)
        assertTrue(boolSavedComp.isStrongImmediateMatch(targetMetricCount = 2))
    }

    @Test
    fun smartInsightsEngineComputesRhythmCreatorsDomainsTransitionsAndExports() {
        val utc = ZoneId.of("UTC")
        val base = ZonedDateTime.of(2027, 1, 2, 19, 0, 0, 0, utc).toInstant().toEpochMilli()
        val switches = listOf(
            AppSwitchRecord("s1", 1, "com.instagram.android", "Instagram", base, base + 6 * 60_000L, "UTC", "accessibility"),
            AppSwitchRecord("s2", 2, "com.android.chrome", "Chrome", base + 6 * 60_000L, base + 6 * 60_000L + 10_000L, "UTC", "accessibility"),
            AppSwitchRecord("s3", 3, "com.instagram.android", "Instagram", base + 7 * 60_000L, base + 9 * 60_000L, "UTC", "accessibility"),
            AppSwitchRecord("s4", 4, "com.android.chrome", "Chrome", base + 9 * 60_000L, base + 12 * 60_000L, "UTC", "accessibility"),
        )
        val rhythm = SmartInsightsEngine.computeActivityRhythm(switches, utc)
        assertEquals(19, rhythm.peakHour)
        assertEquals("7 PM", rhythm.peakHourLabel)
        assertEquals(4, rhythm.eveningVisits)
        assertEquals(24, rhythm.hourlyBuckets.size)

        val focus = SmartInsightsEngine.computeFocusRhythm(switches)
        assertEquals(4, focus.totalSessions)
        assertEquals(1, focus.deepFocusCount)
        assertEquals(1, focus.rapidSwitchCount)
        assertEquals("Instagram", focus.longestSessionApp)

        val transitions = SmartInsightsEngine.topTransitions(switches)
        assertEquals("Instagram", transitions.first().fromApp)
        assertEquals("Chrome", transitions.first().toApp)
        assertEquals(2, transitions.first().count)

        val item1 = ScreenItemRecord(
            id = "si-1", eventKind = "screen_item", contentType = "reel",
            packageName = "com.instagram.android", appLabel = "Instagram",
            title = "Pasta, \"Quick\" Style", caption = null, accountOrChannel = "@chef_ali",
            folder = null, fileName = null,
            urlOrDeepLink = "https://www.instagram.com/reel/abc123/", linkOrigin = "exact_share",
            searchWords = null, startTimeMs = base, endTimeMs = base + 30_000L,
            timezoneId = "UTC", sourceOrigin = "accessibility",
            uniqueImageId = null, encryptedSnapshotPath = null,
            mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
            engagement = EngagementMetrics(views = 10_000L, likes = 800L, saved = 45L, isSaved = true),
        )
        val item2 = item1.copy(
            id = "si-2", contentType = "post", startTimeMs = base + 60_000L,
            urlOrDeepLink = "https://www.instagram.com/p/xyz789/",
            engagement = EngagementMetrics(likes = 200L),
        )
        val creators = SmartInsightsEngine.topCreators(listOf(item1, item2))
        assertEquals("@chef_ali", creators.first().accountLabel)
        assertEquals(2, creators.first().itemCount)
        assertEquals(1, creators.first().savedCount)
        assertEquals(1_000L, creators.first().totalLikes)

        val domains = SmartInsightsEngine.topDomains(listOf(item1, item2))
        assertEquals("instagram.com", domains.first().domain)
        assertEquals(2, domains.first().linkCount)

        val breakdown = SmartInsightsEngine.contentTypeBreakdown(listOf(item1, item2))
        assertEquals(2, breakdown.size)

        val md = SmartInsightsEngine.buildMarkdownDigest(LocalDate.of(2027, 1, 2), switches, listOf(item1, item2), utc)
        assertTrue(md.contains("# Mnemora Digest — 2027-01-02"))
        assertTrue(md.contains("@chef_ali"))
        assertTrue(md.contains("instagram.com"))

        val csv = SmartInsightsEngine.buildCsvExport(listOf(item1))
        assertTrue(csv.startsWith("timestamp,app,type,title,account,url,"))
        assertTrue(csv.contains("\"Pasta, \"\"Quick\"\" Style\""))
        assertTrue(csv.contains(",45,10000,800,"))
    }

    @Test
    fun askEngineHandlesExactPhrasesAccountsExclusionsTimeRangesAnalyticsAndTypos() {
        val utc = ZoneId.of("UTC")
        val now = ZonedDateTime.of(2027, 1, 2, 18, 0, 0, 0, utc)
        val t14 = ZonedDateTime.of(2027, 1, 2, 14, 30, 0, 0, utc).toInstant().toEpochMilli()
        val t15 = ZonedDateTime.of(2027, 1, 2, 15, 10, 0, 0, utc).toInstant().toEpochMilli()

        val switches = listOf(
            AppSwitchRecord("sw1", 1, "org.telegram.messenger", "Telegram", t14 - 5 * 60_000L, t14, "UTC", "accessibility"),
            AppSwitchRecord("sw2", 2, "com.google.android.youtube", "YouTube", t14, t15, "UTC", "accessibility"),
            AppSwitchRecord("sw3", 3, "com.instagram.android", "Instagram", t15, t15 + 10 * 60_000L, "UTC", "accessibility"),
        )
        val items = listOf(
            ScreenItemRecord(
                id = "a1", eventKind = "screen_item", contentType = "video",
                packageName = "com.google.android.youtube", appLabel = "YouTube",
                title = "Mastering Kotlin Flow Architecture", caption = "Complete guide to state flow pipelines",
                accountOrChannel = "@kotlin_dev", folder = null, fileName = null,
                urlOrDeepLink = "https://www.youtube.com/watch?v=flow123", linkOrigin = "exact_share",
                searchWords = null, startTimeMs = t14 + 60_000L, endTimeMs = t14 + 120_000L,
                timezoneId = "UTC", sourceOrigin = "accessibility",
                uniqueImageId = null, encryptedSnapshotPath = null,
                mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
                engagement = EngagementMetrics(likes = 4_000L, saved = 300L, isSaved = true),
            ),
            ScreenItemRecord(
                id = "a2", eventKind = "screen_item", contentType = "reel",
                packageName = "com.instagram.android", appLabel = "Instagram",
                title = "Quick Espresso Shot Tutorial", caption = "Dial in coffee beans without bitterness",
                accountOrChannel = "@coffee_lab", folder = null, fileName = null,
                urlOrDeepLink = null, linkOrigin = "not_captured",
                searchWords = null, startTimeMs = t15 + 60_000L, endTimeMs = t15 + 90_000L,
                timezoneId = "UTC", sourceOrigin = "accessibility",
                uniqueImageId = null, encryptedSnapshotPath = null,
                mediaDurationMs = null, mediaPositionMs = null, skimmed = false, uncertain = false,
                engagement = EngagementMetrics(likes = 1_200L),
            ),
        )

        // Exact quoted phrase
        val quoted = MemoryQueryEngine.answer("find \"kotlin flow\"", switches, items, emptyList(), now = now)
        assertEquals(listOf("a1"), quoted.matches.map { it.id })
        assertNotNull(quoted.directAnswer)

        // Exclusion filter
        val excluded = MemoryQueryEngine.answer("items today without espresso", switches, items, emptyList(), now = now)
        assertEquals(listOf("a1"), excluded.matches.map { it.id })

        // @account filter
        val acct = MemoryQueryEngine.answer("show items from @coffee_lab", switches, items, emptyList(), now = now)
        assertEquals(listOf("a2"), acct.matches.map { it.id })

        // Direct links only filter
        val links = MemoryQueryEngine.answer("items with exact links", switches, items, emptyList(), now = now)
        assertEquals(listOf("a1"), links.matches.map { it.id })

        // Time range "between 2 pm and 3 pm"
        val ranged = MemoryQueryEngine.answer("what did I watch between 2 pm and 3 pm?", switches, items, emptyList(), now = now)
        assertEquals(listOf("a1"), ranged.matches.map { it.id })

        // Before <App> sequence
        val beforeYt = MemoryQueryEngine.answer("what did I open before YouTube?", switches, items, emptyList(), now = now)
        assertEquals("Telegram", beforeYt.matches.firstOrNull()?.appLabel)

        // Time spent & top apps
        val timeSpent = MemoryQueryEngine.answer("how long was I on YouTube today?", switches, items, emptyList(), now = now)
        assertEquals(QueryIntent.TIME_SPENT, QuestionParser.parse("how long was I on YouTube today?", now).intent)
        assertTrue(timeSpent.directAnswer.orEmpty().contains("40 m"))

        // Count summary
        val countAns = MemoryQueryEngine.answer("how many items today?", switches, items, emptyList(), now = now)
        assertEquals(QueryIntent.COUNT_SUMMARY, QuestionParser.parse("how many items today?", now).intent)
        assertTrue(countAns.directAnswer.orEmpty().contains("2 matching record"))

        // Top creators
        val creators = MemoryQueryEngine.answer("top creators today", switches, items, emptyList(), now = now)
        assertEquals(QueryIntent.TOP_CREATORS, QuestionParser.parse("top creators today", now).intent)
        assertEquals(2, creators.matches.size)

        // First activity
        val firstAct = MemoryQueryEngine.answer("what was my first app today?", switches, items, emptyList(), now = now)
        assertEquals("Telegram", firstAct.matches.firstOrNull()?.appLabel)

        // Safe typo tolerance (>= 5 chars)
        val typo = MemoryQueryEngine.answer("espreso tutrial", switches, items, emptyList(), now = now)
        assertEquals(listOf("a2"), typo.matches.map { it.id })
    }
}




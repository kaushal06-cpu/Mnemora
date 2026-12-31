package app.mnemora

import app.mnemora.domain.HashingAndSafety
import app.mnemora.domain.QueryIntent
import app.mnemora.domain.QuestionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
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
}

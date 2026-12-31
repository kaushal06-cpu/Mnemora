package app.mnemora.domain

import java.security.MessageDigest

/**
 * Ported pure Kotlin hashing and face-cluster safety rules.
 * Zero Android framework imports so JUnit tests run fast on JVM.
 */
object HashingAndSafety {

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * 64-bit difference hash (dHash) from 9x8 (72) grayscale luminance samples.
     */
    fun dHashFromLuminance(gray9x8: IntArray): String {
        require(gray9x8.size == 72) { "Expected 72 luminance values (9x8), got ${gray9x8.size}" }
        val bits = StringBuilder(64)
        for (row in 0 until 8) {
            for (col in 0 until 8) {
                val left = gray9x8[row * 9 + col]
                val right = gray9x8[row * 9 + col + 1]
                bits.append(if (left > right) '1' else '0')
            }
        }
        val hex = StringBuilder(16)
        for (i in 0 until 64 step 4) {
            hex.append(bits.substring(i, i + 4).toInt(2).toString(16))
        }
        return hex.toString()
    }

    fun hammingDistance(hashA: String, hashB: String): Int {
        val a = hashA.padEnd(16, '0').take(16)
        val b = hashB.padEnd(16, '0').take(16)
        var distance = 0
        for (i in 0 until 16) {
            var x = a[i].digitToInt(16) xor b[i].digitToInt(16)
            while (x > 0) {
                distance += x and 1
                x = x shr 1
            }
        }
        return distance
    }

    enum class FaceClusterAction { MERGE, UNSURE, NEW_CLUSTER }

    data class FaceClusterDecision(
        val action: FaceClusterAction,
        val confidence: Float,
        val reason: String,
    )

    /**
     * Hard invariant: splitting one person into two groups is acceptable;
     * mixing two different people into one group is a bug.
     * Doubtful or narrow-margin faces are always routed to UNSURE for manual review.
     */
    fun assignFaceCluster(
        bestSimilarity: Float,
        secondBestSimilarity: Float,
        mergeThreshold: Float = 0.84f,
        minMargin: Float = 0.08f,
    ): FaceClusterDecision {
        val margin = bestSimilarity - secondBestSimilarity
        return when {
            bestSimilarity >= mergeThreshold && margin >= minMargin -> FaceClusterDecision(
                action = FaceClusterAction.MERGE,
                confidence = bestSimilarity.coerceAtMost(0.99f),
                reason = "Similarity ${(bestSimilarity * 100).toInt()}% with margin ${"%.2f".format(margin)}."
            )
            bestSimilarity >= mergeThreshold - 0.14f -> FaceClusterDecision(
                action = FaceClusterAction.UNSURE,
                confidence = bestSimilarity,
                reason = if (margin < minMargin) {
                    "Narrow margin (${"%.2f".format(margin)} < $minMargin); held for review so two people are never merged."
                } else {
                    "Similarity below merge floor; held for review."
                }
            )
            else -> FaceClusterDecision(
                action = FaceClusterAction.NEW_CLUSTER,
                confidence = 0.72f,
                reason = "Distinct from existing face clusters; created a new unnamed group."
            )
        }
    }
}

package app.mnemora.domain

import kotlin.math.sqrt

/**
 * Result of scoring one memory document against a user query using on-device hybrid retrieval
 * (direct keywords + concept/synonym expansion + character n-gram vector cosine similarity).
 */
data class SemanticScore(
    val score: Double,
    val directMatches: List<String>,
    val conceptMatches: List<String>,
    val vectorSimilarity: Double,
) {
    val isMatch: Boolean get() = score >= LocalSemanticEngine.MIN_MATCH_SCORE
}

/**
 * Zero-cloud, pure-JVM on-device semantic retrieval helper for the Mnemora Intelligence Engine.
 * Understands related concepts (e.g., "black shoes advertisement" matching "Sponsored" +
 * "running sneakers", or "beautiful mountain picture" matching "snowy ridge trail" photo)
 * without sending any user data off the device.
 */
object LocalSemanticEngine {

    const val MIN_MATCH_SCORE = 0.28
    private const val VECTOR_DIMS = 128

    // Concept groups link natural user phrasing to typical captured screen/OCR/label wording.
    private val conceptGroups: List<Set<String>> = listOf(
        setOf("ad", "ads", "advertisement", "advert", "sponsored", "promoted", "promo", "partnership", "commercial", "campaign"),
        setOf("shoe", "shoes", "sneaker", "sneakers", "footwear", "boot", "boots", "runner", "running", "kicks", "trainer", "trainers"),
        setOf("jacket", "jackets", "coat", "coats", "hoodie", "hoodies", "blazer", "outerwear", "apparel", "clothing", "shirt", "outfit", "wear"),
        setOf("mountain", "mountains", "peak", "peaks", "ridge", "trail", "hike", "hiking", "trek", "hill", "hills", "alps", "summit", "nature", "scenic", "landscape", "waterfall"),
        setOf("picture", "photo", "image", "pic", "snapshot", "screenshot", "gallery", "wallpaper"),
        setOf("car", "cars", "vehicle", "auto", "automobile", "sedan", "suv", "coupe", "truck", "drive", "driving", "motor"),
        setOf("video", "clip", "reel", "short", "movie", "watch", "tutorial", "walkthrough", "lecture"),
        setOf("recipe", "cook", "cooking", "food", "meal", "dish", "ramen", "pasta", "bake", "baking", "kitchen", "ingredients"),
        setOf("coffee", "espresso", "latte", "cappuccino", "brew", "beans", "cafe", "roast", "pourover"),
        setOf("code", "coding", "programming", "developer", "dev", "software", "android", "kotlin", "compose", "coroutine", "coroutines", "migration", "app"),
        setOf("chat", "message", "messages", "text", "dm", "conversation", "reply", "group", "talk"),
        setOf("buy", "shop", "shopping", "store", "order", "purchase", "price", "deal", "discount", "sale", "offer"),
        setOf("travel", "trip", "flight", "hotel", "vacation", "tour", "station", "airport", "beach"),
        setOf("music", "song", "track", "audio", "playlist", "album", "artist", "synthwave", "podcast"),
        setOf("work", "job", "career", "office", "resume", "interview", "startup", "company", "business", "team"),
        setOf("fitness", "workout", "gym", "exercise", "marathon", "training", "health"),
        setOf("book", "article", "read", "reading", "blog", "post", "news", "guide", "docs", "notes"),
        setOf("beautiful", "stunning", "scenic", "amazing", "gorgeous", "cozy", "aesthetic", "nice", "pretty", "cool"),
    )

    private val termToGroupIndices: Map<String, List<Int>> = buildMap {
        conceptGroups.forEachIndexed { idx, group ->
            group.forEach { term ->
                val existing = get(term).orEmpty()
                put(term, existing + idx)
            }
        }
    }

    private val queryNoise = setOf(
        "beautiful", "nice", "good", "cool", "pretty", "amazing", "great", "little", "thing",
        "stuff", "some", "that", "this", "there", "where", "which", "when", "what", "here",
    )

    fun tokenize(text: String): List<String> = text
        .lowercase()
        .replace(Regex("""[^a-z0-9\s]"""), " ")
        .split(Regex("""\s+"""))
        .filter { it.length >= 2 }

    /** Light suffix normalization so plurals/gerunds align ("running" -> "runn", "mountains" -> "mountain"). */
    fun stem(token: String): String {
        val t = token.lowercase()
        if (t.length <= 3) return t
        return when {
            t.endsWith("ies") && t.length > 4 -> t.dropLast(3) + "y"
            t.endsWith("ing") && t.length > 5 -> t.dropLast(3)
            t.endsWith("ed") && t.length > 4 -> t.dropLast(2)
            t.endsWith("es") && t.length > 4 -> t.dropLast(2)
            t.endsWith("s") && !t.endsWith("ss") && t.length > 3 -> t.dropLast(1)
            else -> t
        }
    }

    /** Returns concept-group peers (excluding the term itself) for a query token. */
    fun expandedPeers(token: String): Set<String> {
        val lower = token.lowercase()
        val stemmed = stem(lower)
        val indices = (termToGroupIndices[lower].orEmpty() + termToGroupIndices[stemmed].orEmpty()).distinct()
        if (indices.isEmpty()) return emptySet()
        return buildSet {
            indices.forEach { idx -> addAll(conceptGroups[idx]) }
            remove(lower)
        }
    }

    /** Builds a normalized character 3-gram + token vector using deterministic FNV-1a hashing. */
    fun buildEmbeddingVector(text: String): FloatArray {
        val vec = FloatArray(VECTOR_DIMS)
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return vec
        for (tok in tokens) {
            val s = stem(tok)
            addHashed(vec, "t:$s", 1.8f)
            if (tok.length >= 3) {
                for (i in 0..tok.length - 3) {
                    addHashed(vec, tok.substring(i, i + 3), 0.7f)
                }
            }
            // Add mild concept-group activation so synonyms share vector space.
            val indices = termToGroupIndices[tok].orEmpty() + termToGroupIndices[s].orEmpty()
            for (gIdx in indices.distinct()) {
                addHashed(vec, "c:$gIdx", 1.25f)
            }
        }
        val norm = sqrt(vec.fold(0.0) { acc, v -> acc + (v * v) }).toFloat()
        if (norm > 0f) {
            for (i in vec.indices) vec[i] /= norm
        }
        return vec
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
        if (a.size != b.size || a.isEmpty()) return 0.0
        var dot = 0.0
        for (i in a.indices) {
            dot += (a[i] * b[i])
        }
        return dot.coerceIn(0.0, 1.0)
    }

    /**
     * Scores a document against query keywords using hybrid retrieval:
     * direct exact/stemmed hits + concept expansion + character/concept vector cosine similarity.
     */
    fun scoreDocument(
        queryKeywords: List<String>,
        documentText: String,
    ): SemanticScore {
        val cleanKeywords = queryKeywords
            .map { it.lowercase().trim() }
            .filter { it.length >= 2 }
            .distinct()
        if (cleanKeywords.isEmpty() || documentText.isBlank()) {
            return SemanticScore(0.0, emptyList(), emptyList(), 0.0)
        }

        val docLower = documentText.lowercase()
        val docTokens = tokenize(docLower)
        val docStems = docTokens.map { stem(it) }.toSet()
        val docTokenSet = docTokens.toSet()

        val direct = mutableListOf<String>()
        val concepts = mutableListOf<String>()
        var weightedHits = 0.0
        var totalWeight = 0.0

        for (kw in cleanKeywords) {
            val weight = if (kw in queryNoise) 0.4 else 1.0
            totalWeight += weight
            val kwStem = stem(kw)
            val isDirect = docLower.contains(kw) || kwStem in docStems
            if (isDirect) {
                direct.add(kw)
                weightedHits += weight
            } else {
                val peerHit = expandedPeers(kw).firstOrNull { peer ->
                    peer in docTokenSet || stem(peer) in docStems || (peer.length >= 4 && docLower.contains(peer))
                }
                if (peerHit != null) {
                    concepts.add("$kw≈$peerHit")
                    weightedHits += weight * 0.78
                }
            }
        }

        val lexicalScore = if (totalWeight > 0.0) (weightedHits / totalWeight) else 0.0
        val vecSim = cosineSimilarity(
            buildEmbeddingVector(cleanKeywords.joinToString(" ")),
            buildEmbeddingVector(docLower),
        )

        val combined = when {
            direct.isEmpty() && concepts.isEmpty() -> {
                // Pure vector similarity only matches when strongly aligned.
                if (vecSim >= 0.42) vecSim * 0.7 else 0.0
            }
            else -> (lexicalScore * 0.72 + vecSim * 0.28).coerceIn(0.0, 1.0)
        }

        return SemanticScore(
            score = combined,
            directMatches = direct,
            conceptMatches = concepts,
            vectorSimilarity = vecSim,
        )
    }

    private fun addHashed(vec: FloatArray, feature: String, weight: Float) {
        var h = 0x811c9dc5.toInt()
        for (ch in feature) {
            h = h xor ch.code
            h *= 0x01000193
        }
        val idx = (h and Int.MAX_VALUE) % vec.size
        val sign = if (((h ushr 31) and 1) == 0) 1f else -1f
        vec[idx] += sign * weight
    }
}

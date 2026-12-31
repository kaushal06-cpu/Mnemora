package app.mnemora.browser

import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.HashingAndSafety
import app.mnemora.domain.YouTubeCandidate
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

sealed class YouTubeLookupResult {
    data class Matched(
        val url: String,
        val videoTitle: String,
        val note: String,
        val fromCache: Boolean,
    ) : YouTubeLookupResult()

    data class NotConfigured(val message: String) : YouTubeLookupResult()
    data class NotFound(val message: String) : YouTubeLookupResult()
    data class Failed(val message: String) : YouTubeLookupResult()
}

/**
 * Optional YouTube Data API v3 lookup using ONLY the user's own API key.
 * Sends only the video title and channel name. Compares video length when known.
 * Caches every result inside encrypted SQLCipher capture_meta to preserve daily quota.
 */
object YouTubeLookupClient {

    fun lookupAndSave(
        store: AppSwitchStore,
        itemId: String,
        title: String,
        channel: String?,
        targetDurationMs: Long?,
    ): YouTubeLookupResult {
        val apiKey = store.getYouTubeApiKey()?.trim()
        if (apiKey.isNullOrBlank()) {
            return YouTubeLookupResult.NotConfigured(
                "Add your own YouTube Data API v3 key in Settings to enable optional video search."
            )
        }
        val query = listOfNotNull(title.takeIf { it.isNotBlank() }, channel?.takeIf { it.isNotBlank() })
            .joinToString(" ")
            .trim()
        if (query.isBlank()) {
            return YouTubeLookupResult.NotFound("No video title or channel was captured to search.")
        }

        val cacheKey = "yt_cache_${HashingAndSafety.sha256Hex(query.lowercase().toByteArray()).take(24)}"
        store.getEncryptedMeta(cacheKey)?.let { cachedJson ->
            runCatching {
                val obj = JSONObject(cachedJson)
                val url = obj.getString("url")
                val videoTitle = obj.optString("title", title)
                val note = obj.optString("note", "matched by search")
                store.updateItemLink(itemId, url, "youtube_search", note)
                return YouTubeLookupResult.Matched(url, videoTitle, note, fromCache = true)
            }
        }

        return try {
            val encodedQ = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
            val encodedKey = URLEncoder.encode(apiKey, StandardCharsets.UTF_8.name())
            val searchUrl = "https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&maxResults=5&q=$encodedQ&key=$encodedKey"
            val searchJson = JSONObject(httpGet(searchUrl))
            val items = searchJson.optJSONArray("items")
            if (items == null || items.length() == 0) {
                return YouTubeLookupResult.NotFound("No matching YouTube video found by search.")
            }

            val rawCandidates = mutableListOf<YouTubeCandidate>()
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val id = item.optJSONObject("id")?.optString("videoId").orEmpty()
                val snippet = item.optJSONObject("snippet")
                if (id.isNotBlank()) {
                    rawCandidates.add(
                        YouTubeCandidate(
                            videoId = id,
                            title = snippet?.optString("title").orEmpty(),
                            channelTitle = snippet?.optString("channelTitle").orEmpty(),
                            durationMs = null,
                        )
                    )
                }
            }
            if (rawCandidates.isEmpty()) {
                return YouTubeLookupResult.NotFound("No video IDs returned by YouTube search.")
            }

            // Fetch contentDetails.duration to compare video length.
            val idsCsv = rawCandidates.joinToString(",") { it.videoId }
            val durationsById = runCatching {
                val videosUrl = "https://www.googleapis.com/youtube/v3/videos?part=contentDetails&id=$idsCsv&key=$encodedKey"
                val videosJson = JSONObject(httpGet(videosUrl))
                val vItems = videosJson.optJSONArray("items")
                val map = mutableMapOf<String, Long?>()
                if (vItems != null) {
                    for (i in 0 until vItems.length()) {
                        val v = vItems.getJSONObject(i)
                        val vid = v.optString("id")
                        val iso = v.optJSONObject("contentDetails")?.optString("duration")
                        map[vid] = BrowserAndLinkRules.parseIso8601DurationMs(iso)
                    }
                }
                map
            }.getOrDefault(emptyMap())

            val enriched = rawCandidates.map { c -> c.copy(durationMs = durationsById[c.videoId]) }
            val best = BrowserAndLinkRules.selectBestYouTubeCandidate(
                candidates = enriched,
                targetTitle = title,
                targetChannel = channel,
                targetDurationMs = targetDurationMs,
            ) ?: return YouTubeLookupResult.NotFound("Could not pick a match from YouTube results.")

            val (winner, note) = best
            val cachePayload = JSONObject().apply {
                put("url", winner.url)
                put("title", winner.title)
                put("note", note)
            }.toString()
            store.setEncryptedMeta(cacheKey, cachePayload)
            store.updateItemLink(itemId, winner.url, "youtube_search", note)

            YouTubeLookupResult.Matched(
                url = winner.url,
                videoTitle = winner.title,
                note = note,
                fromCache = false,
            )
        } catch (e: Throwable) {
            YouTubeLookupResult.Failed("YouTube search failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            body
        } finally {
            conn.disconnect()
        }
    }
}

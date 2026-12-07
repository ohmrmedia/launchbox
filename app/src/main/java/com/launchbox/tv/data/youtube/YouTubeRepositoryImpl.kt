package com.launchbox.tv.data.youtube

import android.content.Context
import android.util.Log
import com.launchbox.tv.data.YouTubeCard
import com.launchbox.tv.data.YouTubeRepository
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Phase-3 REAL [YouTubeRepository] backed by the YouTube Data API v3.
 *
 * Flow (per channel id from [YouTubeConfig.channels]):
 *   1. GET /channels?part=contentDetails&id=<UC…>          -> uploads playlist id
 *   2. GET /playlistItems?part=snippet,contentDetails
 *      &playlistId=<UU…>&maxResults=<N>                     -> newest video ids/titles
 *
 * Contract (frozen): [loadVideos] NEVER throws — any network/JSON/auth failure
 * degrades to an empty list and the ribbon row simply stays hidden.
 * The key is user-supplied at runtime ([YouTubeConfig.hasKey] gates exposure);
 * no key is baked into the binary.
 *
 * Dependency-free: raw [HttpURLConnection] (project has no OkHttp/Coroutines),
 * single 8-second timeouts, 12-item cap enforced server-side via maxResults.
 */
class YouTubeRepositoryImpl(private val context: Context) : YouTubeRepository {

    override fun hasKey(): Boolean = YouTubeConfig.hasKey(context)

    override fun loadVideos(maxItems: Int): List<YouTubeCard> {
        if (!hasKey()) return emptyList()
        val key = YouTubeConfig.apiKey(context)
        val channels = YouTubeConfig.channels(context)
        if (channels.isEmpty()) {
            // No channel configured: nothing authoritative to rank. The ribbon
            // stays hidden rather than serving an unranked "trending" grab.
            Log.d(TAG, "No channels configured; skipping")
            return emptyList()
        }

        val cards = mutableListOf<YouTubeCard>()
        val seen = mutableSetOf<String>()
        val perChannel = ceilDiv(maxItems, channels.size).coerceAtLeast(3L)

        for (channel in channels) {
            try {
                val uploadsPlaylist = uploadsPlaylistId(channel, key) ?: continue
                for (item in fetchPlaylistItems(uploadsPlaylist, perChannel, key)) {
                    val videoId = item.optString("videoId")
                    if (videoId.isBlank()) continue
                    if (!seen.add(videoId)) continue
                    val snippet = item.optJSONObject("snippet")
                    val title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: "Untitled"
                    val thumbnail = if (snippet != null) thumbnailUrl(snippet) else null
                    cards.add(YouTubeCard(videoId, title, channel, thumbnail))
                    if (cards.size >= maxItems) return cards
                }
            } catch (e: Exception) {
                Log.w(TAG, "Channel $channel failed (continuing with others)", e)
            }
        }
        return cards
    }

    /** /channels -> contentDetails.relatedPlaylists.uploads */
    private fun uploadsPlaylistId(channelId: String, key: String): String? =
        getJson(
            "https://www.googleapis.com/youtube/v3/channels?part=contentDetails&id=$channelId&key=$key"
        )?.optJSONObject("contentDetails")
            ?.optJSONObject("relatedPlaylists")
            ?.optString("uploads")
            ?.takeIf { it.isNotBlank() }

    private fun fetchPlaylistItems(playlistId: String, maxResults: Long, key: String): List<org.json.JSONObject> {
        val json = getJson(
            "https://www.googleapis.com/youtube/v3/playlistItems?part=snippet,contentDetails" +
                "&playlistId=$playlistId&maxResults=$maxResults&key=$key"
        ) ?: return emptyList()
        val items = mutableListOf<org.json.JSONObject>()
        val arr = json.optJSONArray("items") ?: return items
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { items.add(it) }
        }
        return items
    }

    private fun thumbnailUrl(snippet: org.json.JSONObject): String? {
        val thumbs = snippet.optJSONObject("thumbnails") ?: return null
        return thumbs.optString("high").takeIf { it.isNotBlank() }
            ?: thumbs.optString("medium").takeIf { it.isNotBlank() }
            ?: thumbs.optString("default").takeIf { it.isNotBlank() }
    }

    /* ---------------- transport ---------------- */

    private fun getJson(url: String): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "HTTP $code on ${url.take(80)}…")
                null
            } else {
                JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            }
        } catch (e: Exception) {
            Log.w(TAG, "GET failed: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun ceilDiv(a: Int, b: Int): Long = with(a.toLong()) { (this + b - 1L) / b }

    private companion object {
        const val TAG = "YouTubeRepository"
        const val TIMEOUT_MS = 8_000
    }
}

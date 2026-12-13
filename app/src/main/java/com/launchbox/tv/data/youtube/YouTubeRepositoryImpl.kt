package com.launchbox.tv.data.youtube

import android.content.Context
import android.util.Log
import com.launchbox.tv.data.YouTubeCard
import com.launchbox.tv.data.YouTubeRepository
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Phase-6 REAL [YouTubeRepository] backed by the YouTube Data API v3.
 *
 * Per configured channel id:
 *   1. GET /channels?part=contentDetails&id=<UC…> → uploads playlist id
 *   2. GET /playlistItems?part=snippet,contentDetails → newest video ids
 *
 * No channels configured: GET /videos?chart=mostPopular (trending fallback).
 *
 * [loadVideos] NEVER throws — any network/JSON/auth failure degrades to an
 * empty list and the ribbon stays hidden. The key is user-supplied
 * ([YouTubeConfig.hasKey]); none is baked into the binary.
 */
class YouTubeRepositoryImpl(private val context: Context) : YouTubeRepository {

    override fun hasKey(): Boolean = YouTubeConfig.hasKey(context)

    override fun loadVideos(maxItems: Int): List<YouTubeCard> {
        if (!hasKey()) return emptyList()
        val key = YouTubeConfig.apiKey(context)
        val channels = YouTubeConfig.channels(context)
        return if (channels.isEmpty()) {
            loadTrending(key, maxItems)
        } else {
            loadChannels(channels, key, maxItems)
        }
    }

    private fun loadChannels(channels: List<String>, key: String, maxItems: Int): List<YouTubeCard> {
        val cards = mutableListOf<YouTubeCard>()
        val seen = mutableSetOf<String>()
        val perChannel = ceilDiv(maxItems, channels.size).coerceAtLeast(3L)
        for (channel in channels) {
            try {
                val uploadsPlaylist = uploadsPlaylistId(channel, key) ?: continue
                for (item in fetchPlaylistItems(uploadsPlaylist, perChannel, key)) {
                    val videoId = videoIdOf(item)
                    if (videoId.isBlank() || !seen.add(videoId)) continue
                    val snippet = item.optJSONObject("snippet")
                    val title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: "Untitled"
                    val channelTitle = snippet?.optString("channelTitle")?.takeIf { it.isNotBlank() }
                        ?: channel
                    cards.add(YouTubeCard(videoId, title, channelTitle, snippet?.let { thumbnailUrl(it) }))
                    if (cards.size >= maxItems) return cards
                }
            } catch (e: Exception) {
                Log.w(TAG, "Channel $channel failed (continuing with others)", e)
            }
        }
        return cards
    }

    private fun loadTrending(key: String, maxItems: Int): List<YouTubeCard> {
        val region = Locale.getDefault().country.takeIf { it.length == 2 } ?: "US"
        val json = getJson(
            "https://www.googleapis.com/youtube/v3/videos?part=snippet" +
                "&chart=mostPopular&maxResults=$maxItems&regionCode=$region&key=$key"
        ) ?: return emptyList()
        val arr = json.optJSONArray("items") ?: return emptyList()
        val cards = mutableListOf<YouTubeCard>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val videoId = item.optString("id").takeIf { it.isNotBlank() } ?: continue
            val snippet = item.optJSONObject("snippet")
            val title = snippet?.optString("title")?.takeIf { it.isNotBlank() } ?: "Untitled"
            val channel = snippet?.optString("channelTitle")?.takeIf { it.isNotBlank() } ?: "YouTube"
            cards.add(YouTubeCard(videoId, title, channel, snippet?.let { thumbnailUrl(it) }))
        }
        return cards
    }

    private fun uploadsPlaylistId(channelId: String, key: String): String? =
        getJson(
            "https://www.googleapis.com/youtube/v3/channels?part=contentDetails&id=$channelId&key=$key"
        )?.optJSONArray("items")
            ?.optJSONObject(0)
            ?.optJSONObject("contentDetails")
            ?.optJSONObject("relatedPlaylists")
            ?.optString("uploads")
            ?.takeIf { it.isNotBlank() }

    private fun fetchPlaylistItems(playlistId: String, maxResults: Long, key: String): List<JSONObject> {
        val json = getJson(
            "https://www.googleapis.com/youtube/v3/playlistItems?part=snippet,contentDetails" +
                "&playlistId=$playlistId&maxResults=$maxResults&key=$key"
        ) ?: return emptyList()
        val items = mutableListOf<JSONObject>()
        val arr = json.optJSONArray("items") ?: return items
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { items.add(it) }
        }
        return items
    }

    private fun videoIdOf(item: JSONObject): String {
        val fromDetails = item.optJSONObject("contentDetails")?.optString("videoId").orEmpty()
        if (fromDetails.isNotBlank()) return fromDetails
        val fromSnippet = item.optJSONObject("snippet")
            ?.optJSONObject("resourceId")
            ?.optString("videoId")
            .orEmpty()
        if (fromSnippet.isNotBlank()) return fromSnippet
        return item.optString("videoId")
    }

    private fun thumbnailUrl(snippet: JSONObject): String? {
        val thumbs = snippet.optJSONObject("thumbnails") ?: return null
        for (name in arrayOf("high", "medium", "default")) {
            val url = thumbs.optJSONObject(name)?.optString("url")?.takeIf { it.isNotBlank() }
            if (url != null) return url
        }
        return null
    }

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

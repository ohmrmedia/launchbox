package com.launchbox.tv.ui

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads one background file into app-private storage
 * (`files/backgrounds/`). Thumbs may already be packed in assets; media is
 * fetched on demand from the catalog URL (GitHub Releases).
 */
object BackgroundStore {

    fun dir(context: Context): File =
        File(context.filesDir, "backgrounds").apply { mkdirs() }

    fun mediaFile(context: Context, item: HomeBackground.Item): File =
        File(dir(context), item.fileName)

    fun isCached(context: Context, item: HomeBackground.Item): Boolean {
        val f = mediaFile(context, item)
        return f.isFile && f.length() > 0
    }

    /**
     * Ensure [item] is on disk. Returns false on HTTP/IO failure.
     * Safe to call off the main thread.
     */
    fun ensure(context: Context, item: HomeBackground.Item): Boolean {
        if (isCached(context, item)) return true
        return download(item.url, mediaFile(context, item), token(context))
    }

    fun ensureThumb(context: Context, item: HomeBackground.Item): File? {
        if (item.thumbUrl.isBlank()) return null
        val dest = File(dir(context), "thumb_${item.fileName.substringBeforeLast('.')}.jpg")
        if (dest.isFile && dest.length() > 0) return dest
        return if (download(item.thumbUrl, dest, token(context))) dest else null
    }

    fun saveCatalog(context: Context, json: String) {
        File(dir(context), "catalog.json").writeText(json)
    }

    fun cachedCatalog(context: Context): String? {
        val f = File(dir(context), "catalog.json")
        if (!f.isFile || f.length() == 0L) return null
        return try { f.readText() } catch (_: Exception) { null }
    }

    fun fetchText(url: String, context: Context, accept: String = "*/*"): String? {
        val tmp = File(dir(context), "fetch.tmp")
        if (!download(url, tmp, token(context), accept)) return null
        return try { tmp.readText() } catch (_: Exception) { null }
    }

    fun fetchTo(url: String, dest: File, context: Context, accept: String = "*/*"): Boolean =
        download(url, dest, token(context), accept)

    private fun token(context: Context): String? {
        val t = context.getSharedPreferences(HomeBackground.PREFS, Context.MODE_PRIVATE)
            .getString(HomeBackground.KEY_GITHUB_TOKEN, "")
            ?.trim()
            .orEmpty()
        return t.ifBlank { null }
    }

    private fun download(
        url: String,
        dest: File,
        token: String?,
        accept: String = "*/*"
    ): Boolean {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.absolutePath + ".part")
        var current = url
        var auth = token
        var hops = 0
        try {
            while (hops < 6) {
                hops++
                val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "LaunchBox/0.1")
                    setRequestProperty("Accept", accept)
                    if (!auth.isNullOrBlank()) {
                        setRequestProperty("Authorization", "Bearer $auth")
                    }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val next = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (next.isNullOrBlank()) return false
                    current = next
                    // Do not forward a GitHub PAT to CloudFront/S3.
                    if (!current.contains("github.com", ignoreCase = true)) auth = null
                    continue
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    return false
                }
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output -> input.copyTo(output) }
                }
                conn.disconnect()
                if (tmp.length() <= 0L) {
                    tmp.delete()
                    return false
                }
                if (dest.exists()) dest.delete()
                return tmp.renameTo(dest)
            }
        } catch (_: Exception) {
            tmp.delete()
            return false
        }
        return false
    }
}

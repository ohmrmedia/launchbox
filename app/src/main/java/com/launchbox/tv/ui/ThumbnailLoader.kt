package com.launchbox.tv.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/**
 * Phase-3 hand-rolled remote-image loader (no Glide/Picasso/Coil — project
 * policy), sized for TV:
 *
 *  - [LruCache] keyed by URL, byte-budget bounded (default 10 MB) — TV boxes
 *    run 2 GB RAM and leaky bitmaps were a Phase-2 crash class.
 *  - Fixed 3-thread pool (ribbon rows load at most a dozen at once); in-flight
 *    URLs deduped so a rebinding adapter triggers ONE download per URL.
 *  - All work off-main; [ImageView] mutations guarded by a post to the thread
 *    (an [ImageView.setImageDrawable] from a pool thread crashes on < API 15
 *    and is racy on any — we keep the main-thread handoff explicit).
 *  - `load(null, iv)` (or a blank URL) clears the target without touching net.
 *
 * Usage: `ThumbnailLoader().load(url, imageView)`; call [cancel] when a view
 * leaves the visible window so a dead rebinding doesn't keep a reference.
 */
class ThumbnailLoader {

    /** Byte-budget LruCache (API 21+ constructor; project minSdk is 24). */
    private val cache = object : LruCache<String, Bitmap>(BUDGET_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val executor = Executors.newFixedThreadPool(WORKERS) { r ->
        Thread(r, "launchbox-thumb").apply { isDaemon = true }
    }

    /** In-flight URL set — one download per URL at a time. */
    private val inflight = Collections.synchronizedSet(mutableSetOf<String>())

    /** Views currently waiting on a given URL (weak — no retain after detach). */
    private val waiters = Collections.synchronizedMap(
        mutableMapOf<String, MutableList<WeakReference<ImageView>>>()
    )

    fun cacheBytes(): Int {
        synchronized(cache) { return cache.size() }
    }

    fun load(url: String?, imageView: ImageView) {
        if (url.isNullOrBlank()) {
            imageView.setImageDrawable(null)
            return
        }
        val cached = cacheGet(url)
        if (cached != null) {
            imageView.setImageBitmap(cached)
            return
        }
        // Register this view as a waiter (dedup handles the rest).
        waitersLock {
            val list = waiters.getOrPut(url) { ArrayList() }
            list.add(WeakReference(imageView))
        }
        if (inflight.add(url)) {
            executor.submit {
                try {
                    val bitmap = download(url)
                    if (bitmap != null) {
                        cachePut(url, bitmap)
                        val targets = waitersLock {
                            waiters.remove(url)?.filter { it.get() != null }
                        }
                        targets?.forEach { ref ->
                            ref.get()?.post { ref.get()?.setImageBitmap(bitmap) }
                        }
                    } else {
                        // Download failed: clear waiters' pending drawable, let
                        // their placeholder/gradient show instead of a blank.
                        val targets = waitersLock { waiters.remove(url) }
                        targets?.forEach { ref ->
                            ref.get()?.post { ref.get()?.setImageDrawable(null) }
                        }
                    }
                } catch (e: Exception) {
                    // Already logged inside download(); keep the pool alive.
                } finally {
                    inflight.remove(url)
                }
            }
        } else {
            // Another worker owns this download. Re-check the cache: it may have
            // ALREADY completed (and removed its waiters) between our register
            // and this branch — re-drawing from cache closes that window.
            cacheGet(url)?.let { imageView.setImageBitmap(it) }
        }
    }

    /** Drop any pending callback for [imageView] (call from onRecycle/onViewDetached). */
    fun cancel(imageView: ImageView) {
        waitersLock {
            for (list in waiters.values) {
                list.removeAll { it.get() === imageView }
            }
        }
    }

    private fun cacheGet(url: String): Bitmap? = synchronized(cache) { cache.get(url) }
    private fun cachePut(url: String, bitmap: Bitmap) {
        synchronized(cache) { cache.put(url, bitmap) }
    }

    private inline fun <T> waitersLock(block: () -> T): T = synchronized(waiters, block)

    private fun download(url: String): Bitmap? {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                instanceFollowRedirects = true
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                android.util.Log.w(TAG, "thumb HTTP $code for ${url.take(80)}")
                return null
            }
            // Read the body ONCE into memory (bodies are small: i.ytimg.com
            // thumbnails are tens of KB), then decode from the byte array.
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) return null
            val in0 = java.io.ByteArrayInputStream(bytes)

            // Pass 1: bounds only.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(in0, null, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            // Pass 2: real decode, power-of-2 downsample to cap the longest edge.
            var sample = 1
            while (maxOf(rawW, rawH) / (sample * 2) >= MAX_EDGE) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeStream(bytes.inputStream(), null, opts)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "thumb download failed for ${url.take(80)}: ${e.message}")
            return null
        } finally {
            conn?.disconnect()
        }
    }

    private companion object {
        const val TAG = "ThumbnailLoader"
        const val BUDGET_BYTES = 10 * 1024 * 1024
        const val WORKERS = 3
        const val TIMEOUT_MS = 8_000
        const val MAX_EDGE = 512
    }
}

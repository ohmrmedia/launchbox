package com.launchbox.tv.ui

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Home-screen background catalog.
 *
 * Thumbs (and still-image fallbacks) ship in the APK. Full video — and any
 * optional 1080/2160 extras — stay on GitHub Releases and are downloaded
 * on demand. Catalog fields `url720` / `url1080` / `url2160` (or a
 * `sources` object) pick the highest quality without packing those files
 * in the APK.
 */
object HomeBackground {

    const val PREFS = "launchbox"
    const val KEY = "home_background"
    const val KEY_GITHUB_TOKEN = "github_token"

    const val BUNDLED_CATALOG = "backgrounds/catalog.json"
    const val DEFAULT_CATALOG_URL =
        "https://raw.githubusercontent.com/ohmrmedia/launchbox/main/media/catalog.json"

    enum class Kind { IMAGE, VIDEO }

    data class Item(
        val id: String,
        val kind: Kind,
        val label: String,
        val thumbPath: String,
        val thumbUrl: String,
        val url: String,
        val assetPath: String,
        /** height px → URL. Highest height wins; [url] is the last-resort fallback. */
        val sources: Map<Int, String> = emptyMap()
    ) {
        val prefValue: String get() = "${kind.name.lowercase()}:$id"
        val fileName: String get() = cacheFileName()

        fun bestQuality(): Int = sources.keys.maxOrNull() ?: 0

        fun urlsBestFirst(): List<String> {
            val out = ArrayList<String>()
            for (u in sources.entries.sortedByDescending { it.key }.map { it.value }) {
                if (u.isNotBlank() && u !in out) out.add(u)
            }
            if (url.isNotBlank() && url !in out) out.add(url)
            return out
        }

        fun cacheFileName(): String {
            val ext = if (kind == Kind.VIDEO) "mp4" else "jpg"
            val q = bestQuality()
            return if (q > 0) "${kind.name.lowercase()}_${id}_$q.$ext"
            else "${kind.name.lowercase()}_$id.$ext"
        }
    }

    @Volatile var images: List<Item> = emptyList()
        private set
    @Volatile var videos: List<Item> = emptyList()
        private set
    @Volatile var catalogUrl: String = DEFAULT_CATALOG_URL
        private set

    val all: List<Item> get() = images + videos

    fun load(context: Context) {
        val bundled = try {
            context.assets.open(BUNDLED_CATALOG).bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        }
        val cached = BackgroundStore.cachedCatalog(context)
        applyJson(cached ?: bundled)
    }

    fun refreshCatalog(context: Context, done: (() -> Unit)? = null) {
        Thread(
            {
                val remote = BackgroundStore.fetchText(catalogUrl, context)
                if (!remote.isNullOrBlank()) {
                    BackgroundStore.saveCatalog(context, remote)
                    applyJson(remote)
                }
                done?.invoke()
            },
            "launchbox-bg-catalog"
        ).start()
    }

    fun selected(prefs: SharedPreferences): Item? {
        val raw = prefs.getString(KEY, "") ?: return null
        if (raw.isBlank()) return null
        return all.firstOrNull { it.prefValue == raw }
    }

    fun set(prefs: SharedPreferences, item: Item?) {
        prefs.edit().putString(KEY, item?.prefValue ?: "").apply()
    }

    private fun applyJson(json: String?) {
        if (json.isNullOrBlank()) return
        try {
            val root = JSONObject(json)
            catalogUrl = root.optString("catalogUrl", DEFAULT_CATALOG_URL).ifBlank { DEFAULT_CATALOG_URL }
            val arr = root.getJSONArray("items")
            val img = ArrayList<Item>()
            val vid = ArrayList<Item>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val kind = if (o.optString("kind") == "video") Kind.VIDEO else Kind.IMAGE
                val asset = o.optString("asset", "").ifBlank {
                    if (kind == Kind.IMAGE) "backgrounds/image/${o.getString("id")}.jpg" else ""
                }
                val item = Item(
                    id = o.getString("id"),
                    kind = kind,
                    label = o.getString("label"),
                    thumbPath = o.optString("thumb", ""),
                    thumbUrl = o.optString("thumbUrl", ""),
                    url = o.getString("url"),
                    assetPath = asset,
                    sources = parseSources(o)
                )
                if (kind == Kind.VIDEO) vid.add(item) else img.add(item)
            }
            images = img
            videos = vid
        } catch (_: Exception) {
            // keep whatever was already loaded
        }
    }

    private fun parseSources(o: JSONObject): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        fun put(height: Int, key: String) {
            val u = o.optString(key, "")
            if (u.isNotBlank()) out[height] = u
        }
        put(720, "url720")
        put(1080, "url1080")
        put(2160, "url2160")
        val obj = o.optJSONObject("sources") ?: return out
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val h = k.toIntOrNull() ?: continue
            val u = obj.optString(k, "")
            if (u.isNotBlank()) out[h] = u
        }
        return out
    }
}

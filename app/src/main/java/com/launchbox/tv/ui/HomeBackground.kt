package com.launchbox.tv.ui

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Home-screen background catalog.
 *
 * Thumbs and full images ship in the APK (`assets/backgrounds/thumbs` and
 * `assets/backgrounds/image`). Videos stay on GitHub Releases and are
 * downloaded on demand into `files/backgrounds/`.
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
        val assetPath: String
    ) {
        val prefValue: String get() = "${kind.name.lowercase()}:$id"
        val fileName: String
            get() {
                val ext = if (kind == Kind.VIDEO) "mp4" else "jpg"
                return "${kind.name.lowercase()}_$id.$ext"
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
                    assetPath = asset
                )
                if (kind == Kind.VIDEO) vid.add(item) else img.add(item)
            }
            images = img
            videos = vid
        } catch (_: Exception) {
            // keep whatever was already loaded
        }
    }
}

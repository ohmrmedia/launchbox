package com.launchbox.tv.data.youtube

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Phase-6: user-supplied YouTube Data API v3 configuration.
 *
 * Single prefs file (`launchbox`) shared with Home / AllAppsMode / HomeRows.
 * A one-time read of the legacy `launchbox_prefs` file migrates an ADB-set
 * key so existing boxes keep working.
 *
 * Until the user pastes a real key, [hasKey] is false and the ribbon stays
 * hidden. Empty [channels] → trending fallback in [YouTubeRepositoryImpl].
 */
object YouTubeConfig {

    /** Baked-in placeholder. Replace at runtime — never ship a real key here. */
    const val BUILTIN_API_KEY = "PASTE_YOUR_API_KEY_HERE"

    const val PREFS = "launchbox"
    const val KEY_API = "youtube_api_key"
    const val KEY_CHANNELS = "youtube_channels"
    private const val LEGACY_PREFS = "launchbox_prefs"

    fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun apiKey(context: Context): String {
        val stored = prefs(context).getString(KEY_API, "").orEmpty()
        if (stored.isNotBlank()) return stored
        val legacy = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_API, "").orEmpty()
        if (legacy.isNotBlank() && legacy != BUILTIN_API_KEY) {
            setApiKey(context, legacy)
            return legacy
        }
        return BUILTIN_API_KEY
    }

    /** Configured user/channel ids; empty list = trending fallback. */
    fun channels(context: Context): List<String> {
        val stored = prefs(context).getString(KEY_CHANNELS, "").orEmpty()
        val raw = if (stored.isNotBlank()) {
            stored
        } else {
            context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CHANNELS, "").orEmpty()
        }
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    fun hasKey(context: Context): Boolean {
        val key = apiKey(context)
        return key.isNotEmpty() && key != BUILTIN_API_KEY
    }

    fun setApiKey(context: Context, key: String) {
        prefs(context).edit().putString(KEY_API, key.trim()).apply()
    }

    fun setChannels(context: Context, csv: String) {
        prefs(context).edit().putString(KEY_CHANNELS, csv.trim()).apply()
    }

    fun channelsCsv(context: Context): String =
        prefs(context).getString(KEY_CHANNELS, "").orEmpty()

    /**
     * Build the intent that opens [videoId] in whatever app handles YouTube
     * links on this TV (YouTube app on Google TV; browser otherwise).
     */
    fun watchIntent(context: Context, videoId: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://com.launchbox.tv"))
}

package com.launchbox.tv.data.youtube

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/**
 * Phase-3: user-supplied YouTube Data API v3 configuration.
 *
 * Key resolution order:
 *  1. `launchbox_prefs/youtube_api_key` (set at runtime, e.g. via `adb shell`
 *     `pm` or a future Settings row).
 *  2. Compile-time [BUILTIN_API_KEY] placeholder — deliberately NOT baked with
 *     a secret; until the user pastes a real key, [hasKey] is false and the
 *     ribbon row stays hidden (per Phase-3 constraint "gated behind the
 *     user-supplied key").
 *
 * `youtube_channels` is an optional comma-separated list of channel ids
 * (`UC…`). Empty => the ribbon falls back to "most popular" (trending) videos.
 */
object YouTubeConfig {

    /** Baked-in placeholder. Replace at runtime — never ship a real key here. */
    const val BUILTIN_API_KEY = "PASTE_YOUR_API_KEY_HERE"

    const val PREFS = "launchbox_prefs"
    const val KEY_API = "youtube_api_key"
    const val KEY_CHANNELS = "youtube_channels"

    fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun apiKey(context: Context): String =
        prefs(context).getString(KEY_API, "").orEmpty().ifBlank { BUILTIN_API_KEY }

    /** Configured user/channel ids; empty list = trending fallback. */
    fun channels(context: Context): List<String> =
        prefs(context).getString(KEY_CHANNELS, "").orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    fun hasKey(context: Context): Boolean {
        val key = apiKey(context)
        return key.isNotEmpty() && key != BUILTIN_API_KEY
    }

    /**
     * Set the API key at runtime (used by ADB-driven device setup today; a
     * Settings row can call this later).
     */
    fun setApiKey(context: Context, key: String) {
        prefs(context).edit().putString(KEY_API, key.trim()).apply()
    }

    /**
     * Build the intent that opens [videoId] in whatever app handles YouTube
     * links on this TV (YouTube app on Google TV; browser otherwise).
     */
    fun watchIntent(context: Context, videoId: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$videoId"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://com.launchbox.tv"))
}

private fun Bundle.dummy() = this // (no-op; keeps Bundle import for future extras)

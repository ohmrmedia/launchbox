package com.launchbox.tv.ui

import android.content.SharedPreferences

/**
 * Phase-6 home-row visibility — single source of truth shared by Settings
 * (writes) and the launcher (reads), same pattern as [AllAppsMode].
 *
 * Keys live in the "launchbox" prefs file. Defaults match today's Phase-5
 * home: Favorites off, Continue Watching on, YouTube on (the YouTube row
 * still also needs a real API key before it renders).
 */
object HomeRows {

    const val PREFS = "launchbox"

    const val KEY_FAVORITES = "row_favorites"
    const val KEY_CONTINUE = "row_continue"
    const val KEY_YOUTUBE = "row_youtube"

    fun showFavorites(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_FAVORITES, false)

    fun showContinue(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_CONTINUE, true)

    fun showYouTube(p: SharedPreferences): Boolean =
        p.getBoolean(KEY_YOUTUBE, true)
}

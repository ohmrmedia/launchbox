package com.launchbox.tv.ui

/**
 * Phase-5 "All Apps" layout mode — single source of truth shared by the two
 * surfaces that care about it, so they cannot drift apart:
 *
 *   - [com.launchbox.tv.ui.settings.SettingsActivity] WRITES the user's choice
 *     (Matrix vs Single-Row) to the "launchbox" prefs under [KEY].
 *   - [com.launchbox.ui.launcher.LauncherActivity] READS it on load to pick which
 *     home layout to build.
 *
 * Values:
 *   [MATRIX] — the existing 6-per-row matrix (home).
 *   [SINGLE] — one horizontal row pinned to the bottom of the TV (Google-home
 *              shelf), apps ordered most-recently-opened (left) →
 *              least-recently-opened (right).
 *
 * Stored as a plain String in SharedPreferences so it reads identically from
 * either Activity; [DEFAULT] keeps a first-boot device on today's behaviour.
 */
object AllAppsMode {

    /** SharedPreferences key inside the "launchbox" prefs file. */
    const val KEY = "mode_all_apps"

    /** 6-per-row matrix (today's default home). */
    const val MATRIX = "matrix"

    /** Single bottom shelf, recency-ordered (new). */
    const val SINGLE = "single"

    /** Value used when the pref is absent (first boot / never set). */
    const val DEFAULT = MATRIX

    /** True only when [name] is exactly [SINGLE]; anything else is Matrix. */
    fun isSingle(name: String?): Boolean = name == SINGLE

    /** Normalise any stored value to a known mode (null/unknown → MATRIX). */
    fun fromPref(name: String?): String = if (name == SINGLE) SINGLE else MATRIX
}

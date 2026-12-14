package com.launchbox.tv.data

import android.app.Activity

/**
 * Seam interfaces for the Phase-2 UI shell (package `com.launchbox.tv.data`).
 *
 * Phase 2 wires STUB implementations (see `com.launchbox.tv.data.stub`) in [LaunchBoxApp];
 * Phase 3 swaps them for real implementations by changing the 3-4 construction lines
 * in [LaunchBoxApp.services] ONLY. The UI never touches PackageManager/SharedPreferences/
 * network directly.
 */

/** Installed apps of the box: the "All Apps" grid. */
interface AppsRepository {
    /** Load every app on the box (stub: 10 fixed fake entries in Phase 2). */
    fun loadApps(): List<AppEntry>

    /** Launch an app by its package name (stub: no-op in Phase 2). */
    fun launch(app: AppEntry)

    /**
     * Phase-3: launch with an explicit success result so the UI can toast a real
     * failure. Real impls return true only when the OS accepted the launch;
     * stubs keep the Phase-2 semantics (always true = "claimed").
     */
    fun launchSafe(app: AppEntry): Boolean = true

    /**
     * Phase-5: every installed app ordered most-recently-opened (left) to
     * least-recently-opened (right), from the OS usage stats. When the Usage
     * Access permission (`PACKAGE_USAGE_STATS`) is not yet granted or the stats
     * come back empty, falls back to [loadApps]' alphabetical order — the grid
     * always shows the full list, never a subset. Defaulting to [loadApps] keeps
     * the Phase-2/3 stubs (and any other impl) source-compatible.
     */
    fun loadAppsByRecency(): List<AppEntry> = loadApps()

    /**
     * Phase-6: every launchable app for the Settings inspector, including
     * packages hidden from the home grid. Default = [loadApps] so stubs stay
     * source-compatible.
     */
    fun loadAppsForSettings(): List<AppEntry> = loadApps()
}

/** The user's favorite apps: row 1 (plus two fixed tiles appended by the UI). */
interface FavoritesRepository {
    /** Load favorite apps (stub: 3 fixed fake entries in Phase 2). */
    fun loadFavorites(): List<AppEntry>

    /**
     * Phase-3: toggle [packageName] between pinned and unpinned favorites.
     * Default no-op so Phase-2 stubs stay source-compatible; real impls persist.
     */
    fun toggleFavorite(packageName: String) {}

    /** Phase-3: true when [packageName] is currently pinned. Default false for stubs. */
    fun isFavorite(packageName: String): Boolean = false
}

/**
 * Cross-app "continue watching" state: row 2.
 * (A separate YouTube recently-uploaded ribbon is a Phase-3 concern and is NOT part of this seam.)
 */
interface ContinueWatchingRepository {
    /**
     * Load cross-app continue-watching items (stub: 3 fixed fake items in Phase 2;
     * Phase 4: carrier TV provider first, else the recent-apps usage-stats poll,
     * else a one-tap Usage Access setup card, else an empty list = hidden row).
     */
    fun loadItems(): List<ContinueItem>

    /**
     * Phase-3: remove [item] from the user's continue-watching list and persist
     * the change. Default no-op keeps Phase-2 stubs source-compatible.
     */
    fun dismiss(item: ContinueItem) {}

    /**
     * Phase-4: true when the usage-stats source is the active path but
     * `PACKAGE_USAGE_STATS` is not yet granted — UI shows a status/setup affordance.
     * Default false keeps stubs source-compatible.
     */
    fun needsUsageAccess(): Boolean = false

    /**
     * Phase-4: open the system screen to grant Launch Box `PACKAGE_USAGE_STATS`
     * (Usage Access list first, app details as fallback). True when launched.
     */
    fun openUsageAccessSetup(activity: Activity): Boolean = false

    companion object {
        /** launchHint marker: the Usage Access setup card, not a launchable app. */
        const val SETUP_LAUNCH_HINT = "launchbox://usage-access"
    }
}

/**
 * Switch the device's home (launcher) app. Becoming home enables the HOME
 * alias and requests ROLE_HOME. Reverting disables the alias so Google TV
 * is home again, then starts Google TV.
 */
interface HomeSwitcher {
    /** Ask the system to make Launch Box the home app. Must run from an Activity. */
    fun setHomeToLaunchBox(activity: Activity)

    /** Drop our HOME alias and start Google TV. */
    fun setHomeToGoogleTv(activity: Activity)

    /** Whether Launch Box currently holds ROLE_HOME (API 29+; false below that). */
    fun isLaunchBoxHome(): Boolean
}

/** Open external apps/screens (Gemini, Play Store, Google TV, app details) robustly. */
interface IntentResolver {
    /**
     * Phase-3: true only when a Gemini client is actually installed on this box
     * (PackageManager check). Default false so Phase-2 implementations fail safe:
     * the launcher asks the user to install Gemini instead of firing a dead intent.
     */
    fun isGeminiInstalled(): Boolean = false

    /**
     * Phase-3: open an arbitrary view URI (Continue-watching deep links, video
     * URLs). Fallback chain must end at [openPlayStore] so a dead link never
     * dead-ends the UI. Returns true when some component actually launched.
     */
    fun openUri(uri: String): Boolean

    /** Open Google Gemini; falls back to Play Store with a toast when not installed. */
    fun openGemini()

    /**
     * Mic / Assist key: Google TV voice (Katniss), then [openGemini].
     * Default keeps stubs source-compatible.
     */
    fun openVoiceAssist() { openGemini() }

    /** Open the Play Store (market:// → web URL ladder). Returns true when launched. */
    fun openPlayStore(): Boolean

    /** Launch the Google TV launcher app. */
    fun openGoogleTv()

    /** Open the Play Store details page for [packageName]. */
    fun openAppDetails(packageName: String)
}

/**
 * Phase-3: recently-uploaded YouTube videos ribbon.
 *
 * Independent of the frozen 5-repo seam: [LaunchBoxServices.youtube] is nullable
 * (Phase 2 leaves it null) so this interface addition is source-compatible with
 * Phase-2 code. The ribbon row in the UI is only visible when [hasKey] is true;
 * the YouTube Data API v3 key is user-supplied (see [com.launchbox.tv.data.youtube.YouTubeConfig]).
 */
interface YouTubeRepository {
    /** True when a usable API key is configured (placeholder key => false). */
    fun hasKey(): Boolean

    /**
     * Load recently published videos for the configured channel(s).
     * @return up to [maxItems] cards, most recent first; empty list on any error
     * (never throws — the launcher must not crash on a network miss).
     */
    fun loadVideos(maxItems: Int = 12): List<YouTubeCard>
}

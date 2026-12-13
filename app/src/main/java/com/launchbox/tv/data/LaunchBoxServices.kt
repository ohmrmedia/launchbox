package com.launchbox.tv.data

import com.launchbox.tv.data.appsettings.AppSettingsRepository

/**
 * Central wiring point for the app's data-layer repositories. PHASE 3 COMPLETE:
 * the real implementations
 * ([com.launchbox.tv.data.apps.AppsRepositoryImpl] and friends) are wired in
 * [com.launchbox.LaunchBoxApp.services]; the Phase-2 stubs under
 * com.launchbox.tv.data.stub are intentionally retained in-tree for regression
 * comparison and test harnesses, but are NOT wired.
 *
 * @property apps AppsRepository backing the "All Apps" grid.
 * @property favorites FavoritesRepository backing the Favorites ribbon.
 * @property continueWatching ContinueWatchingRepository backing the Continue Watching ribbon.
 * @property appSettings Phase-6 per-app flags (favorite / hide / continue / uninstall).
 * @property homeSwitcher REAL Phase-2 implementation (platform APIs).
 * @property intentResolver REAL Phase-2 implementation (platform APIs).
 */
class LaunchBoxServices(
    val apps: AppsRepository,
    val favorites: FavoritesRepository,
    val continueWatching: ContinueWatchingRepository,
    val appSettings: AppSettingsRepository,
    val homeSwitcher: HomeSwitcher,
    val intentResolver: IntentResolver,
    /**
     * Phase-3: YouTube ribbon. Null in Phase 2 (UI hides the row); Phase 3 wires
     * [com.launchbox.tv.data.youtube.YouTubeRepositoryImpl]. Kept last + nullable
     * so the frozen Phase-2 construction lines keep compiling untouched.
     */
    val youtube: YouTubeRepository? = null
)

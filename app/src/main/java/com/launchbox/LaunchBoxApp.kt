package com.launchbox

import android.app.Application
import com.launchbox.tv.data.LaunchBoxServices
import com.launchbox.tv.data.appsettings.AppSettingsRepositoryImpl
import com.launchbox.tv.data.apps.AppsRepositoryImpl
import com.launchbox.tv.data.continuewatching.ContinueWatchingRepositoryImpl
import com.launchbox.tv.data.favorites.FavoritesRepositoryImpl
import com.launchbox.tv.data.home.HomeSwitcherImpl
import com.launchbox.tv.data.intent.IntentResolverImpl
import com.launchbox.tv.data.youtube.YouTubeRepositoryImpl

/**
 * SINGLE wiring point for Phase 2.
 *
 * [services] is constructed exactly ONCE here. Phase 3 swaps stub → real by
 * changing ONLY the three stub-* construction lines below (see BUILD_NOTES.md);
 * the UI layer (LauncherActivity / SettingsActivity) never changes.
 *
 * Activities reach it via `(application as LaunchBoxApp).services` — no other
 * construction sites exist.
 */
class LaunchBoxApp : Application() {

    val services: LaunchBoxServices by lazy {
        // Phase 3: REAL implementations behind the frozen seams (stubs stay
        // in-tree for regression comparison, no longer wired).
        val apps = AppsRepositoryImpl(this)
        val favorites = FavoritesRepositoryImpl(this, apps)
        val appSettings = AppSettingsRepositoryImpl(this, favorites)
        LaunchBoxServices(
            apps = apps,
            favorites = favorites,
            continueWatching = ContinueWatchingRepositoryImpl(this, appSettings),
            appSettings = appSettings,
            homeSwitcher = HomeSwitcherImpl(this),
            intentResolver = IntentResolverImpl(this),
            // Key is user-supplied at runtime (YouTubeConfig.hasKey gates the
            // ribbon); no key baked into the binary, nothing logged.
            youtube = YouTubeRepositoryImpl(this)
        )
    }
}

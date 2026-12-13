package com.launchbox.tv.data

import android.graphics.drawable.BitmapDrawable

/**
 * One installable app that can appear in the All Apps grid or the Favorites ribbon.
 *
 * @property packageName Android package name of the app.
 * @property displayName Human-readable name shown under the tile.
 * @property iconDrawableOrUrl Either a bitmap-backed icon ([BitmapDrawable]) for stubs
 *   (Phase 2) or a thumbnail URL (Phase 3). May be null when the UI has to fall back
 *   to a default letter tile.
 * @property source Where this entry came from, e.g. "stub" (Phase 2) or "package_manager" (Phase 3).
 */
data class AppEntry(
    val packageName: String,
    val displayName: String,
    val iconDrawableOrUrl: Any? = null,
    val source: String,
    /** Explicit "pkg/activity" launch component for launchable apps that have
     *  no resolvable package launch intent (TV-only apps whose activity
     *  declares only CATEGORY_LEANBACK_LAUNCHER). null → resolve by package
     *  name as before. */
    val launchTarget: String? = null
)

/**
 * One "continue watching" entry aggregated across apps (Phase 3 will fill these from
 * real apps / YouTube; Phase 2 uses fixed stub data).
 *
 * @property title Show / episode / video title.
 * @property subtitle Second line under the title (e.g. "S2 E4 — The Crossing").
 * @property sourceApp App the item belongs to (e.g. "Netflix").
 * @property thumbnailUrl Remote thumbnail (Phase 3); null in Phase 2.
 * @property resumeLabel Remaining-time label (e.g. "12 min left"); null when unknown.
 * @property launchHint Phase-3 deep link — a package name ("com.example.x") or a
 *   view URI ("https://…"). Used by the launcher to fire a REAL launch on d-pad
 *   select. Null = no launch target; the launcher toasts a no-op instead of crashing.
 * @property packageName Owning app, used for the Continue-Watching allowlist and
 *   the circular logo badge. Null on the Usage Access setup card.
 */
data class ContinueItem(
    val title: String,
    val subtitle: String,
    val sourceApp: String,
    val thumbnailUrl: String? = null,
    val resumeLabel: String? = null,
    val launchHint: String? = null,
    val packageName: String? = null
)

/**
 * Phase-3: one card in the YouTube "recently uploaded" ribbon.
 *
 * @param videoId   YouTube video id (used to build the play intent).
 * @param title     Video title.
 * @param channel   Channel (upstream owner) display name.
 * @param thumbnail Full-resolution thumbnail URL (medium/hq1).
 */
data class YouTubeCard(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String?
)

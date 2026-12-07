package com.launchbox.tv.data.stub

import com.launchbox.tv.data.ContinueItem
import com.launchbox.tv.data.ContinueWatchingRepository

/**
 * Phase-2 STUB for the Continue Watching ribbon.
 *
 * Supplies exactly 3 fixed fake items. [ContinueItem.thumbnailUrl] is null on
 * purpose: Phase 2 renders a per-item gradient card (no network, no Glide/
 * Picasso/Coil — all forbidden in Phase 2) and the UI derives the palette
 * from the item index.
 *
 * PHASE 3 COMPLETE: superseded by
 *  [com.launchbox.tv.data.continuewatching.ContinueWatchingRepositoryImpl].
 *  This stub is intentionally retained in-tree for regression comparison and
 *  test harnesses — it is NOT wired (see [com.launchbox.LaunchBoxApp]).
 */
class StubContinueWatchingRepository : ContinueWatchingRepository {

    /** Fixed fake continue-watching entries (no real target apps, per spec). */
    private val fakeItems: List<ContinueItem> = listOf(
        ContinueItem(
            title = "The Long Season: S2 E4 — \"Cold Run\"",
            subtitle = "Netflix • 12 min left",
            sourceApp = "Netflix",
            thumbnailUrl = null,
            resumeLabel = "S2 E4"
        ),
        ContinueItem(
            title = "Orbital — Full Documentary",
            subtitle = "YouTube • 31 min left",
            sourceApp = "YouTube",
            thumbnailUrl = null,
            resumeLabel = null
        ),
        ContinueItem(
            title = "Starfield Crossing: S1 E9 — \"Perihelion\"",
            subtitle = "Disney+ • 8 min left",
            sourceApp = "Disney+",
            thumbnailUrl = null,
            resumeLabel = "S1 E9"
        )
    )

    override fun loadItems(): List<ContinueItem> = fakeItems
}

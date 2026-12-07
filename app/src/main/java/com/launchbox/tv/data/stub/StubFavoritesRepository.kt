package com.launchbox.tv.data.stub

import com.launchbox.tv.data.AppEntry
import com.launchbox.tv.data.FavoritesRepository

/**
 * Phase-2 STUB for the Favorites ribbon.
 *
 * Supplies exactly 3 fixed fake favorites (Cine Hub, Echo Music, Hearth) so the
 * ribbon has content behind the two FIXED tiles the UI appends (Play Store,
 * Launch Box Settings). The UI sorts favorites by displayName A→Z before
 * appending the fixed tiles, per spec.
 *
 * TODO(phase3: replace with FavoritesRepositoryImpl — derive favorites from
 *  each source app's own "my list"/"favorites" API plus per-user pinned apps
 *  stored in SharedPreferences/Room; keep the same AppEntry contract so the UI
 *  never changes.)
 */
class StubFavoritesRepository : FavoritesRepository {

    /** Fixed fake favorites (subset of the stub universe, distinct letter tiles). */
    private val fakeFavorites: List<AppEntry> = listOf(
        AppEntry(
            packageName = "com.launchbox.stubapp.cinehub",
            displayName = "Cine Hub",
            iconDrawableOrUrl = StubIcons.tile('C', 0xFFFB8C00.toInt(), 0xFFE65100.toInt()),
            source = "stub"
        ),
        AppEntry(
            packageName = "com.launchbox.stubapp.echomusic",
            displayName = "Echo Music",
            iconDrawableOrUrl = StubIcons.tile('E', 0xFF00ACC1.toInt(), 0xFF006064.toInt()),
            source = "stub"
        ),
        AppEntry(
            packageName = "com.launchbox.stubapp.hearth",
            displayName = "Hearth",
            iconDrawableOrUrl = StubIcons.tile('H', 0xFF3949AB.toInt(), 0xFF1A237E.toInt()),
            source = "stub"
        )
    )

    override fun loadFavorites(): List<AppEntry> = fakeFavorites
}

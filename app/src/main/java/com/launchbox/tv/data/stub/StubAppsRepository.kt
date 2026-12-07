package com.launchbox.tv.data.stub

import com.launchbox.tv.data.AppEntry
import com.launchbox.tv.data.AppsRepository

/**
 * Phase-2 STUB for the "All Apps" grid.
 *
 * Serves 10 fixed fake apps, each with a distinct programmatic letter-tile
 * (GradientDrawable-style two-stop gradient rendered to a Bitmap, wrapped in a
 * [BitmapDrawable]). No PackageManager, no network, no PNG assets — the spec
 * forbids bitmap assets and third-party image libs in Phase 2.
 *
 * PHASE 3 COMPLETE: superseded by [com.launchbox.tv.data.apps.AppsRepositoryImpl]
 *  (real PackageManager enumeration + startLaunchIntent). This stub is
 *  intentionally retained in-tree for regression comparison and test harnesses
 *  — it is NOT wired (see [com.launchbox.LaunchBoxApp]).
 */
class StubAppsRepository : AppsRepository {

    private val fakeApps: List<AppEntry> by lazy {
        val names = listOf(
            "Alpha Player",
            "Bolt Video",
            "Cine Hub",
            "Drama Club",
            "Echo Music",
            "Falcon Sports",
            "Hearth",
            "Ion News",
            "Jungle Kids",
            "Kite Cloud"
        )
        val palettes = listOf(
            0xFF1E88E5.toInt() to 0xFF0D47A1.toInt(),
            0xFF43A047.toInt() to 0xFF1B5E20.toInt(),
            0xFFFB8C00.toInt() to 0xFFE65100.toInt(),
            0xFF8E24AA.toInt() to 0xFF4A148C.toInt(),
            0xFF00ACC1.toInt() to 0xFF006064.toInt(),
            0xFFD81B60.toInt() to 0xFF880E4F.toInt(),
            0xFF3949AB.toInt() to 0xFF1A237E.toInt(),
            0xFF7CB342.toInt() to 0xFF33691E.toInt(),
            0xFF5C6BC0.toInt() to 0xFF283593.toInt(),
            0xFF00897B.toInt() to 0xFF004D40.toInt()
        )
        names.mapIndexed { i, name ->
            val (c1, c2) = palettes[i % palettes.size]
            AppEntry(
                packageName = "com.launchbox.stubapp.${name.lowercase().replace(" ", "")}",
                displayName = name,
                iconDrawableOrUrl = StubIcons.tile(name.trim()[0], c1, c2),
                source = "stub"
            )
        }
    }

    override fun loadApps(): List<AppEntry> = fakeApps

    override fun launch(app: AppEntry) {
        // PHASE 3: real launch lives in AppsRepositoryImpl (startLaunchIntent);
        // this stub body is intentionally left empty.
    }
}

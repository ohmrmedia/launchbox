package com.launchbox.tv.data.continuewatching

import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.util.Log
import com.launchbox.tv.data.ContinueItem

/**
 * Continue-Watching source from the **carrier TV listings provider** —
 * `content://android.tv.watch/program` (TvContract.WatchNextPrograms).
 *
 * Present ONLY on boxes that ship with a TV provider (carrier Google TVs).
 * NOT present on Google Free Play / Google Free TV boxes, where [RecentAppsSource]
 * is the active source instead.
 *
 * This class is a future-proofing seam: [ContinueWatchingRepositoryImpl] tries it
 * FIRST on every refresh. If a box gains a real TV provider (new carrier box, or
 * an OTA that bundles one), the ribbon automatically upgrades to true
 * show/episode "next up" data — no code change and no settings toggle required.
 *
 * Every failure (no provider, missing permission, no columns) returns an empty
 * list so the usage-stats fallback always wins gracefully.
 */
internal class TvProviderSource(private val context: Context) {

    /** True if the provider is queryable and returns at least one program. */
    fun isAvailable(): Boolean = loadItems().isNotEmpty()

    fun loadItems(): List<ContinueItem> {
        val cursor = try {
            context.contentResolver.query(WATCH_NEXT_URI, null, null, null, null)
        } catch (e: Exception) {
            return emptyList()
        } ?: return emptyList()

        return try {
            val out = ArrayList<ContinueItem>(RIBBON_MAX_ITEMS)
            while (cursor.moveToNext()) {
                val title = cursor.str("title") ?: continue
                val show = cursor.str("show_title").orEmpty()
                val episode = cursor.str("episode_title").orEmpty()
                val season = cursor.str("season")
                val episodeNum = cursor.str("episode")
                val srcPkg = cursor.str("source_app")

                val epLabel = buildString {
                    if (season != null || episodeNum != null) {
                        append("S")
                        if (season != null) append(season)
                        if (episodeNum != null) append(" E").append(episodeNum)
                    }
                    if (episode.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(episode)
                    }
                }

                out.add(
                    ContinueItem(
                        title = title,
                        subtitle = show.ifBlank { if (episode.isNotEmpty()) episode else "TV" },
                        sourceApp = displaySource(srcPkg).ifBlank { "TV provider" },
                        thumbnailUrl = null,
                        resumeLabel = epLabel.ifBlank { "Resume" },
                        launchHint = srcPkg,
                        packageName = srcPkg?.takeIf { it.contains('.') && !it.contains(' ') }
                    )
                )
                if (out.size >= RIBBON_MAX_ITEMS) break
            }
            out
        } catch (e: Exception) {
            Log.w(TAG, "android.tv.watch provider returned malformed data", e)
            emptyList()
        } finally {
            cursor.close()
        }
    }

    private fun displaySource(pkg: String?): String {
        if (pkg.isNullOrBlank()) return ""
        if (pkg.contains(' ') || !pkg.contains('.')) return pkg // already looks like a label
        return try {
            context.packageManager.getApplicationLabel(
                context.packageManager.getApplicationInfo(pkg, 0)
            ).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    private companion object {
        const val TAG = "TvProviderSource"
        const val RIBBON_MAX_ITEMS = 12
        /** TvContract.WatchNextPrograms — carrier "what to watch next" programs. */
        val WATCH_NEXT_URI: Uri = Uri.parse("content://android.tv.watch/program")
    }
}

private inline fun Cursor.str(column: String): String? {
    val i = getColumnIndex(column)
    if (i < 0) return null
    return getString(i).takeIf { it.isNotBlank() && it != "null" }
}

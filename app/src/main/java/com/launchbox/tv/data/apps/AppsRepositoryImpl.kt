package com.launchbox.tv.data.apps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import com.launchbox.tv.data.AppEntry
import com.launchbox.tv.data.AppsRepository
import android.content.pm.ApplicationInfo

/**
 * Phase-3 REAL [AppsRepository]: enumerates the launchable apps actually
 * installed on this box via PackageManager.
 *
 * Contract notes:
 *  - Icons are normalized to [BitmapDrawable] (the UI casts
 *    [AppEntry.iconDrawableOrUrl] to BitmapDrawable). Any drawable type the
 *    system hands back is rasterized to a bitmap so the cast never misses.
 *  - [loadApps] sorts by label (case-insensitive) for a stable, glanceable grid.
 *  - [launchSafe] returns true only when the OS accepted the launch; the UI
 *    toasts a real failure otherwise (no silent no-ops in Phase 3).
 */
class AppsRepositoryImpl(private val context: Context) : AppsRepository {

    override fun loadApps(): List<AppEntry> {
        val pm = context.packageManager
        val raw = try {
            pm.getInstalledApplications(0)
        } catch (e: Exception) {
            Log.e(TAG, "getInstalledApplications failed; returning empty grid (UI stays up)", e)
            emptyList()
        }
        return try {
            raw
                .mapNotNull { info ->
                    if (!isLaunchable(info)) return@mapNotNull null
                    launchableEntry(pm, info)
                }
                .sortedBy { it.displayName.lowercase() }
        } catch (e: Exception) {
            Log.e(TAG, "loadApps failed; returning empty grid (UI stays up)", e)
            emptyList()
        }
    }

    override fun launch(app: AppEntry) {
        launchSafe(app)
    }

    override fun launchSafe(app: AppEntry): Boolean {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
                ?: return false
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "launchSafe failed for ${app.packageName}", e)
            false
        }
    }

    private fun isLaunchable(info: ApplicationInfo): Boolean {
        // AOSP ApplicationInfo.flags bits (no public constants on API <=34):
        //   0x02 = FLAG_DISABLED_USER  → excluded (user/policy disabled on this box)
        // NOTE: 0x04 is FLAG_UPDATED_SYSTEM_APP (updated-but-still-system), NOT a
        // disabled state — every TV app on stock boxes sets it, so it must NOT
        // filter (a stale "policy" check on that bit zeroed the grid on the onn).
        if ((info.flags and 0x00000002) != 0) return false   // disabled by user
        // System noise (hidden system UI, providers) has no launcher activity.
        return try {
            context.packageManager.getLaunchIntentForPackage(info.packageName) != null
        } catch (e: Exception) {
            false
        }
    }

    private fun launchableEntry(pm: android.content.pm.PackageManager, info: ApplicationInfo): AppEntry {
        val appName = try { pm.getApplicationLabel(info).toString() } catch (e: Exception) { info.packageName }
        val icon = toBitmapDrawable(pm, info)
        return AppEntry(
            packageName = info.packageName,
            displayName = appName.trim(),
            iconDrawableOrUrl = icon,
            source = SOURCE
        )
    }

    /** Normalize whatever drawable type the system returns into a BitmapDrawable. */
    private fun toBitmapDrawable(pm: android.content.pm.PackageManager, info: ApplicationInfo): BitmapDrawable? {
        return try {
            val raw: Drawable = pm.getApplicationIcon(info)
            if (raw is BitmapDrawable) raw else {
                val size = coalesce(raw.intrinsicWidth, 96)
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                raw.setBounds(0, 0, canvas.width, canvas.height)
                raw.draw(canvas)
                BitmapDrawable(context.resources, bitmap)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Icon rasterization failed for ${info.packageName}", e)
            null
        }
    }

    private fun coalesce(value: Int, fallback: Int): Int = if (value > 0) value else fallback

    private companion object {
        const val TAG = "AppsRepository"
        const val SOURCE = "package_manager"
    }
}

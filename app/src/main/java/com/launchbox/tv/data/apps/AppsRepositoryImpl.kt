package com.launchbox.tv.data.apps

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.util.Log
import com.launchbox.tv.data.AppEntry
import com.launchbox.tv.data.AppsRepository
import com.launchbox.tv.data.appsettings.AppSettingsRepositoryImpl

/**
 * Phase-3 REAL [AppsRepository]: enumerates the launchable apps actually
 * installed on this box via PackageManager.
 *
 * Contract notes:
 *  - Apps are discovered the way stock Android TV launchers discover them:
 *    `ACTION_MAIN` filtered by `CATEGORY_LAUNCHER` and by
 *    `CATEGORY_LEANBACK_LAUNCHER`, queried SEPARATELY and unioned. Querying
 *    both categories in ONE intent does NOT mean "declare either":
 *    IntentFilter.category matching requires the target's filter to contain
 *    every category the intent declares, so a single two-category intent
 *    returns only the rare apps whose filter lists both — silently dropping
 *    the many TV apps that declare exactly one (phone-style LAUNCHER or
 *    leanback-only). One query per category is the union stock launchers
 *    effectively get.
 *  - Each [AppEntry] records the explicit activity found by the query
 *    ([AppEntry.launchTarget]); `launchSafe` still falls back to the OS's
 *    per-package launch intent, so both updated and LEANBACK-only apps
 *    launch.
 *  - Icons are normalized to [BitmapDrawable] (the UI casts
 *    [AppEntry.iconDrawableOrUrl] to BitmapDrawable).
 *  - [loadApps] sorts by label (case-insensitive) for a stable, glanceable
 *    grid. [launchSafe] returns true only when the OS accepted the launch;
 *    the UI toasts a real failure otherwise (no silent no-ops in Phase 3).
 *  - [loadAppsByRecency] (Phase 5) reorders that same set by "last opened"
 *    (OS usage stats), most recent first; with Usage Access ungranted (or an
 *    empty stats read) it falls back to [loadApps]' alphabetical order, so the
 *    grid never shrinks.
 */
class AppsRepositoryImpl(private val context: Context) : AppsRepository {

    /**
     * Home grid: launchable apps minus hidden packages and the system
     * launcher/settings tiles. Settings inspector uses [loadAppsForSettings].
     */
    override fun loadApps(): List<AppEntry> {
        val hidden = hiddenPackages()
        return enumerateLaunchable(EXCLUDED_FROM_HOME).filter { it.packageName !in hidden }
    }

    override fun loadAppsForSettings(): List<AppEntry> =
        enumerateLaunchable(EXCLUDED_FROM_SETTINGS)

    /**
     * Union of LAUNCHER + LEANBACK_LAUNCHER plus any installed application
     * that still has a resolvable launch intent (sideload / TV-only).
     */
    private fun enumerateLaunchable(excluded: Set<String>): List<AppEntry> {
        val pm = context.packageManager
        val resolved: List<ResolveInfo> = try {
            val launcher = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
            )
            val leanback = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0
            )
            launcher + leanback
        } catch (e: Exception) {
            Log.e(TAG, "queryIntentActivities failed; returning empty grid (UI stays up)", e)
            emptyList()
        }
        val entries = ArrayList<AppEntry>()
        val seen = LinkedHashSet<String>()
        for (ri in resolved) {
            val act = ri.activityInfo
            val pkg = act?.packageName ?: continue
            if (pkg in excluded) continue
            if (!seen.add(pkg)) continue
            launchableEntry(pm, pkg, act.name)?.let(entries::add)
        }
        // Sideload / packages that only show up via getInstalledApplications.
        try {
            for (info in pm.getInstalledApplications(0)) {
                val pkg = info.packageName ?: continue
                if (pkg in excluded || !seen.add(pkg)) continue
                launchableEntry(pm, pkg, null)?.let(entries::add)
            }
        } catch (e: Exception) {
            Log.w(TAG, "getInstalledApplications failed; keeping intent-query set", e)
        }
        return try {
            entries.sortedBy { it.displayName.lowercase() }
        } catch (e: Exception) {
            Log.e(TAG, "enumerateLaunchable failed; returning empty grid", e)
            emptyList()
        }
    }

    private fun hiddenPackages(): Set<String> {
        return try {
            context.getSharedPreferences(AppSettingsRepositoryImpl.PREFS_FILE, Context.MODE_PRIVATE)
                .getString(AppSettingsRepositoryImpl.KEY_HIDDEN, "")
                .orEmpty()
                .split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        } catch (e: Exception) {
            emptySet()
        }
    }

    /**
     * Phase 5: the full [loadApps] grid re-ordered by "last opened" — most
     * recently used app on the left, least recent on the right, and apps with
     * no usage record kept alphabetical AFTER the used ones (least recent on
     * the far right). Never throws and never drops apps: any permission miss,
     * null service, empty read, or exception just returns the plain alphabetical
     * list, same as [loadApps].
     */
    override fun loadAppsByRecency(): List<AppEntry> {
        val apps = loadApps()
        if (apps.isEmpty()) return apps
        val lastUse: Map<String, Long>? = readLastUsePerPackage()
        // No Usage Access yet (or the platform served no stats): the shelf stays
        // the full alphabetical list rather than a partial recency list.
        if (lastUse == null || lastUse.isEmpty()) return apps
        val used = apps.filter { lastUse.containsKey(it.packageName) }
            .sortedWith(compareByDescending<AppEntry> { lastUse[it.packageName] ?: 0L })
        // `filter` preserves [apps]' order, so these remain alphabetical.
        val unused = apps.filter { it.packageName !in lastUse }
        return used + unused
    }

    /**
     * Last-opened timestamp (ms) per package from the same `PACKAGE_USAGE_STATS`
     * source the Continue-Watching ribbon uses ([RecentAppsSource]): an
     * AppOps permission check first, then [UsageStatsManager.queryUsageStats].
     * [UsageStatsManager.INTERVAL_YEARLY] is read — the widest window this
     * platform's android.jar actually exposes (the legacy `getUsageStats()` /
     * `INTERVAL_TOTAL` are not present) — and a solid "recently opened" horizon.
     * A DAILY window would silently drop apps last used before today and mis-file
     * them as "unused". Returns null (not an exception) whenever the permission
     * is not granted, the service is unavailable, or the read throws.
     */
    private fun readLastUsePerPackage(): Map<String, Long>? {
        try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return null
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
                )
            } else {
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
                )
            }
            if (mode != AppOpsManager.MODE_ALLOWED) return null
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return null
            val now = System.currentTimeMillis()
            // This platform's android.jar ships queryUsageStats() and an interval
            // set that tops out at INTERVAL_YEARLY — the legacy getUsageStats()
            // and INTERVAL_TOTAL are not present — so read the trailing year, the
            // widest window that still reflects the user's real recency. A DAILY
            // window would silently drop apps last used before today.
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, 0L, now)
            if (stats == null || stats.isEmpty()) return null
            // One UsageStats per package for that window; take the max lastTimeUsed
            // defensively in case a build ever returns several rows for one app.
            val lastUse = HashMap<String, Long>()
            for (s in stats) {
                val pkg = s.packageName ?: continue
                if (s.lastTimeUsed > 0) {
                    val prev = lastUse[pkg]
                    if (prev == null || s.lastTimeUsed > prev) lastUse[pkg] = s.lastTimeUsed
                }
            }
            return lastUse
        } catch (e: Exception) {
            Log.e(TAG, "readLastUsePerPackage failed; falling back to alphabetical", e)
            return null
        }
    }

    override fun launch(app: AppEntry) {
        launchSafe(app)
    }

    override fun launchSafe(app: AppEntry): Boolean {
        val pkg = app.packageName
        if (pkg.isBlank()) {
            Log.e(TAG, "launchSafe: blank package name (${app.displayName})")
            return false
        }
        var lastError: Exception? = null
        for (intent in candidateIntents(pkg, app.launchTarget)) {
            try {
                context.startActivity(intent)
                return true
            } catch (e: Exception) {
                // No matching filter for this category combination — try the
                // next candidate rather than failing the launch.
                lastError = e
            }
        }
        if (lastError != null) {
            Log.e(TAG, "launchSafe failed for $pkg", lastError)
        } else {
            Log.e(TAG, "launchSafe: no launch intent for $pkg")
        }
        return false
    }

    /**
     * Launch candidates in order of preference:
     *  1. The stored explicit component (LEANBACK-only apps have no package
     *     launch intent). BOTH launcher categories are tried: intent-category
     *     matching requires the target's filter to declare the intent's
     *     category, and we don't know which one the activity declared.
     *  2. The OS's own per-package launch intent (the previous path; the
     *     canonical choice for apps that got updated).
     */
    private fun candidateIntents(pkg: String, launchTarget: String?): List<Intent> {
        val out = ArrayList<Intent>()
        val component = launchTarget?.let { ComponentName.unflattenFromString(it) }
        if (component != null) {
            out.add(componentIntent(component, Intent.CATEGORY_LAUNCHER))
            out.add(componentIntent(component, Intent.CATEGORY_LEANBACK_LAUNCHER))
        }
        try {
            context.packageManager.getLaunchIntentForPackage(pkg)
                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                ?.let { out.add(it) }
        } catch (e: Exception) {
            // No per-package launch intent (LEANBACK-only app) — covered by
            // the explicit component above.
        }
        return out
    }

    private fun componentIntent(component: ComponentName, category: String): Intent =
        Intent(Intent.ACTION_MAIN).apply {
            setComponent(component)
            addCategory(category)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun launchableEntry(pm: android.content.pm.PackageManager, pkg: String, firstActivity: String?): AppEntry? {
        val info: ApplicationInfo = try {
            pm.getApplicationInfo(pkg, 0)
        } catch (e: Exception) {
            Log.w(TAG, "getApplicationInfo failed for $pkg; skipped", e)
            return null
        }
        // AOSP ApplicationInfo.flags bits (no public constants at API <=34):
        //   0x02 = FLAG_DISABLED_USER → excluded (user/policy disabled on this box)
        if ((info.flags and 0x00000002) != 0) return null
        // Prefer the OS's own launcher choice (survives app updates); fall
        // back to the first query match (LEANBACK-only apps have NO package
        // launch intent at all).
        val launchTarget: String? = try {
            pm.getLaunchIntentForPackage(pkg)?.component?.flattenToString() ?: firstActivity
        } catch (e: Exception) {
            firstActivity
        }
        if (launchTarget.isNullOrEmpty()) return null // no launchable activity at all
        val appName = try {
            pm.getApplicationLabel(info).toString().trim()
        } catch (e: Exception) {
            pkg
        }
        return AppEntry(
            packageName = pkg,
            displayName = appName,
            iconDrawableOrUrl = toBitmapDrawable(pm, info),
            source = SOURCE,
            launchTarget = launchTarget
        )
    }

    /** Normalize whatever drawable type the system hands back into a BitmapDrawable. */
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
        /** Home grid: ourselves, the stock launcher, and TV Settings. */
        val EXCLUDED_FROM_HOME = setOf(
            "com.launchbox.tv",
            "com.google.android.apps.tv.launcherx",
            "com.android.tv.settings"
        )
        /** Settings inspector lists everything launchable except ourselves. */
        val EXCLUDED_FROM_SETTINGS = setOf("com.launchbox.tv")
    }
}

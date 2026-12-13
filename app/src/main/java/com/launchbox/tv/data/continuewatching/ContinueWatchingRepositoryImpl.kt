package com.launchbox.tv.data.continuewatching

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import com.launchbox.tv.R
import com.launchbox.tv.data.ContinueItem
import com.launchbox.tv.data.ContinueWatchingRepository
import com.launchbox.tv.data.appsettings.AppSettingsRepository
import java.util.Locale

/**
 * Phase-4 REAL [ContinueWatchingRepository] for boxes with NO carrier TV provider
 * (Google Free Play / Google Free TV):
 *
 *   1. [TvProviderSource] — preferred when a `content://android.tv.watch` provider is
 *      present (carrier boxes, or any future OTA that adds one): true show/episode
 *      "next up" data. Auto-detected, no config.
 *   2. [RecentAppsSource] — the default path: ribbon built from the app-usage poll
 *      (recently opened apps + session lengths). Needs the one-time Usage Access
 *      grant; until then exactly ONE honest setup card is shown (no fake titles).
 *
 * Dismissals are remembered per "title|source" token for the next [DISMISS_WINDOW_MS]
 * in [DISMISS_SHARED_PREFS], so a d-pad "×" doesn't bounce a card on the next refresh.
 *
 * Both sources are injected seams (defaults are the real ones) so a future
 * curated-data phase can drop in without touching the ribbon UI.
 */
class ContinueWatchingRepositoryImpl(
    private val context: Context,
    private val appSettings: AppSettingsRepository? = null,
    private val tvProviderSource: () -> List<ContinueItem> = { TvProviderSource(context).loadItems() },
    private val recentAppsSource: () -> List<ContinueItem> = { RecentAppsSource(context).loadItems() },
    private val recentAppsGranted: () -> Boolean = { RecentAppsSource(context).isGranted() }
) : ContinueWatchingRepository {

    override fun loadItems(): List<ContinueItem> {
        val raw =
            runCatching { tvProviderSource() }.getOrDefault(emptyList())
                .ifEmpty { runCatching { recentAppsSource() }.getOrDefault(emptyList()) }
                .filter { allowedOnRibbon(it) }

        if (raw.isNotEmpty()) {
            val dismissed = readDismissed()
            if (dismissed.isEmpty()) return raw
            return raw.filter { token(it) !in dismissed }
        }

        // No provider AND no recent apps: either Usage Access isn't granted yet
        // (show the one-tap setup card) or the box is brand-new (hide the row).
        if (!recentAppsGranted()) {
            Log.i(TAG, "usage access not granted; ribbon shows setup card")
            return listOf(usageAccessCard())
        }
        return emptyList()
    }

    override fun needsUsageAccess(): Boolean {
        // True only when we WOULD use the usage-stats path but can't yet read it.
        if (runCatching { tvProviderSource() }.getOrDefault(emptyList()).isNotEmpty()) return false
        if (runCatching { recentAppsSource() }.getOrDefault(emptyList()).isNotEmpty()) return false
        return !recentAppsGranted()
    }

    override fun dismiss(item: ContinueItem) {
        val now = System.currentTimeMillis()
        val t = token(item)
        val cur = readDismissed().toMutableMap()
        cur[t] = now
        val pruned = cur.filterValues { now - it < DISMISS_WINDOW_MS }.toMutableMap()
        writeDismissed(pruned)
    }

    override fun openUsageAccessSetup(activity: Activity): Boolean {
        val pm = activity.packageManager
        val candidates = arrayOf(
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.parse("package:" + context.packageName)),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            if (pm.resolveActivity(intent, 0) != null) {
                activity.startActivity(intent)
                return true
            }
        }
        return false
    }

    /**
     * Setup card always passes. Everything else is opt-in via Settings →
     * All Apps → Add to Continue Watching. Missing [packageName] cannot
     * be allowlisted, so it is dropped.
     */
    private fun allowedOnRibbon(item: ContinueItem): Boolean {
        if (item.launchHint == ContinueWatchingRepository.SETUP_LAUNCH_HINT) return true
        val pkg = item.packageName ?: item.launchHint
        if (pkg.isNullOrBlank()) return false
        return appSettings?.isContinueEnabled(pkg) == true
    }

    // ---- internals -----------------------------------------------------------

    private fun usageAccessCard(): ContinueItem = ContinueItem(
        title = context.getString(R.string.cont_setup_title),
        subtitle = context.getString(R.string.cont_setup_subtitle),
        sourceApp = context.getString(R.string.cont_setup_source),
        resumeLabel = context.getString(R.string.cont_setup_resume),
        launchHint = ContinueWatchingRepository.SETUP_LAUNCH_HINT
    )

    private fun token(item: ContinueItem): String =
        "${item.title}|${item.sourceApp}".lowercase(Locale.ROOT)

    private fun readDismissed(): Map<String, Long> {
        val p = context.getSharedPreferences(DISMISS_SHARED_PREFS, Context.MODE_PRIVATE)
        val out = HashMap<String, Long>()
        for (key in p.all.keys) {
            val v = p.getString(key, null)?.toLongOrNull() ?: continue
            out[key] = v
        }
        return out
    }

    private fun writeDismissed(m: Map<String, Long>) {
        context.getSharedPreferences(DISMISS_SHARED_PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply { m.forEach { (k, v) -> putString(k, v.toString()) } }
            .apply()
    }

    companion object {
        private const val TAG = "ContinueWatching"
        private const val DISMISS_WINDOW_MS = 30L * 60L * 1000L
        private const val DISMISS_SHARED_PREFS = "launchbox_continue_dismissed"
    }
}

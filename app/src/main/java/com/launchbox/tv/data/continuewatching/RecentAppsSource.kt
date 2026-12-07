package com.launchbox.tv.data.continuewatching

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import com.launchbox.tv.data.ContinueItem

/**
 * Continue-Watching source built from **app usage stats** — the primary path on
 * Google Free Play / Google Free TV boxes, which have no carrier
 * `android.tv.watch` provider and no TV listings to read.
 *
 * The OS already records every app foreground/background transition; this source
 * reads the last [WINDOW_DAYS] days of those events and renders the most recently
 * opened launchable apps as ribbon cards. When a session ran at least
 * [MIN_SESSION_MIN] minutes, the card carries that "N min session" label —
 * a real watching signal without fabricated titles.
 *
 * Requires the special `PACKAGE_USAGE_STATS` permission (Settings → Usage access).
 * Until the user grants it, [ContinueWatchingRepositoryImpl] shows a single setup
 * card instead of fabricated data.
 *
 * Pure platform APIs — 32-bit (armeabi-v7a) safe, no third-party dependencies.
 *
 * Thread note: `queryEvents` is a local binder call; call off the main thread
 * (LauncherActivity already refreshes this row on a background thread).
 */
internal class RecentAppsSource(private val context: Context) {

    /** True only when the OS has granted Launch Box `PACKAGE_USAGE_STATS`. */
    fun isGranted(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Most recently foregrounded apps in the window, as ribbon cards, newest last-open
     * first. Returns an empty list (never throws) if the permission is missing or the
     * platform declines to serve usage data.
     */
    fun loadItems(now: Long = System.currentTimeMillis()): List<ContinueItem> {
        if (!isGranted()) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()
        val start = now - WINDOW_DAYS * 24L * 60L * 60L * 1000L
        val pm = context.packageManager
        val sessions = HashMap<String, Session>()

        var fgPending: Pair<String, Long>? = null // (package, MOVE_TO_FOREGROUND timestamp)
        val iter = usm.queryEvents(start, now)
        val ev = UsageEvents.Event()
        while (iter.hasNextEvent()) {
            iter.getNextEvent(ev)
            when (ev.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    val s = sessions.getOrPut(ev.packageName) { Session() }
                    if (ev.timeStamp > s.lastForeground) s.lastForeground = ev.timeStamp
                    fgPending = ev.packageName to ev.timeStamp
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                    val p = fgPending
                    if (p != null && p.first == ev.packageName && ev.timeStamp > p.second) {
                        val s = sessions.getOrPut(ev.packageName) { Session() }
                        s.duration = ev.timeStamp - p.second
                        s.endedAt = ev.timeStamp
                    }
                    fgPending = null
                }
            }
        }

        val myPkg = context.packageName
        return sessions.entries
            .filter { (pkg, s) ->
                pkg != myPkg &&
                    pkg !in EXCLUDED_PACKAGES &&
                    s.lastForeground > 0 &&
                    pm.getLaunchIntentForPackage(pkg) != null // only apps we can actually open
            }
            .sortedByDescending { (_, s) -> s.lastForeground }
            .take(RIBBON_MAX_ITEMS)
            .mapNotNull { (pkg, s) ->
                val label = appLabel(pm, pkg) ?: return@mapNotNull null
                val watched = s.duration >= MIN_SESSION_MIN * 60L * 1000L
                val subtitle = buildString {
                    if (watched) append(fmtMinutes(s.duration)).append(" min session")
                    append(if (watched) " · " else "Last ")
                    append(if (watched) "seen" else "opened")
                    append(" ").append(timeAgo(now, s.lastForeground))
                }
                ContinueItem(
                    title = label,
                    subtitle = subtitle,
                    sourceApp = label,
                    thumbnailUrl = null,
                    resumeLabel = "Resume",
                    launchHint = pkg
                )
            }
    }

    private fun appLabel(pm: PackageManager, pkg: String): String? = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private fun timeAgo(now: Long, ts: Long): String {
        val m = (now - ts) / 60000L
        return when {
            m < 1 -> "just now"
            m < 60 -> "${m} min ago"
            m < 24 * 60 -> "${m / 60} h ago"
            else -> "${m / (24 * 60)} d ago"
        }
    }

    private fun fmtMinutes(ms: Long): String {
        val min = ms / 60000L
        return if (min < 60) "${min} min" else "${min / 60}h ${min % 60}m"
    }

    private companion object {
        const val RIBBON_MAX_ITEMS = 8
        const val WINDOW_DAYS = 14
        const val MIN_SESSION_MIN = 3L
        val EXCLUDED_PACKAGES = setOf(
            "com.android.tv.settings",
            "com.google.android.tv.settings",
            "com.android.settings",
            "com.google.android.gms",
            "com.google.android.gms.tv"
        )
    }

    private class Session {
        var lastForeground: Long = 0
        var duration: Long = 0
        var endedAt: Long = 0
    }
}

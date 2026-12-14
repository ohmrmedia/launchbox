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

        // Two platform event families: older builds emit MOVE_TO_FOREGROUND /
        // MOVE_TO_BACKGROUND, but Android 13+/14 boxes (Google Free Play / Free
        // TV) emit the finer-grained ACTIVITY_RESUMED / ACTIVITY_STOPPED pair —
        // and no MOVE_TO_* events at all, which is why reading only the old pair
        // produced an empty list and a vanished Continue row on exactly those
        // boxes. Accept both. ACTIVITY_PAUSED is transient (in-app navigation)
        // and deliberately ignored; ACTIVITY_STOPPED is the definitive
        // "app left the foreground" signal.
        val openSession = HashMap<String, Long>() // pkg -> foreground start ts
        val iter = usm.queryEvents(start, now)
        val ev = UsageEvents.Event()
        while (iter.hasNextEvent()) {
            iter.getNextEvent(ev)
            val p = ev.packageName
            when (ev.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND,
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    // A new foreground app closes any other app's dangling session.
                    for (other in openSession.keys.toList()) {
                        if (other != p) {
                            val begin = openSession.remove(other)
                            if (begin != null) commit(sessions, other, begin, ev.timeStamp)
                        }
                    }
                    val s = sessions.getOrPut(p) { Session() }
                    if (ev.timeStamp > s.lastForeground) s.lastForeground = ev.timeStamp
                    // First foreground in the burst opens the session; later
                    // RESUMEDs (detail screens) keep the original start.
                    openSession[p] = openSession[p] ?: ev.timeStamp
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val begin = openSession.remove(p)
                    if (begin != null) commit(sessions, p, begin, ev.timeStamp)
                }
            }
        }
        // Still in the foreground at the window's end: close with `now`.
        for (p in openSession.keys.toList()) {
            val begin = openSession.remove(p)
            if (begin != null) commit(sessions, p, begin, now)
        }

        val myPkg = context.packageName
        return sessions.entries
            .filter { (pkg, s) ->
                pkg != myPkg &&
                    pkg !in EXCLUDED_PACKAGES &&
                    s.lastForeground > 0 &&
                    isLaunchable(pm, pkg)
            }
            .sortedByDescending { (_, s) -> s.lastForeground }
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
                    launchHint = pkg,
                    packageName = pkg
                )
            }
    }

    /** Folds a finished [begin, end] foreground interval into [sessions]. */
    private fun commit(
        sessions: HashMap<String, Session>,
        pkg: String,
        begin: Long,
        end: Long,
    ) {
        if (end <= begin) return
        val s = sessions.getOrPut(pkg) { Session() }
        val dur = end - begin
        if (dur > s.duration) s.duration = dur
        if (end > s.endedAt) s.endedAt = end
    }

    /** TV-only apps have no phone LAUNCHER; phone sideloads have no leanback. */
    private fun isLaunchable(pm: PackageManager, pkg: String): Boolean = try {
        pm.getLeanbackLaunchIntentForPackage(pkg) != null ||
            pm.getLaunchIntentForPackage(pkg) != null
    } catch (_: Exception) {
        false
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
        const val WINDOW_DAYS = 14
        /** Sessions shorter than this still appear, just without a "N min" label. */
        const val MIN_SESSION_MIN = 3
        /** Launcher / settings / GMS packages never belong in the ribbon. */
        val EXCLUDED_PACKAGES = setOf(
            "com.android.tv.settings",
            "com.google.android.tv.settings",
            "com.android.settings",
            "com.google.android.gms",
            "com.google.android.gms.tv",
            // The system launcher RESUMEs on every app return (ACTIVITY_RESUMED
            // flood); it is the UI itself, not a watched app.
            "com.google.android.apps.tv.launcherx",
            "com.android.tv",
            "com.google.android.tv"
        )
    }

    private class Session {
        var lastForeground: Long = 0
        var duration: Long = 0
        var endedAt: Long = 0
    }
}

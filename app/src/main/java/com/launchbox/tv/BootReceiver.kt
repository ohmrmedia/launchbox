package com.launchbox.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.launchbox.tv.ui.launcher.LauncherActivity

/**
 * Makes Launch Box "the app that loads on launch": when the TV powers on
 * ([android.content.Intent.ACTION_BOOT_COMPLETED]) — or right after a fresh
 * install / upgrade ([android.content.Intent.ACTION_MY_PACKAGE_REPLACED]) —
 * Launch Box is brought to the front so it is the first thing on screen.
 *
 * This deliberately does NOT touch the HOME button. The system's OEM launcher
 * remains the HOME destination; we simply auto-start Launch Box on boot, which
 * is exactly "the app that loads on launch."
 *
 * Android 12+ background-activity-start restrictions EXEMPT the boot scenario,
 * so a FLAG_ACTIVITY_NEW_TASK launch is permitted here. The short delay lets
 * the shell finish booting right before we pull Launch Box to the front.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Only react to the two boot-lifecycle actions we registered for, so a
        // stray broadcast never launches us unexpectedly.
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {}
            else -> return
        }

        val launch = Intent(context, LauncherActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }

        // Give boot a beat so the system UI is ready before we take focus.
        android.os.Handler(context.mainLooper).postDelayed(
            { runCatching { context.startActivity(launch) } },
            BOOT_LAUNCH_DELAY_MS
        )
    }

    private companion object {
        const val BOOT_LAUNCH_DELAY_MS = 3_000L
    }
}

package com.launchbox.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.launchbox.tv.ui.launcher.LauncherActivity

/**
 * Makes Launch Box "the app that loads on launch" **when the user has chosen
 * it on Settings → Home screen**. [home_choice] = 1 means Launch Box; 0
 * (default) means Google TV — in that case this receiver is a no-op and the
 * OEM home stays first at power-on.
 *
 * This deliberately does NOT touch the HOME button. The system's OEM launcher
 * remains the HOME destination on firmware-pinned boxes.
 *
 * Android 12+ background-activity-start restrictions EXEMPT the boot scenario,
 * so a FLAG_ACTIVITY_NEW_TASK launch is permitted here. The short delay lets
 * the shell finish booting right before we pull Launch Box to the front.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {}
            else -> return
        }

        val choice = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_HOME_CHOICE, 0)
        if (choice != 1) return

        val launch = Intent(context, LauncherActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }

        android.os.Handler(context.mainLooper).postDelayed(
            { runCatching { context.startActivity(launch) } },
            BOOT_LAUNCH_DELAY_MS
        )
    }

    private companion object {
        const val PREFS = "launchbox"
        const val KEY_HOME_CHOICE = "home_choice"
        const val BOOT_LAUNCH_DELAY_MS = 3_000L
    }
}

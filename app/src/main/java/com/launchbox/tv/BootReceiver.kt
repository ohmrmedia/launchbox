package com.launchbox.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.launchbox.tv.ui.launcher.LauncherActivity

/**
 * When the user chose Launch Box as home (`home_choice` = 1), bring it
 * forward after boot. Google TV is still the firmware Home-button target
 * on this box; we overlay it at startup (and a few times after) so boot
 * actually lands on Launch Box. Never disable the stock launcher.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_USER_UNLOCKED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON" -> {}
            else -> return
        }

        val choice = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_HOME_CHOICE, 0)
        if (choice != 1) return

        val launch = Intent(context, LauncherActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        val handler = android.os.Handler(context.mainLooper)
        for (delay in BOOT_RETRY_MS) {
            handler.postDelayed(
                { runCatching { context.startActivity(launch) } },
                delay
            )
        }
    }

    private companion object {
        const val PREFS = "launchbox"
        const val KEY_HOME_CHOICE = "home_choice"
        val BOOT_RETRY_MS = longArrayOf(2_000L, 6_000L, 12_000L, 20_000L)
    }
}

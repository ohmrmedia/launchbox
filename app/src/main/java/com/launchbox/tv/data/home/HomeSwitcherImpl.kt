package com.launchbox.tv.data.home

import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import com.launchbox.tv.R
import com.launchbox.tv.data.HomeSwitcher

/**
 * Launch Box's own package name (the HOME-role candidate).
 */
const val LAUNCH_BOX_PACKAGE = "com.launchbox.tv"

/**
 * Fallback package name of the Google TV / Android TV home launcher.
 *
 * Verified on an Onn 4K Pro (JUSA2637002565) Google TV build.
 * Never `pm disable-user` the stock launcher — see docs/DEVICE_RECOVERY.md.
 */
const val GOOGLE_TV_PACKAGE = "com.google.android.apps.tv.launcherx"

/**
 * Makes Launch Box (or Google TV) the system home app.
 *
 * Becoming home: enable the [HOME_ALIAS] HOME intent, then
 * [RoleManager.createRequestRoleIntent] from a foreground [Activity]
 * (Allow/Deny for this app — not a list).
 *
 * Reverting: disable [HOME_ALIAS] so Launch Box is no longer a HOME
 * candidate; the system falls back to Google TV. Then start Google TV.
 * Do not open ACTION_HOME_SETTINGS — on this box that activity is a
 * black screen.
 *
 * Constructed with an application [Context]; callers must pass the live
 * [Activity] so the role request is not started from a non-foreground
 * context.
 */
class HomeSwitcherImpl(private val context: Context) : HomeSwitcher {

    override fun setHomeToLaunchBox(activity: Activity) {
        setHomeAliasEnabled(true)
        if (isLaunchBoxHome()) {
            Log.i(TAG, "already holds ROLE_HOME")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val roleManager = activity.getSystemService(RoleManager::class.java)
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    activity.startActivity(roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME))
                    Log.i(TAG, "ROLE_HOME request started")
                    return
                }
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "ROLE_HOME request UI missing", e)
            } catch (e: SecurityException) {
                Log.w(TAG, "ROLE_HOME request denied", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "ROLE_HOME request needs a foreground activity", e)
            }
        }
        Toast.makeText(activity, R.string.toast_home_role_unavailable, Toast.LENGTH_LONG).show()
        Log.w(TAG, "ROLE_HOME unavailable")
    }

    override fun setHomeToGoogleTv(activity: Activity) {
        setHomeAliasEnabled(false)
        val launched = launchGoogleTv(activity)
        if (launched) {
            Toast.makeText(activity, R.string.toast_home_reverted, Toast.LENGTH_SHORT).show()
            Log.i(TAG, "HOME alias disabled; started Google TV")
        } else {
            Toast.makeText(activity, R.string.toast_gtv_missing, Toast.LENGTH_LONG).show()
            Log.e(TAG, "HOME alias disabled but Google TV did not start")
        }
    }

    override fun isLaunchBoxHome(): Boolean {
        if (!isHomeAliasEnabled()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Log.w(TAG, "isLaunchBoxHome(): pre-API-29 — no RoleManager")
            return false
        }
        return try {
            val roleManager = context.getSystemService(RoleManager::class.java)
            roleManager != null && roleManager.isRoleHeld(RoleManager.ROLE_HOME)
        } catch (e: SecurityException) {
            Log.w(TAG, "isRoleHeld() denied", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "ROLE_HOME not registered on this build", e)
            false
        }
    }

    private fun homeAlias(): ComponentName =
        ComponentName(LAUNCH_BOX_PACKAGE, "$LAUNCH_BOX_PACKAGE.Home")

    private fun isHomeAliasEnabled(): Boolean {
        return try {
            val state = context.packageManager.getComponentEnabledSetting(homeAlias())
            state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        } catch (e: Exception) {
            Log.w(TAG, "getComponentEnabledSetting failed", e)
            true
        }
    }

    private fun setHomeAliasEnabled(enabled: Boolean) {
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        try {
            context.packageManager.setComponentEnabledSetting(
                homeAlias(),
                state,
                PackageManager.DONT_KILL_APP
            )
            Log.i(TAG, "HOME alias enabled=$enabled")
        } catch (e: Exception) {
            Log.e(TAG, "failed to set HOME alias enabled=$enabled", e)
        }
    }

    private fun launchGoogleTv(activity: Activity): Boolean {
        val pkg = resolveGoogleTvPackage().ifEmpty { GOOGLE_TV_PACKAGE }
        val home = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage(pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (activity.packageManager.resolveActivity(home, 0) != null) {
            return try {
                activity.startActivity(home)
                true
            } catch (e: Exception) {
                Log.w(TAG, "start Google TV HOME failed", e)
                false
            }
        }
        val leanback = activity.packageManager.getLeanbackLaunchIntentForPackage(pkg)
            ?: activity.packageManager.getLaunchIntentForPackage(pkg)
        if (leanback != null) {
            leanback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                activity.startActivity(leanback)
                true
            } catch (e: Exception) {
                Log.w(TAG, "start Google TV launch intent failed", e)
                false
            }
        }
        return false
    }

    private fun resolveGoogleTvPackage(): String {
        return try {
            context.packageManager
                .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .map { it.activityInfo.packageName }
                .firstOrNull {
                    it.startsWith("com.google.android.apps.tv") || it.startsWith("com.google.android.tv")
                }
                ?: ""
        } catch (e: Exception) {
            Log.w(TAG, "resolveGoogleTvPackage(): detection failed", e)
            ""
        }
    }

    private companion object {
        const val TAG = "HomeSwitcher"
    }
}

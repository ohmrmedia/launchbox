package com.launchbox.tv.data.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.app.role.RoleManager
import android.provider.Settings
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
 * Verified on an Onn 4K Pro (JUSA2637002565) Google TV build, Phase 4
 * 2026-12-06. Older Android TV boxes ship the launcher under
 * `com.google.android.apps.tv`. [HomeSwitcherImpl.setHomeToGoogleTv] resolves
 * the attached box's actual launcher at runtime and only falls back to this
 * const when that yields nothing — so this is a safety net, not a hard
 * requirement. Swap here if you target a box whose launcher is neither.
 *
 * Boot (what opens at power-on) is a separate concern: [com.launchbox.tv.BootReceiver]
 * honors Settings → Home screen (`home_choice`). This class only drives the
 * optional ROLE_HOME request. Never `pm disable-user` the stock launcher.
 */
const val GOOGLE_TV_PACKAGE = "com.google.android.apps.tv.launcherx"

/**
 * REAL Phase-2 [HomeSwitcher] built only on platform APIs — no stubs involved.
 *
 * Three-tier ladder for both directions:
 * 1. API 29+ [RoleManager] `ROLE_HOME` request intent, `setPackage(<candidate>)`
 *    so the system role dialog pre-selects the app we want the user to pick.
 * 2. `Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS` when the role system is
 *    unavailable but the default-apps screen resolves.
 * 3. `ACTION_MAIN` + `CATEGORY_HOME` chooser as the last resort.
 *
 * Every platform call is guarded (`ActivityNotFoundException`,
 * `SecurityException`) so a launcher can never crash on a home-switch attempt.
 * Constructed with an application [Context] (single instance in
 * [com.launchbox.LaunchBoxApp.services]); launched intents carry
 * `FLAG_ACTIVITY_NEW_TASK` because the context is not an Activity.
 *
 * Phase 4 greps the `HomeSwitcher` log line (`tier N fired`) to see which
 * rung the device used.
 */
class HomeSwitcherImpl(private val context: Context) : HomeSwitcher {

    override fun setHomeToLaunchBox() = requestHome(LAUNCH_BOX_PACKAGE, gtv = false)

    override fun setHomeToGoogleTv() =
        requestHome(resolveGoogleTvPackage().ifEmpty { GOOGLE_TV_PACKAGE }, gtv = true)

    /**
     * Discover the attached box's actual Google TV / Android TV home launcher
     * at runtime so the role request pre-selects the right app on whatever OEM
     * build is present (Google TV → `com.google.android.apps.tv.launcherx`;
     * older Android TV → `com.google.android.apps.tv`). Never throws; returns
     * "" when no Google launcher is found so callers fall back to
     * [GOOGLE_TV_PACKAGE].
     */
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

    override fun isLaunchBoxHome(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            // Documented limitation: pre-API-29 builds have no RoleManager, so
            // we cannot distinguish "Launch Box" from "Google TV" home. The UI
            // surfaces this as "Unknown" rather than a false assertion.
            Log.w(TAG, "isLaunchBoxHome(): pre-API-29 — no RoleManager, cannot verify home role")
            return false
        }
        return try {
            val roleManager = context.getSystemService(RoleManager::class.java)
            roleManager != null &&
                roleManager.isRoleHeld(RoleManager.ROLE_HOME) &&
                context.packageManager
                    .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                    ?.resolvePackageName == LAUNCH_BOX_PACKAGE
        } catch (e: SecurityException) {
            Log.w(TAG, "isRoleHeld() denied", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "ROLE_HOME not registered on this build", e)
            false
        }
    }

    private fun requestHome(pkg: String, gtv: Boolean) {
        // ---- Tier 1: role request with our package pre-selected ----
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val roleManager = context.getSystemService(RoleManager::class.java)
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_HOME)) {
                    val intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_HOME)
                        .setPackage(pkg)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    Log.i(TAG, "tier 1 fired (roleManager) pkg=$pkg")
                    return
                }
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "tier 1 failed: no role UI activity", e)
            } catch (e: SecurityException) {
                Log.w(TAG, "tier 1 failed: security", e)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "tier 1 failed: not called from a foreground context", e)
            }
        }

        // ---- Tier 2: default-apps settings screen ----
        try {
            val intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            if (context.packageManager.queryIntentActivities(intent, 0).isNotEmpty()) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                toast(resolveStr(if (gtv) R.string.toast_home_pick_gtv else R.string.toast_home_pick))
                Log.i(TAG, "tier 2 fired (manage-default-apps) pkg=$pkg")
                return
            }
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "tier 2 failed: no default-apps settings", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "tier 2 failed: security", e)
        }

        // ---- Tier 3: HOME chooser ----
        try {
            context.startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            toast(resolveStr(if (gtv) R.string.toast_home_manual_gtv else R.string.toast_home_manual))
            Log.i(TAG, "tier 3 fired (home-chooser) pkg=$pkg")
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "tier 3 failed: device has no home UI at all", e)
            toast(resolveStr(R.string.toast_open_failed))
        } catch (e: SecurityException) {
            Log.e(TAG, "tier 3 failed: security", e)
        }
    }

    private fun resolveStr(resId: Int): String = context.getString(resId)

    private fun toast(text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val TAG = "HomeSwitcher"
    }
}
package com.launchbox.tv.ui.settings

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.launchbox.LaunchBoxApp
import com.launchbox.tv.R

/**
 * Phase-2 settings pane (AppCompat, no fragments).
 *
 * - Black leanback-styled sheet; focusable rows driven by [settings_row_bg].
 * - Home status row reflects [com.launchbox.tv.data.HomeSwitcher.isLaunchBoxHome].
 * - Make-Home / Revert rows call the REAL HomeSwitcher latch.
 * - YouTube ribbon row is an info row reflecting the wired ribbon state.
 * - Back = ImageButton or the hardware BACK key.
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val back = findViewById<ImageView>(R.id.settings_back)
        back.setOnClickListener { finish() }

        val statusRow = findViewById<TextView>(R.id.settings_row_home_status)
        val makeHome = findViewById<TextView>(R.id.settings_row_make_home)
        val revert = findViewById<TextView>(R.id.settings_row_revert)
        val system = findViewById<TextView>(R.id.settings_row_system)
        val ytRow = findViewById<TextView>(R.id.settings_row_youtube)

        val services = app().services

        makeHome.setOnClickListener {
            services.homeSwitcher.setHomeToLaunchBox()
            // remember the choice so the launcher's not-home banner tracks intent
            prefs().edit().putInt(KEY_HOME_CHOICE, 1).apply()
            refreshStatus(statusRow)
        }

        revert.setOnClickListener {
            services.homeSwitcher.setHomeToGoogleTv()
            // reversion clears the "home_choice=1" intent from onboarding
            prefs().edit().putInt(KEY_HOME_CHOICE, 0).apply()
            refreshStatus(statusRow)
        }

        system.setOnClickListener { openSystemSettings() }

        refreshStatus(statusRow)
        refreshYouTube(ytRow)

        wireFocusScale(
            back,
            statusRow,
            makeHome,
            revert,
            system,
            findViewById(R.id.settings_row_about)
        )
    }

    override fun onResume() {
        super.onResume()
        refreshStatus(findViewById<TextView>(R.id.settings_row_home_status))
        refreshYouTube(findViewById<TextView>(R.id.settings_row_youtube))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun app(): LaunchBoxApp = application as LaunchBoxApp

    private fun prefs() = getSharedPreferences(PREFS, Activity.MODE_PRIVATE)

    private fun refreshStatus(row: TextView) {
        val statusRes = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ->
                R.string.settings_home_value_unknown // no RoleManager pre-API-29
            app().services.homeSwitcher.isLaunchBoxHome() -> R.string.settings_home_value_lb
            else -> R.string.settings_home_value_gtv
        }
        row.text = getString(R.string.settings_home_current, getString(statusRes))
    }

    /** YouTube info row: wired + key → on; wired without key → hint; not wired → off. */
    private fun refreshYouTube(row: TextView) {
        val yt = app().services.youtube
        val stateRes = when {
            yt == null -> R.string.settings_state_off
            yt.hasKey() -> R.string.settings_state_on
            else -> R.string.settings_state_nokey
        }
        row.text = getString(R.string.settings_youtube_status, getString(stateRes))
    }

    /**
     * Launch the stock Android TV / Google TV system settings app (Wi-Fi, accounts,
     * developer options). This is the permanent in-app escape hatch: when Launch Box
     * is home, the stock launcher's settings entry points are hidden, so this row is
     * the only UI path back to system settings — no ADB needed.
     *
     * Ladder (first hit wins):
     *   1. the generic Settings.ACTION_SETTINGS framework action — resolves on any
     *      Android TV build (hits com.android.tv.settings on this box, verified via
     *      `pm list packages` 2026-12-05);
     *   2. explicit components on the known TV-settings package names;
     *   3. MAIN/DEFAULT activities declared inside the settings packages;
     *   4. toast if nothing on this build resolves.
     */
    private fun openSystemSettings() {
        val pm = packageManager
        val knownPkgs = listOf(
            "com.android.tv.settings",        // ONN/Droidlogic TV (verified on JUSA2637002565)
            "com.google.android.tv.settings" // stock Google TV builds
        )

        val candidates =
            listOf(Intent(android.provider.Settings.ACTION_SETTINGS)) +
            knownPkgs.flatMap { pkg ->
                listOf(
                    Intent().setComponent(ComponentName(pkg, "$pkg.Settings")),
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_DEFAULT)
                        .setPackage(pkg)
                )
            }
        for (i in candidates) {
            if (pm.resolveActivity(i, 0) != null) {
                startActivity(i)
                return
            }
        }
        Toast.makeText(this, R.string.toast_system_settings_unavailable, Toast.LENGTH_SHORT).show()
    }

    /** Leanback focus feedback: row scales up on focus, back to 1.0 on blur. */
    private fun wireFocusScale(vararg views: View) {
        for (v in views) {
            v.setOnFocusChangeListener { _, hasFocus ->
                val scale = if (hasFocus) 1.04f else 1f
                v.animate().scaleX(scale).scaleY(scale).setDuration(120L).start()
            }
        }
    }

    private companion object {
        const val PREFS = "launchbox"
        const val KEY_HOME_CHOICE = "home_choice"
    }
}

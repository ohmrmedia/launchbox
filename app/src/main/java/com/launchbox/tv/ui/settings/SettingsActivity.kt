package com.launchbox.tv.ui.settings

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.launchbox.LaunchBoxApp
import com.launchbox.tv.R
import com.launchbox.tv.ui.AllAppsMode

/**
 * Settings screen — Phase 5 + 5b (Google TV two-pane style).
 *
 * Layout contract (activity_settings.xml):
 *   left rail : 5 focusable category rows (settings_rail_*)
 *   right pane: 5 sections (panel_*), only one visible at a time.
 *
 * Focus flow: D-pad moves focus rail ⇄ detail pane; focusing a rail row
 * previews its detail pane (plan contract: only the pane matching the
 * focused category is visible); SELECT on a rail row dives focus into that
 * pane; SELECT on a detail row performs the action.
 * The old "row never gains focus" bug (clickable/focusable=false on the
 * mode rows) is gone by construction — every interactive row is focusable.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences

    // Rail rows (left) and their detail panes (right), same index order.
    private lateinit var rail: List<LinearLayout>
    private lateinit var panels: List<LinearLayout>
    private var railIndex = 0

    // Detail-pane views that carry dynamic state.
    private lateinit var statusHome: TextView
    private lateinit var statusClock: TextView
    private lateinit var statusYouTube: TextView
    private lateinit var rowModeMatrix: LinearLayout
    private lateinit var rowModeSingle: LinearLayout
    private lateinit var tagMatrix: TextView
    private lateinit var tagSingle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
        val services = app().services

        statusHome = findViewById(R.id.settings_row_home_status)
        statusClock = findViewById(R.id.settings_row_clock_status)
        statusYouTube = findViewById(R.id.settings_row_youtube)
        rowModeMatrix = findViewById(R.id.settings_row_mode_matrix)
        rowModeSingle = findViewById(R.id.settings_row_mode_single)
        tagMatrix = findViewById(R.id.settings_tag_matrix)
        tagSingle = findViewById(R.id.settings_tag_single)

        rail = listOf(
            findViewById(R.id.settings_rail_home),
            findViewById(R.id.settings_rail_apps),
            findViewById(R.id.settings_rail_clock),
            findViewById(R.id.settings_rail_youtube),
            findViewById(R.id.settings_rail_about)
        )
        panels = listOf(
            findViewById(R.id.panel_home),
            findViewById(R.id.panel_apps),
            findViewById(R.id.panel_clock),
            findViewById(R.id.panel_youtube),
            findViewById(R.id.panel_about)
        )

        // Rail = navigation. Focus lands on the row; SELECT switches the pane.
        rail.forEachIndexed { i, row -> row.setOnClickListener { selectRail(i) } }

        // Home screen actions — real HomeSwitcher component latch + intent memory kept.
        findViewById<LinearLayout>(R.id.settings_row_make_home).setOnClickListener {
            services.homeSwitcher.setHomeToLaunchBox()
            prefs.edit().putInt(KEY_HOME_CHOICE, 1).apply()
            refreshHome()
        }
        findViewById<LinearLayout>(R.id.settings_row_revert).setOnClickListener {
            services.homeSwitcher.setHomeToGoogleTv()
            prefs.edit().putInt(KEY_HOME_CHOICE, 0).apply()
            refreshHome()
        }

        // All Apps layout mode — selectable option cards (the 5b fix), persisted at AllAppsMode.KEY.
        rowModeMatrix.setOnClickListener { setMode(AllAppsMode.MATRIX) }
        rowModeSingle.setOnClickListener { setMode(AllAppsMode.SINGLE) }

        // System date/time escape hatch — both the Clock pane and About pane entries.
        val openSystem = View.OnClickListener { openSystemSettings() }
        findViewById<LinearLayout>(R.id.settings_row_clock_system).setOnClickListener(openSystem)
        findViewById<LinearLayout>(R.id.settings_row_system).setOnClickListener(openSystem)

        // Leanback focus feedback on every interactive row (rail + detail actions):
        // scale while focused, plus white-fill-safe content inversion (the focus
        // background is a solid white fill, so focused content must flip to black).
        val contentRows = listOf(
            findViewById<View>(R.id.settings_row_make_home),
            findViewById<View>(R.id.settings_row_revert),
            rowModeMatrix,
            rowModeSingle,
            findViewById<View>(R.id.settings_row_clock_system),
            findViewById<View>(R.id.settings_row_system)
        )
        val focusRows = rail.toList() + contentRows
        wireFocusFeedback(focusRows) { row, hasFocus ->
            // Plan contract: only the pane matching the FOCUSED rail category
            // is visible — swap it as the highlight moves. Must not
            // requestFocus here: the rail row being focused would immediately
            // hand focus back to the new pane and the white fill would chase
            // it around. (No-op for detail-pane rows: rail.indexOf < 0.)
            val i = rail.indexOf(row)
            if (hasFocus && i in rail.indices && i != railIndex) showPane(i)
        }

        // Default: Home category is the landing pane (matches stock-settings behaviour).
        selectRail(0)
        // sync the initially focused row (window focus can land before the
        // focus-change callback has a chance to fire)
        window.decorView.post {
            focusRows.forEach { row -> setContentInvert(row, row.isFocused) }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshHome()
        refreshClock()
        refreshMode()
        refreshYouTube()
    }

    /** SELECT on rail category [i]: show its pane, then dive focus into it. */
    private fun selectRail(i: Int) {
        showPane(i)
        val first = firstFocusableIn(panels[i])
        if (first != null) {
            first.requestFocus()
        } else {
            rail[i].requestFocus()
        }
    }

    /** Show pane [i] under the rail; focus stays where it is (no change). */
    private fun showPane(i: Int) {
        railIndex = i
        panels.forEachIndexed { idx, view -> view.visibility = if (idx == i) View.VISIBLE else View.GONE }
        refreshMode()
    }

    /** First focusable child inside a pane (null for static-only panes). */
    private fun firstFocusableIn(container: View): View? {
        if (container is LinearLayout) {
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i)
                if (child.visibility == View.VISIBLE && child.isFocusable) {
                    return child
                }
            }
        }
        return null
    }

    /** Persist the All Apps layout mode and reflect the selected-card state. */
    private fun setMode(mode: String) {
        if (mode != AllAppsMode.MATRIX && mode != AllAppsMode.SINGLE) return
        prefs.edit().putString(AllAppsMode.KEY, mode).apply()
        refreshMode()
    }

    // ------------------------------------------------------------------ state

    private fun refreshHome() {
        val statusRes = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ->
                R.string.settings_home_value_unknown // no RoleManager pre-API-29
            app().services.homeSwitcher.isLaunchBoxHome() -> R.string.settings_home_value_lb
            else -> R.string.settings_home_value_gtv
        }
        statusHome.text = getString(R.string.settings_home_current, getString(statusRes))
    }

    private fun refreshClock() {
        val value = getString(if (DateFormat.is24HourFormat(this)) R.string.settings_clock_value_24h else R.string.settings_clock_value_12h)
        statusClock.text = getString(R.string.settings_clock_status, value)
    }

    private fun refreshMode() {
        val mode = prefs.getString(AllAppsMode.KEY, AllAppsMode.MATRIX)
        tagMatrix.visibility = if (mode == AllAppsMode.MATRIX) View.VISIBLE else View.GONE
        tagSingle.visibility = if (mode == AllAppsMode.SINGLE) View.VISIBLE else View.GONE
        // Keep the selected card visually marked while focused: the selector
        // drawable handles focused/selected natively; just keep the tag honest.
    }

    // ----------------------------------------------------------------- system

    private fun refreshYouTube() {
        val key = prefs.getString("youtube_api_key", "")
        val state = when {
            prefs.getBoolean("youtube_enabled", true) && key.isNullOrBlank()
            -> R.string.settings_state_nokey
            prefs.getBoolean("youtube_enabled", true) -> R.string.settings_state_on
            else -> R.string.settings_state_off
        }
        statusYouTube.text = getString(R.string.settings_youtube_status, getString(state))
    }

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

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) { finish(); return true }
        return super.onKeyDown(keyCode, event)
    }

    private fun app(): LaunchBoxApp = applicationContext as LaunchBoxApp

    /**
     * Leanback-style focus feedback: uniform scale while focused, readable
     * content. [extra] runs last for views that own a side effect on focus —
     * one shared listener, because a View only honors a single
     * OnFocusChangeListener (rail rows use this to preview their pane).
     */
    private fun wireFocusFeedback(views: List<View>, extra: ((View, Boolean) -> Unit)? = null) {
        views.forEach { v ->
            v.scaleX = 1f; v.scaleY = 1f
            v.setOnFocusChangeListener { view, hasFocus ->
                if (!view.isInEditMode) {
                    view.animate()
                        .scaleX(if (hasFocus) 1.04f else 1f)
                        .scaleY(if (hasFocus) 1.04f else 1f)
                        .setDuration(120)
                        .start()
                }
                setContentInvert(view, hasFocus)
                extra?.invoke(view, hasFocus)
            }
        }
    }

    /**
     * Flip a row's icon + labels for its solid-white focus fill (row_focus.xml):
     * focused -> black on white, unfocused -> white/grey as designed.
     *
     * The declarative color state lists (color/lb_row_text.xml, rail_icon_tint.xml)
     * declare the same contract, but on the box the row's focused state does not
     * reach its children's drawables — so the inversion is enforced here, where
     * [hasFocus] is authoritative. "SELECTED" tags keep their white-pill styling.
     */
    private fun setContentInvert(row: View, on: Boolean) {
        val primary = if (on) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        val secondary = if (on) 0xFF000000.toInt() else 0xFF9AA0A6.toInt()
        val primaryTag = R.id.settings_tag_matrix
        val secondaryTag = R.id.settings_tag_single
        val texts = ArrayList<TextView>()
        fun walk(v: View) {
            if (v.id != primaryTag && v.id != secondaryTag) {
                when (v) {
                    is TextView -> texts.add(v)
                    is ImageView -> v.imageTintList = ColorStateList.valueOf(primary)
                }
            }
            if (v is LinearLayout) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(row)
        texts.getOrNull(0)?.setTextColor(primary)
        texts.getOrNull(1)?.setTextColor(secondary)
    }

    companion object {
        const val PREFS = "launchbox"
        const val KEY_HOME_CHOICE = "home_choice"
    }
}

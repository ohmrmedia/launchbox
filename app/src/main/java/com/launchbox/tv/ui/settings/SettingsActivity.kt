package com.launchbox.tv.ui.settings

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import com.launchbox.LaunchBoxApp
import com.launchbox.tv.R
import com.launchbox.tv.data.AppEntry
import com.launchbox.tv.data.youtube.YouTubeConfig
import com.launchbox.tv.ui.AllAppsMode
import com.launchbox.tv.ui.AppUpdate
import com.launchbox.tv.ui.BackgroundStore
import com.launchbox.tv.ui.HomeBackground
import com.launchbox.tv.ui.HomeRows

/**
 * Settings screen — Phase 6 (Google TV two-pane + All Apps inspector).
 *
 * Layout contract (activity_settings.xml):
 *   left rail : 6 focusable category rows (settings_rail_*)
 *   right pane: 6 sections (panel_*), only one visible at a time.
 *   All Apps  : nested app list | inspector (layout + row toggles + per-app).
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences

    private lateinit var rail: List<LinearLayout>
    private lateinit var panels: List<View>
    private var railIndex = 0
    private val bgTiles = ArrayList<View>()

    private lateinit var statusHome: TextView
    private lateinit var statusClock: TextView
    private lateinit var statusYouTube: TextView
    private lateinit var rowModeMatrix: LinearLayout
    private lateinit var rowModeSingle: LinearLayout
    private lateinit var tagMatrix: TextView
    private lateinit var tagSingle: TextView

    private lateinit var appList: LinearLayout
    private lateinit var appDetail: LinearLayout
    private lateinit var appDetailIcon: ImageView
    private lateinit var appDetailName: TextView
    private lateinit var youtubeKey: EditText
    private lateinit var youtubeChannels: EditText

    private var selectedApp: AppEntry? = null
    private val appRows = ArrayList<View>()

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
        appList = findViewById(R.id.settings_app_list)
        appDetail = findViewById(R.id.settings_app_detail)
        appDetailIcon = findViewById(R.id.settings_app_detail_icon)
        appDetailName = findViewById(R.id.settings_app_detail_name)
        youtubeKey = findViewById(R.id.settings_youtube_key)
        youtubeChannels = findViewById(R.id.settings_youtube_channels)

        rail = listOf(
            findViewById(R.id.settings_rail_home),
            findViewById(R.id.settings_rail_apps),
            findViewById(R.id.settings_rail_clock),
            findViewById(R.id.settings_rail_youtube),
            findViewById(R.id.settings_rail_account),
            findViewById(R.id.settings_rail_about)
        )
        panels = listOf(
            findViewById(R.id.panel_home),
            findViewById(R.id.panel_apps),
            findViewById(R.id.panel_clock),
            findViewById(R.id.panel_youtube),
            findViewById(R.id.panel_account),
            findViewById(R.id.panel_about)
        )

        rail.forEachIndexed { i, row -> row.setOnClickListener { selectRail(i) } }

        findViewById<LinearLayout>(R.id.settings_row_make_home).setOnClickListener {
            prefs.edit().putInt(KEY_HOME_CHOICE, 1).commit()
            refreshHome()
            services.homeSwitcher.setHomeToLaunchBox(this)
        }
        findViewById<LinearLayout>(R.id.settings_row_revert).setOnClickListener {
            prefs.edit().putInt(KEY_HOME_CHOICE, 0).commit()
            refreshHome()
            services.homeSwitcher.setHomeToGoogleTv(this)
        }
        HomeBackground.load(this)
        populateBackgroundPicker()
        HomeBackground.refreshCatalog(this) { runOnUiThread { populateBackgroundPicker() } }

        rowModeMatrix.setOnClickListener { setMode(AllAppsMode.MATRIX) }
        rowModeSingle.setOnClickListener { setMode(AllAppsMode.SINGLE) }

        wireToggle(R.id.settings_row_show_favorites, R.id.settings_check_favorites, HomeRows.KEY_FAVORITES, false)
        wireToggle(R.id.settings_row_show_continue, R.id.settings_check_continue, HomeRows.KEY_CONTINUE, true)
        wireToggle(R.id.settings_row_show_youtube, R.id.settings_check_youtube, HomeRows.KEY_YOUTUBE, true)

        findViewById<LinearLayout>(R.id.settings_row_app_favorite).setOnClickListener { toggleAppFlag { pkg ->
            services.appSettings.setFavorite(pkg, !services.appSettings.isFavorite(pkg))
        } }
        findViewById<LinearLayout>(R.id.settings_row_app_hide).setOnClickListener { toggleAppFlag { pkg ->
            services.appSettings.setHidden(pkg, !services.appSettings.isHidden(pkg))
        } }
        findViewById<LinearLayout>(R.id.settings_row_app_continue).setOnClickListener { toggleAppFlag { pkg ->
            services.appSettings.setContinueEnabled(pkg, !services.appSettings.isContinueEnabled(pkg))
        } }
        findViewById<LinearLayout>(R.id.settings_row_app_delete).setOnClickListener {
            val pkg = selectedApp?.packageName ?: return@setOnClickListener
            services.appSettings.uninstall(this, pkg)
        }

        val openSystem = View.OnClickListener { openSystemSettings() }
        findViewById<LinearLayout>(R.id.settings_row_clock_system).setOnClickListener(openSystem)
        findViewById<LinearLayout>(R.id.settings_row_system).setOnClickListener(openSystem)

        findViewById<LinearLayout>(R.id.settings_row_youtube_save).setOnClickListener { saveYouTube() }
        findViewById<LinearLayout>(R.id.settings_row_account_google).setOnClickListener { openGoogleAccount() }
        findViewById<LinearLayout>(R.id.settings_row_account_play).setOnClickListener {
            services.intentResolver.openPlayStore()
        }
        findViewById<LinearLayout>(R.id.settings_row_account_gtv).setOnClickListener {
            services.intentResolver.openGoogleTv()
        }
        findViewById<LinearLayout>(R.id.settings_row_update).setOnClickListener { checkForUpdate() }

        val contentRows = listOf(
            findViewById<View>(R.id.settings_row_make_home),
            findViewById<View>(R.id.settings_row_revert),
            rowModeMatrix,
            rowModeSingle,
            findViewById<View>(R.id.settings_row_show_favorites),
            findViewById<View>(R.id.settings_row_show_continue),
            findViewById<View>(R.id.settings_row_show_youtube),
            findViewById<View>(R.id.settings_row_app_favorite),
            findViewById<View>(R.id.settings_row_app_hide),
            findViewById<View>(R.id.settings_row_app_delete),
            findViewById<View>(R.id.settings_row_app_continue),
            findViewById<View>(R.id.settings_row_clock_system),
            findViewById<View>(R.id.settings_row_youtube_save),
            findViewById<View>(R.id.settings_row_account_google),
            findViewById<View>(R.id.settings_row_account_play),
            findViewById<View>(R.id.settings_row_account_gtv),
            findViewById<View>(R.id.settings_row_update),
            findViewById<View>(R.id.settings_row_system),
            youtubeKey,
            youtubeChannels
        )
        val focusRows = rail.toList() + contentRows
        wireFocusFeedback(focusRows) { row, hasFocus ->
            val i = rail.indexOf(row)
            if (hasFocus && i in rail.indices && i != railIndex) showPane(i)
        }

        wireNextFocus()
        populateAppList()
        selectRail(0)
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
        refreshRowToggles()
        refreshBackgroundPicker()
        refreshAbout()
        populateAppList()
        selectedApp?.let { bindAppDetail(it) }
    }

    private fun selectRail(i: Int) {
        showPane(i)
        val first = firstFocusableIn(panels[i])
        if (first != null) first.requestFocus() else rail[i].requestFocus()
    }

    private fun showPane(i: Int) {
        railIndex = i
        panels.forEachIndexed { idx, view -> view.visibility = if (idx == i) View.VISIBLE else View.GONE }
        refreshMode()
        refreshRowToggles()
    }

    private fun firstFocusableIn(container: View): View? {
        if (container.visibility != View.VISIBLE) return null
        if (container.isFocusable && container.isShown) return container
        if (container is android.view.ViewGroup) {
            for (i in 0 until container.childCount) {
                val found = firstFocusableIn(container.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun setMode(mode: String) {
        if (mode != AllAppsMode.MATRIX && mode != AllAppsMode.SINGLE) return
        prefs.edit().putString(AllAppsMode.KEY, mode).apply()
        refreshMode()
    }

    private fun populateAppList() {
        val keepPkg = selectedApp?.packageName
        appList.removeAllViews()
        appRows.clear()
        val apps = try {
            app().services.apps.loadAppsForSettings()
        } catch (e: Exception) {
            emptyList()
        }
        val pad = resources.getDimensionPixelSize(R.dimen.card_pad)
        val iconPx = resources.getDimensionPixelSize(R.dimen.st_app_icon)
        val gap = resources.getDimensionPixelSize(R.dimen.st_option_icon_gap)
        val rowH = resources.getDimensionPixelSize(R.dimen.st_rail_row_h)
        for (app in apps) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.id = View.generateViewId()
            row.isFocusable = true
            row.isClickable = true
            row.setBackgroundResource(R.drawable.settings_option_selector)
            row.setPadding(pad, 0, pad, 0)
            row.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, rowH
            ).apply { bottomMargin = resources.getDimensionPixelSize(R.dimen.st_rail_row_gap) }

            val icon = ImageView(this)
            icon.layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
            (app.iconDrawableOrUrl as? BitmapDrawable)?.let { icon.setImageDrawable(it) }

            val label = TextView(this)
            label.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = gap
            }
            val hidden = app().services.appSettings.isHidden(app.packageName)
            label.text = if (hidden) "${app.displayName}  (${getString(R.string.settings_app_hidden_tag)})" else app.displayName
            label.setTextColor(0xFFFFFFFF.toInt())
            label.textSize = 16f
            label.maxLines = 1

            row.id = View.generateViewId()
            row.addView(icon)
            row.addView(label)
            row.setOnClickListener { bindAppDetail(app); row.requestFocus() }
            row.setOnFocusChangeListener { _, has ->
                row.setBackgroundResource(R.drawable.settings_option_selector)
                label.setTextColor(if (has) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
                if (has) bindAppDetail(app)
            }
            appList.addView(row)
            appRows.add(row)
            if (keepPkg != null && app.packageName == keepPkg) bindAppDetail(app)
        }
        wireNextFocus()
    }

    private fun bindAppDetail(app: AppEntry) {
        selectedApp = app
        appDetail.visibility = View.VISIBLE
        appDetailName.text = app.displayName
        (app.iconDrawableOrUrl as? BitmapDrawable)?.let { appDetailIcon.setImageDrawable(it) }
            ?: appDetailIcon.setImageDrawable(null)
        val s = app().services.appSettings
        setCheck(R.id.settings_check_app_favorite, s.isFavorite(app.packageName))
        setCheck(R.id.settings_check_app_hide, s.isHidden(app.packageName))
        setCheck(R.id.settings_check_app_continue, s.isContinueEnabled(app.packageName))
        val canDel = s.canUninstall(app.packageName)
        val del = findViewById<LinearLayout>(R.id.settings_row_app_delete)
        val sub = findViewById<TextView>(R.id.settings_app_delete_sub)
        del.isEnabled = canDel
        del.alpha = if (canDel) 1f else 0.45f
        sub.visibility = if (canDel) View.GONE else View.VISIBLE
        sub.setText(R.string.settings_app_delete_system)
        wireNextFocus()
    }

    private fun toggleAppFlag(block: (String) -> Unit) {
        val app = selectedApp ?: return
        block(app.packageName)
        bindAppDetail(app)
        populateAppList()
    }

    private fun wireToggle(rowId: Int, checkId: Int, key: String, defaultOn: Boolean) {
        findViewById<View>(rowId).setOnClickListener {
            val on = !prefs.getBoolean(key, defaultOn)
            prefs.edit().putBoolean(key, on).apply()
            setCheck(checkId, on)
        }
    }

    private fun refreshRowToggles() {
        setCheck(R.id.settings_check_favorites, HomeRows.showFavorites(prefs))
        setCheck(R.id.settings_check_continue, HomeRows.showContinue(prefs))
        setCheck(R.id.settings_check_youtube, HomeRows.showYouTube(prefs))
    }

    private fun setCheck(id: Int, on: Boolean) {
        val v = findViewById<TextView>(id)
        v.setText(if (on) R.string.settings_check_on else R.string.settings_check_off)
        v.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFF9AA0A6.toInt())
    }

    private fun refreshHome() {
        val chosen = if (prefs.getInt(KEY_HOME_CHOICE, 0) == 1) {
            R.string.settings_home_value_lb
        } else {
            R.string.settings_home_value_gtv
        }
        statusHome.text = getString(R.string.settings_home_current, getString(chosen))
    }

    private fun populateBackgroundPicker() {
        val imageRow = findViewById<LinearLayout>(R.id.settings_bg_image_row)
        val videoRow = findViewById<LinearLayout>(R.id.settings_bg_video_row)
        imageRow.removeAllViews()
        videoRow.removeAllViews()
        bgTiles.clear()
        imageRow.addView(makeBgTile(null))
        HomeBackground.images.forEach { imageRow.addView(makeBgTile(it)) }
        HomeBackground.videos.forEach { videoRow.addView(makeBgTile(it)) }
        refreshBackgroundPicker()
        if (bgTiles.isNotEmpty()) {
            findViewById<View>(R.id.settings_row_revert).nextFocusDownId = bgTiles[0].id
            bgTiles[0].nextFocusUpId = R.id.settings_row_revert
        }
        val imageCount = 1 + HomeBackground.images.size
        val imageTiles = bgTiles.take(imageCount)
        val videoTiles = bgTiles.drop(imageCount)
        if (imageTiles.isNotEmpty() && videoTiles.isNotEmpty()) {
            imageTiles.forEach { it.nextFocusDownId = videoTiles[0].id }
            videoTiles.forEach { it.nextFocusUpId = imageTiles.last().id }
        }
    }

    private fun makeBgTile(item: HomeBackground.Item?): View {
        val pad = resources.getDimensionPixelSize(R.dimen.caption_gap)
        val gap = resources.getDimensionPixelSize(R.dimen.st_bg_thumb_gap)
        val tw = resources.getDimensionPixelSize(R.dimen.st_bg_thumb_w)
        val th = resources.getDimensionPixelSize(R.dimen.st_bg_thumb_h)
        val card = LinearLayout(this)
        card.id = View.generateViewId()
        card.orientation = LinearLayout.VERTICAL
        card.isClickable = true
        card.isFocusable = true
        card.background = getDrawable(R.drawable.settings_bg_thumb_selector)
        card.setPadding(pad, pad, pad, pad)
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        if (item == null) {
            img.setImageResource(R.drawable.settings_bg_none)
        } else {
            var loaded = false
            if (item.thumbPath.isNotBlank()) {
                try {
                    assets.open(item.thumbPath).use { img.setImageBitmap(BitmapFactory.decodeStream(it)) }
                    loaded = true
                } catch (_: Exception) { }
            }
            if (!loaded) {
                img.setImageResource(R.drawable.settings_bg_none)
                Thread(
                    {
                        val f = BackgroundStore.ensureThumb(this, item) ?: return@Thread
                        val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return@Thread
                        runOnUiThread { img.setImageBitmap(bmp) }
                    },
                    "launchbox-bg-thumb"
                ).start()
            }
        }
        card.addView(img, LinearLayout.LayoutParams(tw, th))
        val label = TextView(this)
        label.text = item?.label ?: getString(R.string.settings_bg_none)
        label.setTextColor(0xE6FFFFFF.toInt())
        label.textSize = 13f
        label.maxLines = 1
        label.gravity = Gravity.CENTER
        val llp = LinearLayout.LayoutParams(tw, ViewGroup.LayoutParams.WRAP_CONTENT)
        llp.topMargin = pad
        card.addView(label, llp)
        val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        clp.marginEnd = gap
        card.layoutParams = clp
        card.tag = item
        card.setOnClickListener {
            if (item == null) {
                HomeBackground.set(prefs, null)
                refreshBackgroundPicker()
                return@setOnClickListener
            }
            val bundled = BackgroundStore.bundledPath(this, item) != null
            if (BackgroundStore.isCached(this, item) || bundled) {
                if (bundled && !BackgroundStore.isCached(this, item)) {
                    Thread(
                        {
                            val ok = BackgroundStore.ensure(this, item)
                            runOnUiThread {
                                if (ok) {
                                    HomeBackground.set(prefs, item)
                                    refreshBackgroundPicker()
                                    Toast.makeText(this, R.string.settings_bg_ready, Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(this, R.string.settings_bg_failed, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        "launchbox-bg-unpack"
                    ).start()
                } else {
                    HomeBackground.set(prefs, item)
                    refreshBackgroundPicker()
                }
                return@setOnClickListener
            }
            Toast.makeText(this, getString(R.string.settings_bg_downloading, item.label), Toast.LENGTH_SHORT).show()
            Thread(
                {
                    val ok = BackgroundStore.ensure(this, item)
                    runOnUiThread {
                        if (ok) {
                            HomeBackground.set(prefs, item)
                            refreshBackgroundPicker()
                            Toast.makeText(this, R.string.settings_bg_ready, Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, R.string.settings_bg_failed, Toast.LENGTH_LONG).show()
                        }
                    }
                },
                "launchbox-bg-dl"
            ).start()
        }
        card.setOnFocusChangeListener { v, has ->
            v.animate().scaleX(if (has) 1.06f else 1f).scaleY(if (has) 1.06f else 1f).setDuration(120).start()
        }
        bgTiles.add(card)
        return card
    }

    private fun refreshBackgroundPicker() {
        val sel = HomeBackground.selected(prefs)
        bgTiles.forEach { tile ->
            tile.isSelected = tile.tag == sel
        }
    }

    private fun refreshClock() {
        val value = getString(if (DateFormat.is24HourFormat(this)) R.string.settings_clock_value_24h else R.string.settings_clock_value_12h)
        statusClock.text = getString(R.string.settings_clock_status, value)
    }

    private fun refreshMode() {
        val mode = prefs.getString(AllAppsMode.KEY, AllAppsMode.MATRIX)
        tagMatrix.visibility = if (mode == AllAppsMode.MATRIX) View.VISIBLE else View.GONE
        tagSingle.visibility = if (mode == AllAppsMode.SINGLE) View.VISIBLE else View.GONE
    }

    private fun refreshYouTube() {
        val has = YouTubeConfig.hasKey(this)
        val state = when {
            !has -> R.string.settings_state_nokey
            HomeRows.showYouTube(prefs) -> R.string.settings_state_on
            else -> R.string.settings_state_off
        }
        statusYouTube.text = getString(R.string.settings_youtube_status, getString(state))
        if (!youtubeKey.hasFocus()) {
            val key = YouTubeConfig.apiKey(this)
            youtubeKey.setText(if (key == YouTubeConfig.BUILTIN_API_KEY) "" else key)
        }
        if (!youtubeChannels.hasFocus()) {
            youtubeChannels.setText(YouTubeConfig.channelsCsv(this))
        }
    }

    private fun saveYouTube() {
        YouTubeConfig.setApiKey(this, youtubeKey.text?.toString().orEmpty())
        YouTubeConfig.setChannels(this, youtubeChannels.text?.toString().orEmpty())
        refreshYouTube()
        Toast.makeText(this, R.string.settings_youtube_saved, Toast.LENGTH_SHORT).show()
    }

    private fun refreshAbout() {
        findViewById<TextView>(R.id.settings_row_about).text = getString(
            R.string.settings_about,
            AppUpdate.installedName(this),
            AppUpdate.installedCode(this)
        )
    }

    private fun checkForUpdate() {
        Toast.makeText(this, R.string.settings_update_checking, Toast.LENGTH_SHORT).show()
        Thread(
            {
                val remote = AppUpdate.query(this)
                val here = AppUpdate.installedCode(this)
                runOnUiThread {
                    when {
                        remote == null ->
                            Toast.makeText(this, R.string.settings_update_failed, Toast.LENGTH_LONG).show()
                        remote.versionCode <= here ->
                            Toast.makeText(
                                this,
                                getString(R.string.settings_update_none, here),
                                Toast.LENGTH_SHORT
                            ).show()
                        else -> {
                            Toast.makeText(
                                this,
                                getString(R.string.settings_update_available, remote.versionCode),
                                Toast.LENGTH_SHORT
                            ).show()
                            Thread(
                                {
                                    val apk = AppUpdate.downloadApk(this, remote)
                                    runOnUiThread {
                                        if (apk == null) {
                                            Toast.makeText(this, R.string.settings_update_failed, Toast.LENGTH_LONG).show()
                                        } else if (!AppUpdate.install(this, apk)) {
                                            Toast.makeText(this, R.string.settings_update_install_perm, Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(this, R.string.settings_update_install, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                "launchbox-apk-dl"
                            ).start()
                        }
                    }
                }
            },
            "launchbox-apk-query"
        ).start()
    }

    private fun wireNextFocus() {
        val appsRail = findViewById<View>(R.id.settings_rail_apps)
        appRows.forEach { it.nextFocusLeftId = R.id.settings_rail_apps }
        if (appRows.isNotEmpty()) {
            appsRail.nextFocusRightId = appRows[0].id
            appRows[0].nextFocusRightId = R.id.settings_row_mode_matrix
        }
        rowModeMatrix.nextFocusLeftId = if (appRows.isNotEmpty()) appRows[0].id else R.id.settings_rail_apps
        rowModeSingle.nextFocusLeftId = rowModeMatrix.nextFocusLeftId
        findViewById<View>(R.id.settings_row_show_favorites).nextFocusLeftId = rowModeMatrix.nextFocusLeftId
        findViewById<View>(R.id.settings_row_make_home).nextFocusLeftId = R.id.settings_rail_home
        findViewById<View>(R.id.settings_row_revert).nextFocusLeftId = R.id.settings_rail_home
        bgTiles.forEach { it.nextFocusLeftId = R.id.settings_rail_home }
        findViewById<View>(R.id.settings_row_clock_system).nextFocusLeftId = R.id.settings_rail_clock
        findViewById<View>(R.id.settings_youtube_key).nextFocusLeftId = R.id.settings_rail_youtube
        findViewById<View>(R.id.settings_row_account_google).nextFocusLeftId = R.id.settings_rail_account
        findViewById<View>(R.id.settings_row_account_play).nextFocusLeftId = R.id.settings_rail_account
        findViewById<View>(R.id.settings_row_account_gtv).nextFocusLeftId = R.id.settings_rail_account
        findViewById<View>(R.id.settings_row_update).nextFocusLeftId = R.id.settings_rail_about
        findViewById<View>(R.id.settings_row_system).nextFocusLeftId = R.id.settings_rail_about
        rail[0].nextFocusRightId = R.id.settings_row_make_home
        rail[2].nextFocusRightId = R.id.settings_row_clock_system
        rail[3].nextFocusRightId = R.id.settings_youtube_key
        rail[4].nextFocusRightId = R.id.settings_row_account_google
        rail[5].nextFocusRightId = R.id.settings_row_update
    }

    private fun openGoogleAccount() {
        val candidates = listOf(
            Intent(Settings.ACTION_SYNC_SETTINGS),
            Intent(Settings.ACTION_ADD_ACCOUNT),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (i in candidates) {
            if (packageManager.resolveActivity(i, 0) != null) {
                startActivity(i)
                return
            }
        }
        Toast.makeText(this, R.string.toast_account_unavailable, Toast.LENGTH_SHORT).show()
    }

    private fun openSystemSettings() {
        val pm = packageManager
        val knownPkgs = listOf(
            "com.android.tv.settings",
            "com.google.android.tv.settings"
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

    override fun onSearchRequested(): Boolean = true

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) { finish(); return true }
        return super.onKeyDown(keyCode, event)
    }

    private fun app(): LaunchBoxApp = applicationContext as LaunchBoxApp

    private fun wireFocusFeedback(views: List<View>, extra: ((View, Boolean) -> Unit)? = null) {
        views.forEach { v ->
            v.scaleX = 1f; v.scaleY = 1f
            val existing = v.onFocusChangeListener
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
                existing?.onFocusChange(view, hasFocus)
            }
        }
    }

    private fun setContentInvert(row: View, on: Boolean) {
        val primary = if (on) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        val secondary = if (on) 0xFF000000.toInt() else 0xFF9AA0A6.toInt()
        val skip = setOf(
            R.id.settings_tag_matrix, R.id.settings_tag_single
        )
        val texts = ArrayList<TextView>()
        fun walk(v: View) {
            if (v.id !in skip) {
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

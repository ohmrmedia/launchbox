package com.launchbox.tv.ui.launcher

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.leanback.widget.Presenter
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.GridLayoutManager
import com.launchbox.LaunchBoxApp
import com.launchbox.brand.BrandFont
import com.launchbox.tv.R
import com.launchbox.tv.data.AppEntry
import com.launchbox.tv.data.ContinueItem
import com.launchbox.tv.data.ContinueWatchingRepository
import com.launchbox.tv.data.YouTubeCard
import com.launchbox.tv.data.YouTubeRepository
import com.launchbox.tv.ui.ThumbnailLoader
import com.launchbox.tv.ui.settings.SettingsActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* ------------------------------------------------------------------ */
/* data shapes passed to the leanback presenters                       */
/* ------------------------------------------------------------------ */

private class RibbonItem(
    val label: String,
    val icon: BitmapDrawable?,
    val alpha: Float,
    val onClick: (() -> Unit)?
)

private class ContinueCard(
    val item: ContinueItem,
    val color1: Int,
    val color2: Int,
    val onClick: () -> Unit,
    /** Phase-4: d-pad "×" dismissal; the closure receives itself so the
     *  activity can remove exactly this card from the row adapter. */
    val onDismiss: (ContinueCard) -> Unit
)

/** Fixed two-stop diagonal palette for Continue cards (Phase 2; Phase 3 = real thumbnails). */
private val CONT_PALETTE = arrayOf(
    intArrayOf(0xFF1E88E5.toInt(), 0xFF0D47A1.toInt()),
    intArrayOf(0xFF8E24AA.toInt(), 0xFF4A148C.toInt()),
    intArrayOf(0xFFE65100.toInt(), 0xFFBF360C.toInt()),
    intArrayOf(0xFF00695C.toInt(), 0xFF003D33.toInt()),
    intArrayOf(0xFFC2185B.toInt(), 0xFF7B1039.toInt()),
)

/* ------------------------------------------------------------------ */
/* presenters (leanback 1.1.0-rc02, concrete HorizontalGridView rows)  */
/* ------------------------------------------------------------------ */

private class RibbonPresenter(
    private val itemW: Int,
    private val itemH: Int,
    private val iconPx: Int,
    private val labelSp: Float
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val ctx = parent.context
        val density = ctx.resources.displayMetrics.density
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.isFocusable = true
        root.isClickable = true

        val icon = ImageView(ctx).apply {
            // Deterministic rounded corners on the icon itself (works for any
            // drawable type; no bitmap manipulation that can silently fail).
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, iconPx / 5f)
                }
            }
        }
        root.addView(icon, LinearLayout.LayoutParams(iconPx, iconPx))

        val label = TextView(ctx)
        label.typeface = BrandFont.regular(ctx)
        label.textSize = labelSp
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.gravity = Gravity.CENTER
        label.setTextColor(0xE6FFFFFF.toInt())
        val labelLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        labelLp.topMargin = ctx.resources.getDimensionPixelSize(R.dimen.icon_label_gap)
        root.addView(label, labelLp)

        root.layoutParams = (parent as? RecyclerView)?.layoutManager
            ?.generateLayoutParams(RecyclerView.LayoutParams(itemW, itemH))
            ?: RecyclerView.LayoutParams(itemW, itemH)
        return ViewHolder(root)
    }

    override fun onBindViewHolder(holder: ViewHolder, item: Any) {
        val it = item as RibbonItem
        val root = holder.view as ViewGroup
        val icon = root.getChildAt(0) as ImageView
        val label = root.getChildAt(1) as TextView
        icon.setImageDrawable(it.icon)
        label.text = it.label
        root.alpha = it.alpha
        if (it.onClick != null) {
            val action = it.onClick
            root.isClickable = true
            root.setOnClickListener { action() }
        } else {
            root.isClickable = false
            root.setOnClickListener(null)
        }
    }

    override fun onUnbindViewHolder(holder: ViewHolder) {
        holder.view.setOnClickListener(null)
        holder.view.alpha = 1f
    }
}

private class AppPresenter(
    private val itemW: Int,
    private val itemH: Int,
    private val iconPx: Int,
    private val launch: (AppEntry) -> Unit
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val ctx = parent.context
        val density = ctx.resources.displayMetrics.density
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.isFocusable = true
        root.isClickable = true

        val icon = ImageView(ctx).apply {
            // Deterministic rounded corners on the icon itself (works for any
            // drawable type; no bitmap manipulation that can silently fail).
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, iconPx / 5f)
                }
            }
        }
        root.addView(icon, LinearLayout.LayoutParams(iconPx, iconPx))

        val label = TextView(ctx)
        label.typeface = BrandFont.regular(ctx)
        label.textSize = 18f // spec: 18sp names
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.gravity = Gravity.CENTER
        label.setTextColor(0xE6FFFFFF.toInt())
        val labelLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        labelLp.topMargin = ctx.resources.getDimensionPixelSize(R.dimen.icon_label_gap)
        root.addView(label, labelLp)

        root.layoutParams = (parent as? RecyclerView)?.layoutManager
            ?.generateLayoutParams(RecyclerView.LayoutParams(itemW, itemH))
            ?: RecyclerView.LayoutParams(itemW, itemH)
        return ViewHolder(root)
    }

    override fun onBindViewHolder(holder: ViewHolder, item: Any) {
        val app = item as AppEntry
        val root = holder.view as ViewGroup
        val icon = root.getChildAt(0) as ImageView
        val label = root.getChildAt(1) as TextView
        val source = app.iconDrawableOrUrl as? BitmapDrawable
        icon.setImageDrawable(if (source != null) {
            roundedIcon(source, iconPx / 5, holder.view.context.resources)
        } else {
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF5F6368.toInt(), 0xFF000000.toInt()))
                .apply { cornerRadius = iconPx / 6f }
        })
        label.text = app.displayName
        // Phase 3/4: real launch through the services seam (same path as the
        // Continue cards). The closure is built in buildRows() where services
        // are reachable; a blank launch target falls back to a toast there.
        root.setOnClickListener { launch(app) }
    }

    override fun onUnbindViewHolder(holder: ViewHolder) {
        holder.view.setOnClickListener(null)
    }
}

private class ContinuePresenter(
    private val itemW: Int,
    private val itemH: Int,
    private val radiusPx: Int,
    private val ringPx: Int
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val ctx = parent.context
        val density = ctx.resources.displayMetrics.density
        val root = FrameLayout(ctx)
        root.isFocusable = true
        root.isClickable = true

        val info = LinearLayout(ctx)
        info.orientation = LinearLayout.VERTICAL
        val pad = ctx.resources.getDimensionPixelSize(R.dimen.card_pad)
        info.setPadding(pad, pad, pad, pad)

        val title = TextView(ctx)
        title.typeface = BrandFont.regular(ctx)
        title.textSize = 20f   // spec: title 20sp
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.setTextColor(0xFFFFFFFF.toInt())

        val sub = TextView(ctx)
        sub.typeface = BrandFont.regular(ctx)
        sub.textSize = 16f     // spec: subtitle 16sp, 60% white
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        sub.setTextColor(0x99FFFFFF.toInt())

        val src = TextView(ctx)
        src.typeface = BrandFont.regular(ctx)
        src.textSize = 14f     // spec: source caption 14sp, 50% white
        src.maxLines = 1
        src.ellipsize = TextUtils.TruncateAt.END
        src.setTextColor(0x80FFFFFF.toInt())

        info.addView(title)
        info.addView(sub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.resources.getDimensionPixelSize(R.dimen.caption_gap) })
        info.addView(src, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.resources.getDimensionPixelSize(R.dimen.caption_gap) })

        root.addView(info, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        // Phase-4: "×" dismissal affordance (top-right, revealed on focus).
        // D-pad convention: with the card focused, press UP to remove it from
        // the row (UP is consumed by the card for this action). The chip is
        // display-only (not focusable) so focus still hops between cards and
        // rows in every other direction.
        val chip = TextView(ctx)
        chip.typeface = BrandFont.regular(ctx)
        chip.text = "×"
        chip.textSize = 22f
        chip.setTextColor(0xCCFFFFFF.toInt())
        chip.isFocusable = false
        chip.isClickable = false
        chip.alpha = 0f
        val chipLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = ctx.resources.getDimensionPixelSize(R.dimen.chip_pad_top)
            rightMargin = ctx.resources.getDimensionPixelSize(R.dimen.chip_pad_end)
        }
        root.addView(chip, chipLp)

        root.layoutParams = (parent as? RecyclerView)?.layoutManager
            ?.generateLayoutParams(RecyclerView.LayoutParams(itemW, itemH))
            ?: RecyclerView.LayoutParams(itemW, itemH)
        root.setOnFocusChangeListener { v, has -> applyFocus(v, has) }
        return ViewHolder(root)
    }

    override fun onBindViewHolder(holder: ViewHolder, item: Any) {
        val card = item as ContinueCard
        val root = holder.view as FrameLayout
        root.tag = intArrayOf(card.color1, card.color2)
        val info = root.getChildAt(0) as LinearLayout
        (info.getChildAt(0) as TextView).text = card.item.title
        (info.getChildAt(1) as TextView).text = card.item.subtitle
        val resume = card.item.resumeLabel
        (info.getChildAt(2) as TextView).text =
            if (resume != null) card.item.sourceApp + " • " + resume else card.item.sourceApp
        applyFocus(root, false)
        // Phase 3: card onClick carries the real launch (closure built in the
        // activity scope, where the services seam is reachable).
        root.setOnClickListener { card.onClick() }
        // Phase-4: d-pad "×" dismissal — UP on a focused card removes it.
        root.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN) {
                card.onDismiss(card)
                true
            } else {
                false
            }
        }
    }

    private fun applyFocus(v: View, focused: Boolean) {
        val colors = v.tag as? IntArray ?: return
        val g = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(colors[0], colors[1]))
        g.cornerRadius = radiusPx.toFloat()
        if (focused) g.setStroke(ringPx, 0xFFFFFFFF.toInt()) // 2dp white ring on focus
        v.background = g
        ((v as ViewGroup).getChildAt(1) as? View)?.let { it.alpha = if (focused) 1f else 0f }
        v.animate()
            .scaleX(if (focused) 1.03f else 1f)
            .scaleY(if (focused) 1.03f else 1f)
            .setDuration(120L)
            .start()
    }

    override fun onUnbindViewHolder(holder: ViewHolder) {
        holder.view.animate().cancel()
        holder.view.setOnClickListener(null)
        holder.view.setOnFocusChangeListener(null)
        holder.view.setOnKeyListener(null)
        holder.view.background = null
        holder.view.tag = null
        ((holder.view as ViewGroup).getChildAt(1) as? View)?.alpha = 0f
    }
}

private class YouTubeCardItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String?,
    val onClick: () -> Unit
)

private class YouTubePresenter(
    private val itemW: Int,
    private val itemH: Int,
    private val radiusPx: Int,
    private val ringPx: Int,
    private val thumbs: ThumbnailLoader
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val ctx = parent.context
        val density = ctx.resources.displayMetrics.density
        val root = FrameLayout(ctx)
        root.isFocusable = true
        root.isClickable = true

        // 16:9 thumbnail fills the card; slate gradient shows while it loads.
        val thumb = ImageView(ctx)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF5F6368.toInt(), 0xFF000000.toInt())
        )
        root.addView(
            thumb,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Bottom scrim + title/channel (same shape as the Continue cards).
        val info = LinearLayout(ctx)
        info.orientation = LinearLayout.VERTICAL
        val pad = ctx.resources.getDimensionPixelSize(R.dimen.card_pad_compact)
        info.setPadding(pad, pad, pad, pad)
        info.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xCC000000.toInt(), 0x00000000.toInt())
        )

        val title = TextView(ctx)
        title.typeface = BrandFont.regular(ctx)
        title.textSize = 17f
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.setTextColor(0xFFFFFFFF.toInt())

        val channel = TextView(ctx)
        channel.typeface = BrandFont.regular(ctx)
        channel.textSize = 14f
        channel.maxLines = 1
        channel.ellipsize = TextUtils.TruncateAt.END
        channel.setTextColor(0x99FFFFFF.toInt())

        info.addView(title)
        info.addView(
            channel,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ctx.resources.getDimensionPixelSize(R.dimen.caption_gap) }
        )
        root.addView(
            info,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )

        // Focus ring above the thumbnail (drawn last, non-interactive).
        val ring = View(ctx)
        root.addView(
            ring,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        root.setOnFocusChangeListener { _, has -> applyFocus(root, has) }
        root.layoutParams = (parent as? RecyclerView)?.layoutManager
            ?.generateLayoutParams(RecyclerView.LayoutParams(itemW, itemH))
            ?: RecyclerView.LayoutParams(itemW, itemH)
        return ViewHolder(root)
    }

    override fun onBindViewHolder(holder: ViewHolder, item: Any) {
        val card = item as YouTubeCardItem
        val root = holder.view as FrameLayout
        val thumb = root.getChildAt(0) as ImageView
        val info = root.getChildAt(1) as LinearLayout
        (info.getChildAt(0) as TextView).text = card.title
        (info.getChildAt(1) as TextView).text = card.channel
        root.alpha = 1f
        root.setOnClickListener { card.onClick() }
        // Remote thumbnail through the project's hand-rolled loader (async, cached).
        thumbs.load(card.thumbnailUrl, thumb)
        applyFocus(root, false)
    }

    private fun applyFocus(root: FrameLayout, focused: Boolean) {
        val ring = root.getChildAt(3) as View
        val g = GradientDrawable()
        g.setColor(0x00000000) // transparent fill; only the focus stroke is painted
        g.cornerRadius = radiusPx.toFloat()
        if (focused) g.setStroke(ringPx, 0xFFFFFFFF.toInt()) // 2dp white ring on focus
        ring.background = g
        root.animate()
            .scaleX(if (focused) 1.03f else 1f)
            .scaleY(if (focused) 1.03f else 1f)
            .setDuration(120L)
            .start()
    }

    override fun onUnbindViewHolder(holder: ViewHolder) {
        val root = holder.view as FrameLayout
        (root.getChildAt(0) as? ImageView)?.let { thumbs.cancel(it) } // drop pending callbacks
        root.animate().cancel()
        root.setOnClickListener(null)
        root.setOnFocusChangeListener(null)
        root.getChildAt(3).background = null
    }
}

/** Rounds a [BitmapDrawable] to a radius; falls back to the source drawable on failure. */
private fun roundedIcon(src: BitmapDrawable, radiusPx: Int, res: android.content.res.Resources): Drawable = try {
    val bmp = src.bitmap
    val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawRoundRect(
        RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()),
        radiusPx.toFloat(), radiusPx.toFloat(), paint
    )
    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    canvas.drawBitmap(bmp, 0f, 0f, Paint())
    BitmapDrawable(res, out)
} catch (e: Exception) {
    Log.w("LaunchBox", "roundedIcon bitmap path failed; outline clip still rounds", e)
    src
}

/* ------------------------------------------------------------------ */
/* the activity                                                        */
/* ------------------------------------------------------------------ */

/**
 * Phase-2 single-activity TV launcher (AppCompat, NO fragments).
 *
 * Wires the EXISTING [activity_launcher][R.layout.activity_launcher] view IDs:
 * splash → strip (Gemini / user menu / 24h clock) → home banner →
 * leanback rows (Favorites ribbon + fixed Play Store & Settings tiles,
 * Continue cards, YouTube recently-uploaded ribbon, A→Z app grid) →
 * first-run onboarding modal.
 *
 * Services come from the SINGLE [LaunchBoxApp.services] seam (real Phase-3
 * implementations); the UI touches only these seams, never
 * PackageManager/SharedPreferences/network directly.
 */
class LauncherActivity : AppCompatActivity() {

    private val app get() = application as LaunchBoxApp
    private val services get() = app.services
    private val prefs: SharedPreferences
        get() = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

    private val dp: (Float) -> Int = { (it * resources.displayMetrics.density).toInt() }
    private val dim: (Int) -> Int = { resources.getDimensionPixelSize(it) }

    private lateinit var splash: View
    private lateinit var mainRoot: LinearLayout
    private lateinit var clockText: TextView
    private lateinit var homeBanner: View
    private lateinit var modalOverlay: View
    private lateinit var modalYes: View
    private lateinit var modalNo: View
    private lateinit var favRow: GridRow
    private lateinit var contRow: GridRow
    private lateinit var contHeader: View
    private lateinit var appRow: GridRow

    // Shared hand-rolled image loader for the YouTube ribbon (no Glide/Coil).
    private val thumbLoader = ThumbnailLoader()

    private var userMenu: LinearLayout? = null
    private var splashRevealed = false

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            clockHandler.postDelayed(this, CLOCK_INTERVAL_MS)
        }
    }
    private val splashHandler = Handler(Looper.getMainLooper())

    /* ------------------------------ lifecycle ----------------------- */

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_launcher)

        splash = findViewById(R.id.splash)
        mainRoot = findViewById(R.id.main_column)
        clockText = findViewById(R.id.clock)
        homeBanner = findViewById(R.id.home_banner)
        modalOverlay = findViewById(R.id.modal_overlay)
        modalYes = findViewById(R.id.modal_yes)
        modalNo = findViewById(R.id.modal_no)

        findViewById<View>(R.id.btn_gemini).setOnClickListener { services.intentResolver.openGemini() }
        findViewById<View>(R.id.btn_user).setOnClickListener { toggleUserMenu() }
        // top-strip gear: direct entry into Launch Box settings (in-app escape hatch)
        findViewById<View>(R.id.btn_settings).setOnClickListener { openSettings() }
        findViewById<View>(R.id.banner_fix).setOnClickListener { services.homeSwitcher.setHomeToLaunchBox() }
        wireModal()

        buildRows()

        updateClock()
        // cold-start splash: swap after 1.2 s, hard cap 2.5 s
        val reveal = { revealMain() }
        splashHandler.postDelayed(reveal, SPLASH_MS)
        splashHandler.postDelayed(reveal, SPLASH_CAP_MS)
    }

    override fun onResume() {
        super.onResume()
        clockHandler.removeCallbacks(clockTick)
        clockHandler.post(clockTick)
        refreshBanner()
        // Phase-4: usage events change while the app was backgrounded (that's
        // the whole point of the recent-apps source) — re-poll the ribbon.
        refreshContinueRow()
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockTick)
    }

    override fun onDestroy() {
        clockHandler.removeCallbacks(clockTick)
        splashHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN) {
            val menu = userMenu
            if (menu != null) {
                closeUserMenu()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /* ------------------------------ splash -------------------------- */

    private fun revealMain() {
        if (splashRevealed) return
        splashRevealed = true
        splashHandler.removeCallbacksAndMessages(null)
        val willOnboard = !prefs.getBoolean(KEY_ONBOARDING_SHOWN, false)
        // XML default is visibility="gone"; without this the home UI never
        // appears after the splash (alpha-fade on a GONE view is a no-op).
        mainRoot.visibility = View.VISIBLE
        mainRoot.alpha = 0f
        mainRoot.animate().alpha(1f).setDuration(250L).start()
        splash.animate().alpha(0f).setDuration(250L).withEndAction {
            splash.visibility = View.GONE
        }.start()
        if (willOnboard) {
            modalOverlay.visibility = View.VISIBLE
            modalYes.requestFocus()
        } else {
            favRow.grid.post { favRow.grid.getChildAt(0)?.requestFocus() }
        }
    }

    /* ------------------------------ rows ---------------------------- */

    private fun buildRows() {
        val contentFrame = findViewById<FrameLayout>(R.id.content_frame)
        val rows = LinearLayout(this)
        rows.orientation = LinearLayout.VERTICAL
        // TV safe-area breathing room above the first section header and below
        // the last row (dimens: screen_pad_v) — the grid itself spans edge to
        // edge inside content_frame's 48dp horizontal padding.
        val vpad = dim(R.dimen.screen_pad_v)
        rows.setPadding(0, vpad, 0, vpad)

        val allApps = services.apps.loadApps().sortedBy { it.displayName } // A→Z
        val favs = services.favorites.loadFavorites().sortedBy { it.displayName }
        val ribbon = favs.map { fav ->
            RibbonItem(
                label = fav.displayName,
                icon = fav.iconDrawableOrUrl as? BitmapDrawable,
                alpha = 0.72f + (fav.displayName.length % 4) * 0.06f, // deterministic per-name alpha
                // Phase 3: resolve the favorite by name against the installed
                // list, then launch via the services seam; a dead target falls
                // back to the shared toast (same pattern as Continue cards).
                onClick = {
                    val target = allApps.firstOrNull { it.displayName == fav.displayName }
                        ?: AppEntry(fav.packageName, fav.displayName, null, "favorite")
                    val ok = if (target.packageName.isBlank()) {
                        false
                    } else {
                        services.apps.launchSafe(target)
                    }
                    if (!ok) {
                        Toast.makeText(this@LauncherActivity, getString(R.string.toast_open_failed, fav.displayName), Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }.toMutableList()
        ribbon.add(
            RibbonItem(getString(R.string.tile_play_store), null, 1f) {
                services.intentResolver.openPlayStore()
            }
        )
        // Play Store tile: fixed action tile, opened through the services seam (openPlayStore ladder).
        ribbon.add(
            RibbonItem(getString(R.string.tile_settings), null, 1f) { openSettings() }
        )

        val conts = services.continueWatching.loadItems().mapIndexed { i, it -> makeContinueCard(it, i) }

        rows.addView(sectionHeader(R.string.section_favorites))
        favRow = makeGrid(
            ribbon,
            dim(R.dimen.tile_fav_h),
            RibbonPresenter(dim(R.dimen.tile_fav_w) + dim(R.dimen.tile_gutter), dim(R.dimen.tile_fav_h), dim(R.dimen.tile_fav_icon), 18f)
        )
        rows.addView(favRow.grid)

        // Phase-4: header + row hidden when the ribbon has no items (empty
        // new box after grants, or a fully dismissed setup card). A seed card
        // keeps the ItemBridgeAdapter's ContinueCard→presenter binding (same
        // trick as the YouTube row) so re-polls can fill the row later.
        contHeader = sectionHeader(R.string.section_continue)
        val contSeed = if (conts.isEmpty()) {
            listOf(
                ContinueCard(
                    ContinueItem("", "", "", null, null, null),
                    0xFF5F6368.toInt(), 0xFF000000.toInt(),
                    {}, {}
                )
            )
        } else {
            conts
        }
        contRow = makeGrid(
            contSeed,
            dim(R.dimen.cont_card_h),
            ContinuePresenter(
                dim(R.dimen.cont_card_w) + dim(R.dimen.tile_gutter),
                dim(R.dimen.cont_card_h),
                dim(R.dimen.radius_card),
                dim(R.dimen.ring_stroke)
            )
        )
        if (conts.isEmpty()) {
            contHeader.visibility = View.GONE
            contRow.grid.visibility = View.GONE
        }
        rows.addView(contHeader)
        rows.addView(contRow.grid)

        /* YouTube ribbon (Phase 3): visible only when services.youtube is wired
         * AND hasKey(). loadVideos() is blocking HTTP, so it runs on a plain
         * thread; the list is posted back via runOnUiThread. A failure or an
         * empty list keeps the whole section hidden (loadVideos never throws —
         * the catch is defensive contract-holding only). */
        val yt = services.youtube
        val ytHeader = sectionHeader(R.string.section_youtube)
        val ytRow = makeGrid(
            listOf(YouTubeCardItem("", "", "", null) {}), // seed: binds the presenter class
            dim(R.dimen.cont_card_h),
            YouTubePresenter(
                dim(R.dimen.cont_card_w) + dim(R.dimen.tile_gutter),
                dim(R.dimen.cont_card_h),
                dim(R.dimen.radius_card),
                dim(R.dimen.ring_stroke),
                thumbLoader
            )
        )
        ytHeader.visibility = View.GONE
        ytRow.grid.visibility = View.GONE
        rows.addView(ytHeader)
        rows.addView(ytRow.grid)
        if (yt != null && yt.hasKey()) {
            val repo: YouTubeRepository = yt
            Thread(
                {
                    var cards: List<YouTubeCard>
                    try {
                        cards = repo.loadVideos()
                    } catch (t: Throwable) {
                        cards = emptyList() // never throws per seam contract; defensive
                    }
                    runOnUiThread {
                        if (cards.isEmpty()) return@runOnUiThread // keep the row hidden
                        ytRow.items.clear()
                        for (c in cards) {
                            ytRow.items.add(
                                YouTubeCardItem(c.videoId, c.title, c.channel, c.thumbnailUrl) {
                                    openYouTube(c.videoId)
                                }
                            )
                        }
                        ytHeader.visibility = View.VISIBLE
                        ytRow.grid.visibility = View.VISIBLE
                    }
                },
                "launchbox-youtube"
            ).start()
        }

        rows.addView(sectionHeader(R.string.section_all_apps))
        appRow = makeGrid(
            allApps,
            dim(R.dimen.tile_app_h) * 2 + dim(R.dimen.grid_row_gap),
            AppPresenter(dim(R.dimen.tile_app_w) + dim(R.dimen.tile_gutter), dim(R.dimen.tile_app_h), dim(R.dimen.tile_app_icon)) { entry ->
                val ok = if (entry.packageName.isNullOrBlank()) {
                    false
                } else {
                    services.apps.launchSafe(entry)
                }
                if (!ok) {
                    Toast.makeText(this@LauncherActivity, getString(R.string.toast_open_failed, entry.displayName), Toast.LENGTH_SHORT).show()
                }
            }
        )
        appRow.grid.setNumRows(2)
        rows.addView(appRow.grid)

        val scroll = ScrollView(this)
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.isVerticalScrollBarEnabled = false
        scroll.isFocusable = false
        scroll.addView(rows)
        val outerLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        )
        contentFrame.addView(scroll, outerLp)
    }

    private fun sectionHeader(textRes: Int): TextView {
        val t = TextView(this)
        t.typeface = BrandFont.regular(this)
        t.setText(textRes)
        t.textSize = 28f
        t.setTextColor(0xE6FFFFFF.toInt())
        t.setPadding(dim(R.dimen.screen_pad_h), 0, 0, 0)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dim(R.dimen.header_top)
        lp.bottomMargin = dim(R.dimen.header_bottom)
        return t
    }

    private class GridRow(val grid: HorizontalGridView, val items: ArrayObjectAdapter)

    private fun makeGrid(
        items: List<Any>,
        heightPx: Int,
        presenter: Presenter
    ): GridRow {
        val grid = HorizontalGridView(this)
        grid.overScrollMode = View.OVER_SCROLL_NEVER
        // Keep every ribbon inset from the screen edges; clipToPadding=false lets
        // the row scroll edge-to-edge while first/last items respect the pad.
        grid.clipToPadding = false
        val h = dim(R.dimen.screen_pad_h)
        grid.setPadding(h, 0, h, 0)
        val array = ArrayObjectAdapter()
        for (item in items) array.add(item)
        val itemClass = items.firstOrNull()?.let { it::class.java } ?: Unit::class.java
        grid.adapter = ItemBridgeAdapter(
            array,
            ClassPresenterSelector().apply { addClassPresenter(itemClass, presenter) }
        )
        grid.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx)
        return GridRow(grid, array)
    }

    /* ------------------------- continue watching (Phase 4) ---------- */

    /**
     * Build one ContinueCard from a repo item. The card is the ONLY thing the
     * presenters see; every action goes through the services seam:
     *  - setup card (launchHint == SETUP_LAUNCH_HINT) → openUsageAccessSetup
     *  - regular card  → apps.launchSafe(launchHint)
     *  - d-pad "×"     → continueWatching.dismiss (repo persists it)
     */
    private fun makeContinueCard(it: ContinueItem, index: Int): ContinueCard {
        val p = CONT_PALETTE[index % CONT_PALETTE.size]
        return ContinueCard(
            it,
            p[0],
            p[1],
            onClick = {
                val pkg = it.launchHint
                val launched = when {
                    pkg == ContinueWatchingRepository.SETUP_LAUNCH_HINT ->
                        services.continueWatching.openUsageAccessSetup(this@LauncherActivity)
                    pkg.isNullOrBlank() -> false
                    else -> services.apps.launchSafe(
                        AppEntry(
                            packageName = pkg,
                            displayName = it.sourceApp,
                            iconDrawableOrUrl = null,
                            source = "continue_seeded"
                        )
                    )
                }
                if (!launched) {
                    Toast.makeText(this@LauncherActivity, getString(R.string.toast_open_failed, it.sourceApp), Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { card -> dismissContinue(card) }
        )
    }

    /** D-pad "×" on a focused card: persist via the seam, remove from the row,
     *  hide the whole section when the row goes empty. */
    private fun dismissContinue(card: ContinueCard) {
        services.continueWatching.dismiss(card.item) // repo persists → survives refresh
        contRow.items.remove(card)
        val has = contRow.items.size() > 0
        contHeader.visibility = if (has) View.VISIBLE else View.GONE
        contRow.grid.visibility = if (has) View.VISIBLE else View.GONE
        contRow.grid.post {
            val first = contRow.grid.getChildAt(0)
            if (first == null || !first.requestFocus()) {
                // row emptied: hand the d-pad back to the row above
                favRow.grid.getChildAt(0)?.requestFocus()
            }
        }
    }

    /**
     * Phase-4 (d): usage events change while we're backgrounded (that's the
     * whole point of the recent-apps source) — re-poll on every resume.
     * loadItems does a binder read (UsageStatsManager), so it runs off the
     * main thread; same shape as the YouTube ribbon load. The seam contract
     * says loadItems never throws; the catch is defensive only.
     */
    private fun refreshContinueRow() {
        if (!::contRow.isInitialized) return
        val repo = services.continueWatching
        Thread(
            {
                var items: List<ContinueItem>
                try {
                    items = repo.loadItems()
                } catch (t: Throwable) {
                    items = emptyList()
                }
                runOnUiThread {
                    if (!::contRow.isInitialized) return@runOnUiThread
                    contRow.items.clear()
                    for ((i, it) in items.withIndex()) contRow.items.add(makeContinueCard(it, i))
                    val has = items.isNotEmpty()
                    contHeader.visibility = if (has) View.VISIBLE else View.GONE
                    contRow.grid.visibility = if (has) View.VISIBLE else View.GONE
                }
            },
            "launchbox-continue"
        ).start()
    }

    /* ------------------------------ user menu ----------------------- */

    private class MenuRow(val iconRes: Int, val textRes: Int, val action: () -> Unit)

    private fun toggleUserMenu() {
        val existing = userMenu
        if (existing != null) {
            closeUserMenu()
            return
        }
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.background = GradientDrawable().apply {
            setColor(0xFF000000.toInt())
            cornerRadius = dp(10f).toFloat()
        }
        panel.elevation = dp(10f).toFloat()

        val entries = listOf(
            MenuRow(R.drawable.icon_playstore, R.string.tile_play_store) { services.intentResolver.openPlayStore() },
            // Gemini row: openGemini already degrades safely (Play Store fallback) when absent.
            MenuRow(R.drawable.icon_gemini, R.string.strip_gemini) { services.intentResolver.openGemini() },
            MenuRow(R.drawable.icon_gear, R.string.tile_settings) { openSettings() },
            MenuRow(R.drawable.icon_person, R.string.menu_google_tv) { services.intentResolver.openGoogleTv() }
        )
        for (entry in entries) {
            val row = TextView(this)
            row.typeface = BrandFont.regular(this)
            row.setText(entry.textRes)
            row.setCompoundDrawablesWithIntrinsicBounds(entry.iconRes, 0, 0, 0)
            row.compoundDrawablePadding = dim(R.dimen.card_pad_compact)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dim(R.dimen.card_pad), dim(R.dimen.card_pad_compact), dim(R.dimen.card_pad), dim(R.dimen.card_pad_compact))
            row.isFocusable = true
            row.isClickable = true
            row.setTextColor(0xFFFFFFFF.toInt())
            row.textSize = 18f
            row.setOnClickListener { closeUserMenu(); entry.action() }
            panel.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        panel.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) closeUserMenu() }
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        )
        params.setMargins(0, dim(R.dimen.strip_height) + dim(R.dimen.icon_label_gap), dim(R.dimen.tile_gutter), 0)
        addContentView(panel, params)
        userMenu = panel
        panel.getChildAt(0)?.requestFocus()
    }

    private fun closeUserMenu() {
        userMenu?.let { (it.parent as? ViewGroup)?.removeView(it) }
        userMenu = null
    }

    /* ------------------------------ modal / banner ------------------ */

    private fun wireModal() {
        modalYes.setOnClickListener {
            prefs.edit()
                .putBoolean(KEY_ONBOARDING_SHOWN, true)
                .putInt(KEY_HOME_CHOICE, 1)
                .apply()
            modalOverlay.visibility = View.INVISIBLE
            services.homeSwitcher.setHomeToLaunchBox()
            Toast.makeText(this, R.string.toast_home_request_sent, Toast.LENGTH_SHORT).show()
            favRow.grid.post { favRow.grid.getChildAt(0)?.requestFocus() }
        }
        modalNo.setOnClickListener {
            prefs.edit().putBoolean(KEY_ONBOARDING_SHOWN, true).apply()
            modalOverlay.visibility = View.INVISIBLE
            favRow.grid.post { favRow.grid.getChildAt(0)?.requestFocus() }
        }
    }

    private fun refreshBanner() {
        val wantsHome = prefs.getInt(KEY_HOME_CHOICE, 0) == 1
        val isHomeNow = services.homeSwitcher.isLaunchBoxHome()
        homeBanner.visibility = if (wantsHome && !isHomeNow) View.VISIBLE else View.GONE
    }

    /* ------------------------------ misc ----------------------------- */

    /** YouTube card click: hand the watch URL to the services seam (openUri ladder). */
    private fun openYouTube(videoId: String) {
        val url = "https://www.youtube.com/watch?v=$videoId"
        val ok = services.intentResolver.openUri(url)
        if (!ok) {
            Toast.makeText(this, getString(R.string.toast_open_failed, url), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openSettings() {
        try {
            startActivity(Intent(this, SettingsActivity::class.java))
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.toast_open_failed, getString(R.string.tile_settings)), Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateClock() {
        if (!::clockText.isInitialized) return
        clockText.text = SimpleDateFormat("HH:mm", Locale.US).format(Date()) // 24h per spec
    }

    private companion object {
        const val PREFS_NAME = "launchbox"
        const val KEY_ONBOARDING_SHOWN = "onboarding_shown"
        const val KEY_HOME_CHOICE = "home_choice"
        const val CLOCK_INTERVAL_MS = 30_000L
        const val SPLASH_MS = 1_200L
        const val SPLASH_CAP_MS = 2_500L
    }
}
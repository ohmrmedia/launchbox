package com.launchbox.tv.ui.launcher

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.text.format.DateFormat
import android.text.TextUtils
import android.view.Gravity
import android.view.SoundEffectConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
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
import com.launchbox.tv.ui.AllAppsMode
import com.launchbox.tv.ui.BackgroundStore
import com.launchbox.tv.ui.HomeBackground
import com.launchbox.tv.ui.HomeRows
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
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.isFocusable = true
        root.isClickable = true

        // Spec'd focus feedback: the selected icon renders at 110% with a
        // diffused white halo. The halo lives in a FrameLayout that is slightly
        // larger than the icon so it can extend past the icon edge while keeping
        // the tile's layout slot (and label position) unchanged.
        val pad = ctx.resources.getDimensionPixelSize(R.dimen.glow_pad)
        val wrap = FrameLayout(ctx)
        val glow = ImageView(ctx).apply {
            setImageDrawable(ctx.resources.getDrawable(R.drawable.icon_glow, ctx.theme))
            alpha = GLOW_BASE_ALPHA // base halo always visible; 1f on focus
        }
        wrap.addView(glow, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val icon = ImageView(ctx).apply {
            // Deterministic rounded corners on the icon itself (works for any
            // drawable type; no bitmap manipulation that can silently fail).
            clipToOutline = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, iconPx / 5f)
                }
            }
        }
        wrap.addView(icon, FrameLayout.LayoutParams(iconPx, iconPx).apply { gravity = Gravity.CENTER })
        root.addView(wrap, LinearLayout.LayoutParams(iconPx + pad * 2, iconPx + pad * 2))

        val label = TextView(ctx)
        label.typeface = BrandFont.regular(ctx)
        label.textSize = labelSp
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.gravity = Gravity.CENTER
        label.setTextColor(0xE6FFFFFF.toInt())
        val labelLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        // Caption hugs the icon: the visible icon->caption gap is the ~4dp
        // caption_gap, sitting inside the glow_pad buffer so the solid icon
        // never reaches the text at any focus scale.
        labelLp.topMargin = ctx.resources.getDimensionPixelSize(R.dimen.caption_gap) - pad
        root.addView(label, labelLp)

        // Recycled views keep stale transforms/alpha — start unfocused and wire
        // the focus feedback (110% scale + halo) on attach.
        root.setOnFocusChangeListener { _, has -> iconFocus(root, glow, has) }

        root.layoutParams = (parent as? RecyclerView)?.layoutManager
            ?.generateLayoutParams(RecyclerView.LayoutParams(itemW, itemH))
            ?: RecyclerView.LayoutParams(itemW, itemH)
        return ViewHolder(root)
    }

    override fun onBindViewHolder(holder: ViewHolder, item: Any) {
        val it = item as RibbonItem
        val root = holder.view as ViewGroup
        val wrap = root.getChildAt(0) as ViewGroup
        val icon = wrap.getChildAt(1) as ImageView
        val label = root.getChildAt(1) as TextView
        // Recycled views: start neutral. The focus listener was nulled in
        // onUnbindViewHolder — re-attach it on EVERY bind or a tile that went
        // through one unbind cycle would permanently lose its glow + 110%
        // scale feedback.
        root.setOnFocusChangeListener { _, has -> iconFocus(root, wrap.getChildAt(0), has) }
        Log.d("NavTick", "RIBBON-BIND root=${root.javaClass.simpleName}@${System.identityHashCode(root)}")
        iconFocus(root, wrap.getChildAt(0), false)
        // Non-square / padded launcher art: trim opaque box + re-center.
        icon.setImageDrawable(it.icon?.trimCenter(holder.view.context.resources))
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
        val root = holder.view as ViewGroup
        root.animate().cancel() // kill any in-flight focus anim before reuse
        root.scaleX = 1f
        root.scaleY = 1f
        root.setOnClickListener(null)
        root.alpha = 1f
        Log.d("NavTick", "RIBBON-UNBIND", Throwable("ribbon unbind trace"))
        root.setOnFocusChangeListener(null)
        // Drop the focus feedback so a recycled tile never starts scaled/glowing.
        iconFocus(root, (root.getChildAt(0) as ViewGroup).getChildAt(0), false)
    }
}

private class AppPresenter(
    private val itemW: Int,
    private val itemH: Int,
    private val iconPx: Int,
    private val showCaption: Boolean = true,
    private val onFocusApp: ((AppEntry, Boolean) -> Unit)? = null,
    private val launch: (AppEntry) -> Unit
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val ctx = parent.context
        val root = LinearLayout(ctx)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.isFocusable = true
        root.isClickable = true

        // Spec'd focus feedback: selected icon renders at 110% with a diffused
        // white halo (same focus language as the ribbon — see iconFocus()).
        val pad = ctx.resources.getDimensionPixelSize(R.dimen.glow_pad)
        val wrap = FrameLayout(ctx)
        val glow = ImageView(ctx).apply {
            setImageDrawable(ctx.resources.getDrawable(R.drawable.icon_glow, ctx.theme))
            alpha = GLOW_BASE_ALPHA // base halo always visible; 1f on focus
        }
        wrap.addView(glow, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val icon = ImageView(ctx).apply {
            // Deterministic rounded corners on the icon itself (works for any
            // drawable type; no bitmap manipulation that can silently fail).
            clipToOutline = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, iconPx / 5f)
                }
            }
        }
        wrap.addView(icon, FrameLayout.LayoutParams(iconPx, iconPx).apply { gravity = Gravity.CENTER })
        root.addView(wrap, LinearLayout.LayoutParams(iconPx + pad * 2, iconPx + pad * 2))

        val label = TextView(ctx)
        label.typeface = BrandFont.regular(ctx)
        label.textSize = 13f // steer: 12-14sp legible caption for the 124dp tile
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.gravity = Gravity.CENTER
        label.setTextColor(0xE6FFFFFF.toInt())
        val labelLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        // Caption hugs the icon: the visible icon->caption gap is the ~4dp
        // caption_gap, sitting inside the glow_pad buffer so the solid icon
        // never reaches the text at any focus scale.
        labelLp.topMargin = ctx.resources.getDimensionPixelSize(R.dimen.caption_gap) - pad
        if (!showCaption) label.visibility = View.GONE
        root.addView(label, labelLp)
        root.setOnFocusChangeListener { _, has -> iconFocus(root, glow, has) }

        root.layoutParams = (parent as? RecyclerView)?.layoutManager
            ?.generateLayoutParams(RecyclerView.LayoutParams(itemW, itemH))
            ?: RecyclerView.LayoutParams(itemW, itemH)
        return ViewHolder(root)
    }

    override fun onBindViewHolder(holder: ViewHolder, item: Any) {
        val app = item as AppEntry
        val root = holder.view as ViewGroup
        // icon now sits inside the glow wrapper (child 0 = glow, child 1 = icon)
        val wrap = root.getChildAt(0) as ViewGroup
        val icon = wrap.getChildAt(1) as ImageView
        val label = root.getChildAt(1) as TextView
        // Re-attach on every bind: onUnbindViewHolder nulls the focus
        // listener, so without this a recycled tile would permanently lose
        // the glow + 110% scale feedback.
        root.setOnFocusChangeListener { _, has ->
            iconFocus(root, wrap.getChildAt(0), has)
            onFocusApp?.invoke(app, has)
        }
        iconFocus(root, wrap.getChildAt(0), false) // reset any recycled focus state
        val source = app.iconDrawableOrUrl as? BitmapDrawable
        icon.setImageDrawable(if (source != null) {
            val res = holder.view.context.resources
            roundedIcon(source.trimCenter(res), iconPx / 5, res)
        } else {
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF5F6368.toInt(), 0xFF000000.toInt()))
                .apply { cornerRadius = iconPx / 6f }
        })
        if (showCaption) label.text = app.displayName
        // Phase 3/4: real launch through the services seam (same path as the
        // Continue cards). The closure is built in buildRows() where services
        // are reachable; a blank launch target falls back to a toast there.
        root.setOnClickListener { launch(app) }
    }

    override fun onUnbindViewHolder(holder: ViewHolder) {
        val root = holder.view as ViewGroup
        root.animate().cancel() // kill any in-flight focus anim before reuse
        root.scaleX = 1f
        root.scaleY = 1f
        root.setOnClickListener(null)
        root.setOnFocusChangeListener(null)
        val wrap = root.getChildAt(0) as? ViewGroup
        if (wrap != null) iconFocus(root, wrap.getChildAt(0), false)
    }
}

private class ContinuePresenter(
    private val itemW: Int,
    private val itemH: Int,
    private val radiusPx: Int,
    private val ringPx: Int,
    private val thumbs: ThumbnailLoader
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val ctx = parent.context
        val root = FrameLayout(ctx)
        root.isFocusable = true
        root.isClickable = true
        // Screenshot + ring must never bleed past the card's rounded bounds.
        root.clipToOutline = true
        // [0] Diffused glow halo — same focus language as the icon ribbons:
        // base halo always visible, full strength + 110% scale on focus.
        val glow = ImageView(ctx)
        glow.setImageDrawable(ctx.resources.getDrawable(R.drawable.icon_glow, ctx.theme))
        glow.alpha = GLOW_BASE_ALPHA
        glow.isFocusable = false
        root.addView(
            glow,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        // [1] Program screenshot — fills the whole card bounds, CENTER_CROP,
        // clipped to the rounded outline; the gradient (root background)
        // shows underneath while/when no thumbnail is available.
        val thumb = ImageView(ctx)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.isFocusable = false
        root.addView(
            thumb,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // [2] Circular app-logo badge, bottom-right of the thumbnail.
        val badgeSize = ctx.resources.getDimensionPixelSize(R.dimen.cont_badge)
        val badgeInset = ctx.resources.getDimensionPixelSize(R.dimen.cont_badge_inset)
        val badge = ImageView(ctx)
        badge.scaleType = ImageView.ScaleType.CENTER_CROP
        badge.isFocusable = false
        badge.clipToOutline = true
        badge.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        val badgeBg = GradientDrawable()
        badgeBg.shape = GradientDrawable.OVAL
        badgeBg.setColor(0xFF000000.toInt())
        badgeBg.setStroke(2, 0xFFFFFFFF.toInt())
        badge.background = badgeBg
        badge.visibility = View.GONE
        root.addView(
            badge,
            FrameLayout.LayoutParams(badgeSize, badgeSize, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = badgeInset
                bottomMargin = badgeInset
            }
        )

        val info = LinearLayout(ctx)
        info.orientation = LinearLayout.VERTICAL
        val pad = ctx.resources.getDimensionPixelSize(R.dimen.card_pad)
        info.setPadding(pad, pad, pad, pad)
        // Bottom-up scrim so the text stays legible over the screenshot.
        info.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xB3000000.toInt(), 0x00000000.toInt())
        )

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
        // Recycled view: cancel any in-flight focus anim and reset
        // deterministic base state (scale 1.0, glow 0) before rebinding.
        root.animate().cancel()
        root.scaleX = 1f
        root.scaleY = 1f
        root.getChildAt(0).let { it.animate().cancel(); it.alpha = 0f }
        root.getChildAt(4).alpha = 0f
        root.tag = intArrayOf(card.color1, card.color2)
        // Re-attach on every bind: onUnbindViewHolder nulls the listener, so a
        // recycled card would permanently lose the glow / ring / scale focus
        // feedback without this.
        root.setOnFocusChangeListener { v, has -> applyFocus(v, has) }
        // Base gradient applied here (not only on focus) so the card is never
        // blank while the screenshot is still loading.
        applyFocus(root, false)
        // [1] Program screenshot via the shared loader (null/blank/failed URL
        // keeps the gradient fallback; ThumbnailLoader never throws).
        val thumb = root.getChildAt(1) as ImageView
        thumb.setImageDrawable(null)
        val url = card.item.thumbnailUrl
        val pkgIcon = appIcon(root.context, card.item.packageName)
        if (!url.isNullOrBlank()) {
            thumbs.load(url, thumb)
        } else if (pkgIcon != null) {
            thumb.setImageDrawable(pkgIcon)
        }
        val badge = root.getChildAt(2) as ImageView
        if (pkgIcon != null) {
            badge.setImageDrawable(pkgIcon)
            badge.visibility = View.VISIBLE
        } else {
            badge.setImageDrawable(null)
            badge.visibility = View.GONE
        }
        val info = root.getChildAt(3) as LinearLayout
        (info.getChildAt(0) as TextView).text = card.item.title
        (info.getChildAt(1) as TextView).text = card.item.subtitle
        val resume = card.item.resumeLabel
        (info.getChildAt(2) as TextView).text =
            if (resume != null) card.item.sourceApp + " • " + resume else card.item.sourceApp
        // Phase 3: card onClick carries the real launch (closure built in the
        // activity scope, where the services seam is reachable).
        root.setOnClickListener { card.onClick() }
        // Phase-4: "×" dismissal — BACK on a focused card removes the card.
        // (UP is normal navigation: it leaves the row. The earlier UP-dismiss
        // mapping made the whole section vanish mid-scroll.)
        root.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN) {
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
        // [0] Glow halo (same 220ms / 1.10x language as the icon rows).
        (v as? ViewGroup)?.getChildAt(0)?.let {
            it.animate().alpha(if (focused) 1f else 0f).setDuration(ICON_FOCUS_ANIM_MS).start()
        }
        // [4] "×" dismiss chip.
        (v as ViewGroup).getChildAt(4).let { it.alpha = if (focused) 1f else 0f }
        v.animate()
            .scaleX(if (focused) ICON_FOCUS_SCALE else 1f)
            .scaleY(if (focused) ICON_FOCUS_SCALE else 1f)
            .setDuration(ICON_FOCUS_ANIM_MS)
            .start()
    }

    override fun onUnbindViewHolder(holder: ViewHolder) {
        val v = holder.view
        val fg = v as? ViewGroup
        v.animate().cancel()
        v.scaleX = 1f
        v.scaleY = 1f
        v.setOnClickListener(null)
        v.setOnFocusChangeListener(null)
        v.setOnKeyListener(null)
        v.background = null
        v.tag = null
        fg?.getChildAt(0)?.let { it.animate().cancel(); it.alpha = 0f }
        (fg?.getChildAt(1) as? ImageView)?.let { thumbs.cancel(it); it.setImageDrawable(null) }
        (fg?.getChildAt(2) as? ImageView)?.let { it.setImageDrawable(null); it.visibility = View.GONE }
        fg?.getChildAt(4)?.alpha = 0f
    }
}

private fun appIcon(ctx: android.content.Context, packageName: String?): android.graphics.drawable.Drawable? {
    if (packageName.isNullOrBlank()) return null
    return try {
        ctx.packageManager.getApplicationIcon(packageName)
    } catch (e: Exception) {
        null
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
        val root = FrameLayout(ctx)
        root.isFocusable = true
        root.isClickable = true

        // [0] Diffused glow halo — same focus language as the icon rows and
        // the Continue cards: base halo always visible, full on focus.
        val glow = ImageView(ctx)
        glow.setImageDrawable(ctx.resources.getDrawable(R.drawable.icon_glow, ctx.theme))
        glow.alpha = GLOW_BASE_ALPHA
        glow.isFocusable = false
        root.addView(
            glow,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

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
        // Recycled view: cancel in-flight anims and reset base state first.
        root.animate().cancel()
        root.getChildAt(0).let { it.animate().cancel(); it.alpha = 0f }
        val thumb = root.getChildAt(1) as ImageView
        val info = root.getChildAt(2) as LinearLayout
        (info.getChildAt(0) as TextView).text = card.title
        (info.getChildAt(1) as TextView).text = card.channel
        root.alpha = 1f
        root.setOnClickListener { card.onClick() }
        // Re-attach on every bind: onUnbindViewHolder nulls the listener, so a
        // recycled card would permanently lose the glow / ring / scale focus
        // feedback without this.
        root.setOnFocusChangeListener { _, has -> applyFocus(root, has) }
        // Remote thumbnail through the project's hand-rolled loader (async, cached).
        thumb.setImageDrawable(null)
        thumbs.load(card.thumbnailUrl, thumb)
        applyFocus(root, false)
    }

    private fun applyFocus(root: FrameLayout, focused: Boolean) {
        // [0] Glow halo (same 220ms / 1.10x language as the icon rows).
        root.getChildAt(0).let {
            it.animate().alpha(if (focused) 1f else 0f).setDuration(ICON_FOCUS_ANIM_MS).start()
        }
        val ring = root.getChildAt(3) as View
        val g = GradientDrawable()
        g.setColor(0x00000000) // transparent fill; only the focus stroke is painted
        g.cornerRadius = radiusPx.toFloat()
        if (focused) g.setStroke(ringPx, 0xFFFFFFFF.toInt()) // 2dp white ring on focus
        ring.background = g
        root.animate()
            .scaleX(if (focused) ICON_FOCUS_SCALE else 1f)
            .scaleY(if (focused) ICON_FOCUS_SCALE else 1f)
            .setDuration(ICON_FOCUS_ANIM_MS)
            .start()
    }

    override fun onUnbindViewHolder(holder: ViewHolder) {
        val root = holder.view as FrameLayout
        root.animate().cancel()
        root.getChildAt(0).let { it.animate().cancel(); it.alpha = 0f }
        (root.getChildAt(1) as? ImageView)?.let { thumbs.cancel(it); it.setImageDrawable(null) }
        root.scaleX = 1f
        root.scaleY = 1f
        root.setOnClickListener(null)
        root.setOnFocusChangeListener(null)
        root.getChildAt(3).background = null
    }
}

/**
 * Non-square / padded launcher art (e.g. Peacock with transparent margins)
 * reads as small or off-center in a square FIT_CENTER frame. Trim the opaque
 * bounding box and re-center in a square canvas at the icon's original size.
 * Well-bounded bitmaps and non-bitmap drawables come back unchanged; any
 * failure returns the original drawable (never crash).
 */
private fun BitmapDrawable.trimCenter(res: android.content.res.Resources?): BitmapDrawable {
    return try {
        val src = bitmap
        val w = src.width
        val h = src.height
        if (w == 0 || h == 0) return this
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h step 4) {
            for (x in 0 until w step 4) {
                if ((src.getPixel(x, y) ushr 24) > 16) {
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0) return this // fully transparent
        val bw = maxX - minX + 1
        val bh = maxY - minY + 1
        if (bw >= w * 0.72f && bh >= h * 0.72f) return this // already well-bounded
        val crop = Bitmap.createBitmap(src, minX, minY, bw, bh)
        if (crop === src) return this
        val size = maxOf(w, h)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawARGB(0, 0, 0, 0)
        c.drawBitmap(crop, (size - crop.width) / 2f, (size - crop.height) / 2f, null)
        crop.recycle()
        BitmapDrawable(res, out)
    } catch (t: Throwable) {
        this
    }
}

/**
 * Utility tiles (Play Store / Settings) carry local vector icons and the tile
 * bindings only render BitmapDrawables — draw the vector into a 256dp-wide
 * alpha bitmap so it shows up in the tile.
 */
private fun rasterize(ctx: android.content.Context, resId: Int): BitmapDrawable? {
    val d = try {
        ctx.resources.getDrawable(resId, ctx.theme)
    } catch (t: Throwable) {
        return null
    } ?: return null
    val px = (ctx.resources.displayMetrics.density * 256f).toInt()
    return try {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        d.setBounds(0, 0, px, px)
        d.draw(c)
        BitmapDrawable(ctx.resources, bmp)
    } catch (t: Throwable) {
        d as? BitmapDrawable
    }
}

private const val ICON_FOCUS_SCALE = 1.10f
private const val ICON_FOCUS_ANIM_MS = 220L
// Always-on base halo: every tile carries a soft glow-diffusion shadow even
// when not selected; focus boosts it to full strength + 110% icon scale.
private const val GLOW_BASE_ALPHA = 0.30f

/**
 * Spec'd focus feedback for icon tiles (ribbon + app grid): a selected icon
 * renders at 110% with a softly diffused white halo. One shared animation path
 * so both rows keep a single focus language. Cheap (transform + alpha, no
 * layout invalidation) so it holds up on the box GPU with leanback's
 * RecyclerViews. [glow] is the halo view placed *under* the icon (added first
 * in the wrapper FrameLayout); it stays un-scaled while the root scales, which
 * keeps the halo a soft constant diffuse instead of stretching with the icon.
 */
private fun iconFocus(root: View, glow: View, focused: Boolean) {
    val scale = if (focused) ICON_FOCUS_SCALE else 1f
    root.animate().cancel()
    glow.animate().cancel()
    root.animate()
        .scaleX(scale)
        .scaleY(scale)
        .setDuration(ICON_FOCUS_ANIM_MS)
    glow.animate()
        .alpha(if (focused) 1f else GLOW_BASE_ALPHA)
        .setDuration(ICON_FOCUS_ANIM_MS)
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
    private lateinit var wordmark: TextView
    private lateinit var clockText: TextView
    private lateinit var homeBanner: View
    private lateinit var modalOverlay: View
    private lateinit var modalYes: View
    private lateinit var modalNo: View
    private lateinit var contRow: GridRow
    private lateinit var contHeader: View
    private lateinit var matrixFirstRow: GridRow
    private lateinit var shelfRow: GridRow
    /** Phase-5: which home layout buildRows() built (matrix vs single-row shelf). */
    private var singleMode = false
    /** Phase-5c/6: layout fingerprint actually rendered. null on cold start. */
    private var appliedLayoutKey: String? = null

    // Shared hand-rolled image loader for the YouTube ribbon (no Glide/Coil).
    private val thumbLoader = ThumbnailLoader()

    private var userMenu: LinearLayout? = null
    private var splashRevealed = false

    private lateinit var bgImage: ImageView
    private lateinit var bgVideo: TextureView
    private var bgPlayer: MediaPlayer? = null
    private var bgSurface: Surface? = null
    private var appliedBgKey: String? = null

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
        bgImage = findViewById(R.id.home_bg_image)
        bgVideo = findViewById(R.id.home_bg_video)
        HomeBackground.load(this)
        wireBackgroundSurface()
        wordmark = findViewById(R.id.strip_wordmark)
        clockText = findViewById(R.id.clock)
        homeBanner = findViewById(R.id.home_banner)
        modalOverlay = findViewById(R.id.modal_overlay)
        modalYes = findViewById(R.id.modal_yes)
        modalNo = findViewById(R.id.modal_no)

        findViewById<View>(R.id.btn_gemini).setOnClickListener { services.intentResolver.openGemini() }
        findViewById<View>(R.id.btn_user).setOnClickListener { toggleUserMenu() }
        // top-strip gear: direct entry into Launch Box settings (in-app escape hatch)
        findViewById<View>(R.id.btn_settings).setOnClickListener { openSettings() }
        findViewById<View>(R.id.banner_fix).setOnClickListener { services.homeSwitcher.setHomeToLaunchBox(this) }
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
        // Phase-5c: live-apply a home-layout change made in Settings — the activity
        // resumes the moment the user presses back, so if a newly selected mode differs
        // from what is currently on screen, rebuild in place instead of a restart.
        // (appliedMode starts null, and buildRows() syncs it, so the cold-start
        // onResume is a clean no-op.)
        val key = layoutKey()
        if (appliedLayoutKey != key) {
            buildRows()
            postHomeFocus()
        }
        refreshBanner()
        if (splashRevealed) applyHomeBackground()
        // Phase-4: usage events change while the app was backgrounded (that's
        // the whole point of the recent-apps source) — re-poll the ribbon.
        refreshContinueRow()
    }

    override fun onPause() {
        super.onPause()
        clockHandler.removeCallbacks(clockTick)
        try { bgPlayer?.pause() } catch (_: Exception) { }
    }

    override fun onDestroy() {
        clockHandler.removeCallbacks(clockTick)
        splashHandler.removeCallbacksAndMessages(null)
        releaseBackgroundPlayer()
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
        if (event.action == KeyEvent.ACTION_DOWN) {
            playNavTick(event.keyCode)
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * One navigation tick per D-pad key press, direction from the keyCode.
     * Keyed off the pressed key (not focus geometry), so LEFT/RIGHT/UP/DOWN each
     * fire their own sound exactly once, even when the vertical-flow focus
     * traversal jumps across rows. BACK is not listed and is never touched.
     */
    private fun playNavTick(keyCode: Int) {
        val sound = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT  -> SoundEffectConstants.NAVIGATION_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> SoundEffectConstants.NAVIGATION_RIGHT
            KeyEvent.KEYCODE_DPAD_UP    -> SoundEffectConstants.NAVIGATION_UP
            KeyEvent.KEYCODE_DPAD_DOWN  -> SoundEffectConstants.NAVIGATION_DOWN
            else -> return
        }
        try {
            val v = window?.decorView ?: mainRoot
            v.playSoundEffect(sound)
        } catch (t: Throwable) {
            // Cosmetic only — never let a missing tick break navigation.
        }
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
        applyHomeBackground()
        if (willOnboard) {
            modalOverlay.visibility = View.VISIBLE
            modalYes.requestFocus()
        } else {
            postHomeFocus()
        }
    }

    /**
     * Hand the d-pad to the All Apps dock (bottom of the screen): the matrix
     * first row or the recency shelf. Fall back to Continue if All Apps is empty.
     */
    private fun postHomeFocus() {
        val target: View? = when {
            singleMode && ::shelfRow.isInitialized -> shelfRow.grid.getChildAt(0)
            !singleMode && ::matrixFirstRow.isInitialized -> matrixFirstRow.grid.getChildAt(0)
            ::contRow.isInitialized && contRow.grid.visibility == View.VISIBLE
                    && contRow.grid.childCount > 0 -> contRow.grid.getChildAt(0)
            else -> null
        }
        if (target != null) target.post { target.requestFocus() }
    }

    private fun layoutKey(): String {
        val mode = AllAppsMode.fromPref(
            prefs.getString(AllAppsMode.KEY, AllAppsMode.DEFAULT) ?: AllAppsMode.DEFAULT
        )
        return "$mode|${HomeRows.showFavorites(prefs)}|${HomeRows.showContinue(prefs)}|${HomeRows.showYouTube(prefs)}"
    }

    /* ------------------------------ rows ---------------------------- */

    private fun buildRows() {
        val contentFrame = findViewById<FrameLayout>(R.id.content_frame)
        contentFrame.removeAllViews()

        val mode = AllAppsMode.fromPref(
            prefs.getString(AllAppsMode.KEY, AllAppsMode.DEFAULT) ?: AllAppsMode.DEFAULT
        )
        singleMode = AllAppsMode.isSingle(mode)
        appliedLayoutKey = layoutKey()

        val cluster = LinearLayout(this)
        cluster.orientation = LinearLayout.VERTICAL
        val vpad = dim(R.dimen.screen_pad_v)
        // No bottom pad — the dock row (shelf or matrix first row) rests on
        // the bezel. Extra matrix rows and Continue Watching hang below it.
        cluster.setPadding(0, vpad, 0, 0)

        if (HomeRows.showFavorites(prefs)) addFavoritesBlock(cluster)
        if (HomeRows.showYouTube(prefs)) addYouTubeBlock(cluster)
        val dock: View = if (singleMode) {
            addShelf(cluster)
            shelfRow.grid
        } else {
            addMatrixRows(cluster, services.apps.loadApps())
            if (::matrixFirstRow.isInitialized) {
                (matrixFirstRow.grid.parent as? View) ?: matrixFirstRow.grid
            } else {
                cluster
            }
        }
        if (HomeRows.showContinue(prefs)) {
            val conts = services.continueWatching.loadItems()
                .mapIndexed { i, it -> makeContinueCard(it, i) }
            addContinueBlock(cluster, conts)
        }

        wireVerticalFocus(cluster)
        pinDockToBottom(contentFrame, cluster, dock)
        resetWordmark()
    }

    /**
     * Pin [dock] (single-row shelf or matrix first row) to the bottom of the
     * home screen. Extra All Apps rows and Continue Watching sit below that
     * line; D-pad down slides them onto the same bezel.
     */
    private fun pinDockToBottom(contentFrame: FrameLayout, cluster: LinearLayout, dock: View) {
        contentFrame.clipChildren = true
        contentFrame.clipToPadding = true
        contentFrame.addView(
            cluster,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )
        fun offsetTop(view: View): Int {
            var top = 0
            var v: View? = view
            while (v != null && v !== cluster) {
                top += v.top
                v = v.parent as? View
            }
            return top
        }
        fun pin(target: View) {
            if (!target.isAttachedToWindow || !cluster.isAttachedToWindow) return
            cluster.translationY = 0f
            val bottomInFrame = cluster.top + offsetTop(target) + target.height
            cluster.translationY = (contentFrame.height - bottomInFrame).toFloat()
        }
        fun clusterChildContaining(focused: View): View? {
            var v: View = focused
            while (v.parent != null && v.parent !== cluster) {
                v = v.parent as? View ?: return null
            }
            return if (v.parent === cluster) v else null
        }
        fun relayoutPin() {
            val focused = cluster.findFocus()
            val child = focused?.let { clusterChildContaining(it) }
            if (child != null && child.bottom > dock.bottom) pin(child) else pin(dock)
        }
        cluster.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> relayoutPin() }
        cluster.viewTreeObserver.addOnGlobalFocusChangeListener { _, focused ->
            if (!cluster.isAttachedToWindow || focused == null) return@addOnGlobalFocusChangeListener
            val child = clusterChildContaining(focused) ?: return@addOnGlobalFocusChangeListener
            if (child.bottom > dock.bottom) pin(child) else pin(dock)
        }
        cluster.post { relayoutPin() }
    }

    /** Chain D-pad up/down across home rows so Continue is reachable under All Apps. */
    private fun wireVerticalFocus(cluster: LinearLayout) {
        val grids = ArrayList<View>()
        fun collect(v: View) {
            if (v is HorizontalGridView) grids.add(v)
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) collect(v.getChildAt(i))
            }
        }
        collect(cluster)
        for (g in grids) {
            if (g.id == View.NO_ID) g.id = View.generateViewId()
        }
        for (i in grids.indices) {
            if (i > 0) grids[i].nextFocusUpId = grids[i - 1].id
            if (i < grids.lastIndex) grids[i].nextFocusDownId = grids[i + 1].id
        }
    }

    private fun addFavoritesBlock(container: LinearLayout) {
        val favs = try { services.favorites.loadFavorites() } catch (e: Exception) { emptyList() }
        if (favs.isEmpty()) return
        container.addView(sectionHeader(R.string.section_favorites))
        val rowH = dim(R.dimen.tile_app_h) + dim(R.dimen.grid_row_gap)
        val gridRow = makeGrid(favs, rowH, makeAppPresenter())
        gridRow.grid.setNumRows(1)
        container.addView(gridRow.grid)
    }

    /**
     * All-Apps matrix: 6 tiles per row. The first chunk is the dock row — same
     * bezel line as the single-row shelf. Extra chunks stack below it;
     * Continue Watching is appended after this section by [buildRows].
     */
    private fun addMatrixRows(rows: LinearLayout, allApps: List<AppEntry>) {
        val allAppsHeader = sectionHeader(R.string.section_all_apps)
        val maxPerRow = 6
        val stride = dim(R.dimen.tile_app_w) + dim(R.dimen.tile_gutter)
        val dockH = dim(R.dimen.tile_app_h)
        val rowGap = dim(R.dimen.grid_row_gap)
        val appPresenter = makeAppPresenter()
        rows.addView(allAppsHeader)
        if (allApps.isEmpty()) {
            allAppsHeader.visibility = View.GONE
            return
        }
        val chunks = allApps.chunked(maxPerRow)
        fun addChunk(chunk: List<AppEntry>, topMargin: Int): GridRow {
            val k = chunk.size
            val gridRow = makeGrid(chunk, dockH, appPresenter)
            val grid = gridRow.grid
            grid.setNumRows(1)
            grid.setPadding(0, 0, 0, 0)
            val wrap = LinearLayout(this)
            wrap.orientation = LinearLayout.HORIZONTAL
            wrap.gravity = Gravity.CENTER_HORIZONTAL
            wrap.addView(grid, LinearLayout.LayoutParams(k * stride, dockH))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dockH)
            lp.topMargin = topMargin
            rows.addView(wrap, lp)
            return gridRow
        }
        matrixFirstRow = addChunk(chunks.first(), 0)
        chunks.drop(1).forEach { addChunk(it, rowGap) }
    }

    /**
     * Continue Watching section (header + row), identical in both layout
     * modes. Builds the shared contHeader/contRow fields the dismiss and
     * re-poll paths still use.
     */
    private fun addContinueBlock(container: LinearLayout, conts: List<ContinueCard>) {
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
                dim(R.dimen.cont_card_w) + dim(R.dimen.cont_card_gap), // small consistent gap between cards
                dim(R.dimen.cont_card_h),
                dim(R.dimen.radius_card),
                dim(R.dimen.ring_stroke),
                thumbLoader
            )
        )
        if (conts.isEmpty()) {
            contHeader.visibility = View.GONE
            contRow.grid.visibility = View.GONE
        }
        container.addView(contHeader)
        container.addView(contRow.grid)
    }

    /**
     * YouTube ribbon (order 3 in matrix mode / top container in single mode).
     * Visible only when services.youtube is wired AND hasKey().
     * loadVideos() is blocking HTTP, so it runs on a plain thread; the list
     * is posted back via runOnUiThread. A failure or an empty list keeps the
     * whole section hidden (loadVideos never throws — the catch is defensive
     * contract-holding only).
     */
    private fun addYouTubeBlock(container: LinearLayout) {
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
        container.addView(ytHeader)
        container.addView(ytRow.grid)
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
    }

    /* -------------------- single-row mode (Phase 5) ------------------ */

    /**
     * Bottom shelf (single-row mode): ONE horizontal row of every app,
     * recency-ordered (most-recently-opened on the LEFT, least recent on the
     * right). 80% icon, no caption (name goes to the top wordmark on focus).
     * Continue Watching is appended below this row by [buildRows].
     */
    private fun addShelf(bottom: LinearLayout) {
        // The data seam orders by last-use and falls back to the alphabetical
        // list on boxes without PACKAGE_USAGE_STATS, so the call is always safe.
        val recents = services.apps.loadAppsByRecency() // most-recent → least-recent
        val shelf = HorizontalGridView(this)
        shelf.overScrollMode = View.OVER_SCROLL_NEVER
        shelf.clipToPadding = false
        val h = dim(R.dimen.screen_pad_h)
        shelf.setPadding(h, 0, h, 0)
        shelf.setNumRows(1) // one row: the full shelf, left-to-right
        // Focus routing: the shelf sits in the same content_frame as the top
        // container, so standard D-pad traversal reaches it down from the top
        // rows (same mechanism the matrix rows already use) — no special wiring.
        val array = ArrayObjectAdapter()
        for (a in recents) array.add(a)
        val itemClass = recents.firstOrNull()?.let { it::class.java } ?: Unit::class.java
        shelf.adapter = ItemBridgeAdapter(
            array,
            ClassPresenterSelector().apply { addClassPresenter(itemClass, makeShelfPresenter()) }
        )
        // FIXED one-row height — same formula as the matrix rows (rowH at the
        // chunk loop above). Do NOT use WRAP_CONTENT here: leanback's HorizontalGridView
        // swells to the AT_MOST spec it is handed when left unspecified — measured on-box
        // 904px (936px frame minus the 16dp cluster margin) for a 280px tile row,
        // silently voiding the cluster's Gravity.BOTTOM anchor because shelf + margin
        // then exactly fill content_frame (dumpsys activity top, 2026-12-12). Every other
        // row (matrix, continue, YouTube) pins its height via makeGrid's fixed heightPx.
        // Height is the tile only — no grid_row_gap under the icons, so the
        // shelf's bottom edge is the dock line on the bezel.
        val shelfH = dim(R.dimen.tile_shelf_h)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            shelfH
        )
        bottom.addView(shelf, lp)
        shelfRow = GridRow(shelf, array)
    }

    /**
     * Tile presenter for the All-Apps matrix (captions on). The single-row
     * shelf uses [makeShelfPresenter] — 80% icon, no caption, tighter gutter.
     */
    private fun makeAppPresenter(): Presenter {
        return AppPresenter(
            dim(R.dimen.tile_app_w) + dim(R.dimen.tile_gutter),
            dim(R.dimen.tile_app_h),
            dim(R.dimen.tile_app_icon)
        ) { entry -> launchApp(entry) }
    }

    private fun makeShelfPresenter(): Presenter {
        return AppPresenter(
            dim(R.dimen.tile_shelf_w) + dim(R.dimen.tile_shelf_gutter),
            dim(R.dimen.tile_shelf_h),
            dim(R.dimen.tile_shelf_icon),
            showCaption = false,
            onFocusApp = { app, has -> setWordmark(app.displayName, has) }
        ) { entry -> launchApp(entry) }
    }

    private fun launchApp(entry: AppEntry) {
        val ok = if (entry.packageName.isNullOrBlank()) {
            false
        } else {
            services.apps.launchSafe(entry)
        }
        if (!ok) {
            Toast.makeText(this, getString(R.string.toast_open_failed, entry.displayName), Toast.LENGTH_SHORT).show()
        }
    }

    private fun setWordmark(name: String?, focused: Boolean) {
        if (!::wordmark.isInitialized) return
        wordmark.ellipsize = TextUtils.TruncateAt.END
        wordmark.maxLines = 1
        if (focused && !name.isNullOrBlank()) {
            wordmark.text = name
            wordmark.setTextColor(0xFFFFFFFF.toInt())
        } else {
            resetWordmark()
        }
    }

    private fun resetWordmark() {
        if (!::wordmark.isInitialized) return
        wordmark.setText(R.string.app_name)
        wordmark.setTextColor(resources.getColor(R.color.lb_wordmark, theme))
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

    /** D-pad "×" (BACK) on a focused card: persist via the seam, remove from
     *  the row. A section the user is already looking at never vanishes. */
    private fun dismissContinue(card: ContinueCard) {
        services.continueWatching.dismiss(card.item) // repo persists → survives refresh
        contRow.items.remove(card)
        val has = contRow.items.size() > 0
        if (has || contHeader.visibility != View.VISIBLE) {
            contHeader.visibility = if (has) View.VISIBLE else View.GONE
            contRow.grid.visibility = if (has) View.VISIBLE else View.GONE
        } else {
            // Visible row: keep it with a neutral seed card (a re-poll can
            // refill it) instead of collapsing the whole section.
            contRow.items.add(
                ContinueCard(ContinueItem("", "", "", null, null, null), 0xFF5F6368.toInt(), 0xFF000000.toInt(), {}, {})
            )
            contHeader.visibility = View.VISIBLE
            contRow.grid.visibility = View.VISIBLE
        }
        contRow.grid.post {
            val first = contRow.grid.getChildAt(0)
            if (first == null || !first.requestFocus()) {
                // row emptied: hand the d-pad to a valid row in the current mode
                postHomeFocus()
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
                    if (has || contHeader.visibility != View.VISIBLE) {
                        contHeader.visibility = if (has) View.VISIBLE else View.GONE
                        contRow.grid.visibility = if (has) View.VISIBLE else View.GONE
                    } else {
                        // Never collapse a visible row the user is navigating.
                        contRow.items.add(
                            ContinueCard(ContinueItem("", "", "", null, null, null), 0xFF5F6368.toInt(), 0xFF000000.toInt(), {}, {})
                        )
                        contHeader.visibility = View.VISIBLE
                        contRow.grid.visibility = View.VISIBLE
                    }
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
            services.homeSwitcher.setHomeToLaunchBox(this)
            Toast.makeText(this, R.string.toast_home_request_sent, Toast.LENGTH_SHORT).show()
            postHomeFocus()
        }
        modalNo.setOnClickListener {
            modalOverlay.visibility = View.GONE
            prefs.edit().putBoolean(KEY_ONBOARDING_SHOWN, true).apply()
            postHomeFocus()
        }
    }

    private fun wireBackgroundSurface() {
        bgVideo.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                bgSurface?.release()
                bgSurface = Surface(st)
                bgPlayer?.setSurface(bgSurface)
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                fitVideo()
            }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                bgPlayer?.setSurface(null)
                bgSurface?.release()
                bgSurface = null
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
    }

    private fun applyHomeBackground() {
        if (!::bgImage.isInitialized) return
        val item = HomeBackground.selected(prefs)
        val key = item?.prefValue ?: ""
        if (key == appliedBgKey) {
            try { if (item?.kind == HomeBackground.Kind.VIDEO) bgPlayer?.start() } catch (_: Exception) { }
            return
        }
        appliedBgKey = key
        releaseBackgroundPlayer()
        if (item == null) {
            bgImage.visibility = View.GONE
            bgVideo.visibility = View.GONE
            return
        }
        val file = BackgroundStore.mediaFile(this, item)
        if (!BackgroundStore.isCached(this, item)) {
            bgImage.visibility = View.GONE
            bgVideo.visibility = View.GONE
            Thread(
                {
                    if (BackgroundStore.ensure(this, item)) {
                        runOnUiThread {
                            appliedBgKey = null
                            applyHomeBackground()
                        }
                    }
                },
                "launchbox-bg-fetch"
            ).start()
            return
        }
        when (item.kind) {
            HomeBackground.Kind.IMAGE -> {
                bgVideo.visibility = View.GONE
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                if (bmp != null) {
                    bgImage.setImageBitmap(bmp)
                    bgImage.visibility = View.VISIBLE
                } else {
                    bgImage.visibility = View.GONE
                }
            }
            HomeBackground.Kind.VIDEO -> {
                bgImage.visibility = View.GONE
                bgVideo.visibility = View.VISIBLE
                startBackgroundVideo(file.absolutePath)
            }
        }
    }

    private fun startBackgroundVideo(path: String) {
        try {
            val player = MediaPlayer()
            player.setDataSource(path)
            player.isLooping = true
            player.setVolume(0f, 0f)
            player.setOnVideoSizeChangedListener { _, _, _ -> fitVideo() }
            player.setOnPreparedListener { p ->
                bgSurface?.let { p.setSurface(it) }
                p.start()
                fitVideo()
            }
            player.setOnErrorListener { _, _, _ ->
                bgVideo.visibility = View.GONE
                true
            }
            bgPlayer = player
            bgSurface?.let { player.setSurface(it) }
            player.prepareAsync()
        } catch (_: Exception) {
            bgVideo.visibility = View.GONE
        }
    }

    private fun fitVideo() {
        val player = bgPlayer ?: return
        val vw = player.videoWidth
        val vh = player.videoHeight
        if (vw <= 0 || vh <= 0 || bgVideo.width <= 0 || bgVideo.height <= 0) return
        val scale = maxOf(bgVideo.width.toFloat() / vw, bgVideo.height.toFloat() / vh)
        val matrix = Matrix()
        matrix.setScale(scale, scale)
        matrix.postTranslate(
            (bgVideo.width - vw * scale) / 2f,
            (bgVideo.height - vh * scale) / 2f
        )
        bgVideo.setTransform(matrix)
    }

    private fun releaseBackgroundPlayer() {
        try { bgPlayer?.reset() } catch (_: Exception) { }
        try { bgPlayer?.release() } catch (_: Exception) { }
        bgPlayer = null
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
        // Follow the device's 12/24h setting (the Google home-screen setting on
        // Android TV), updated live each 30s tick — no app-level pref.
        val fmt = if (DateFormat.is24HourFormat(this)) "HH:mm" else "hh:mm a"
        clockText.text = SimpleDateFormat(fmt, Locale.getDefault()).format(Date())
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
package com.launchbox.brand

import android.content.Context
import android.graphics.Typeface
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.launchbox.tv.R

/**
 * Google Sans brand typeface access (Google TV visual identity guidelines:
 * "The primary way to express the brand is through use of the font, Google Sans").
 *
 * The theme (Theme.LaunchBox) already sets this family as the app default for
 * XML-inflated views. Views built programmatically (leanback Presenter
 * `TextView(context)` in [com.launchbox.tv.ui.launcher.LauncherActivity]) do
 * NOT inherit that on minSdk 24, so they must be wired explicitly — use
 * [apply] after constructing the view.
 *
 * Font assets: res/font/google_sans_{regular,bold}.ttf (static instances,
 * SIL OFL — res/raw/ofl_googlesans.txt).
 */
object BrandFont {

    /** Google Sans Regular (weight 400). */
    fun regular(context: Context): Typeface =
        ResourcesCompat.getFont(context, R.font.google_sans_regular)!!

    /** Google Sans Bold (weight 700). */
    fun bold(context: Context): Typeface =
        ResourcesCompat.getFont(context, R.font.google_sans_bold)!!

    /** Apply Google Sans (regular by default) to a programmatically built TextView. */
    fun apply(context: Context, textView: TextView, bold: Boolean = false) {
        textView.typeface = if (bold) bold(context) else regular(context)
    }
}

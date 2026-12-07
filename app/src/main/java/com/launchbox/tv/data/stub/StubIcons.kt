package com.launchbox.tv.data.stub

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable

/**
 * In-memory fake-icon factory for Phase-2 stubs.
 *
 * Letters are rendered onto a diagonal two-stop gradient into a [BitmapDrawable].
 * No PNG assets, no disk I/O, no third-party image library (all forbidden in Phase 2).
 *
 * PHASE 3: unused at runtime — real repositories take their bitmaps from
 *  PackageManager. Intentionally retained in-tree for regression comparison
 *  and test harnesses (see [com.launchbox.LaunchBoxApp]).
 */
object StubIcons {

    /** Render a distinct letter-icon tile (192px) for [letter] over a [c1]→[c2] gradient. */
    fun tile(letter: Char, c1: Int, c2: Int): BitmapDrawable? {
        return try {
            val size = 192
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, size.toFloat(), size.toFloat(),
                    c1, c2, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), bg)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = size * 0.58f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fm = paint.fontMetrics
            val cy = size / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText(letter.toString(), size / 2f, cy, paint)
            @Suppress("DEPRECATION") // 1-arg ctor: no Resources available in this stateless object
            val d = BitmapDrawable(bmp)
            d.mutate()
            d
        } catch (_: Throwable) {
            null
        }
    }
}

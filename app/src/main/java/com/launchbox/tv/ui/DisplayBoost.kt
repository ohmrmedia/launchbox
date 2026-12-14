package com.launchbox.tv.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import android.view.WindowManager
import kotlin.math.max

/**
 * Use the box's HDMI / RAM without packing 4K files in the APK.
 *
 *  - Ask the window for the highest advertised display mode (4K when the
 *    platform exposes it; this Onn reports a 3840×2160 stable size even
 *    when app buffers stay 1080p).
 *  - Decode stills to a 4K cover (or 1080p on low-RAM devices) from the
 *    GitHub / bundled source, never a full 6K bitmap.
 */
object DisplayBoost {

    const val UHD_W = 3840
    const val UHD_H = 2160
    const val FHD_W = 1920
    const val FHD_H = 1080

    fun apply(activity: Activity) {
        try {
            val display = if (Build.VERSION.SDK_INT >= 30) activity.display else {
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay
            } ?: return
            val best = display.supportedModes.maxByOrNull {
                it.physicalWidth.toLong() * it.physicalHeight
            } ?: return
            val attrs = activity.window.attributes
            if (attrs.preferredDisplayModeId != best.modeId) {
                attrs.preferredDisplayModeId = best.modeId
                activity.window.attributes = attrs
                Log.i(TAG, "preferredDisplayMode ${best.physicalWidth}x${best.physicalHeight} @${best.refreshRate}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "preferredDisplayMode skipped", e)
        }
        try {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        } catch (_: Exception) { }
    }

    fun isLowRam(context: Context): Boolean = try {
        context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
    } catch (_: Exception) {
        false
    }

    /** Cover size for stills / video quality: UHD on 3 GB boxes, FHD on low-RAM. */
    fun mediaPixels(context: Context): Pair<Int, Int> {
        if (isLowRam(context)) return FHD_W to FHD_H
        var w = UHD_W
        var h = UHD_H
        try {
            val dm = context.resources.displayMetrics
            w = max(w, dm.widthPixels)
            h = max(h, dm.heightPixels)
            val display = (context as? Activity)?.let {
                if (Build.VERSION.SDK_INT >= 30) it.display else {
                    @Suppress("DEPRECATION")
                    it.windowManager.defaultDisplay
                }
            }
            if (display != null) {
                for (m in display.supportedModes) {
                    w = max(w, m.physicalWidth)
                    h = max(h, m.physicalHeight)
                }
            }
        } catch (_: Exception) { }
        return w.coerceAtMost(UHD_W) to h.coerceAtMost(UHD_H)
    }

    fun decodeBackground(context: Context, item: HomeBackground.Item): Bitmap? {
        val (tw, th) = mediaPixels(context)
        val bundled = BackgroundStore.bundledPath(context, item)
        if (bundled != null) return decodeAsset(context, bundled, tw, th)
        if (!BackgroundStore.ensure(context, item)) return null
        return decodeFile(BackgroundStore.mediaFile(context, item).absolutePath, tw, th)
    }

    fun decodeFile(path: String, targetW: Int, targetH: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val sampled = BitmapFactory.decodeFile(path, decodeOpts(bounds, targetW, targetH))
        scaleToCover(sampled, targetW, targetH)
    } catch (e: Exception) {
        Log.w(TAG, "decodeFile failed $path", e)
        null
    }

    fun decodeAsset(context: Context, asset: String, targetW: Int, targetH: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.assets.open(asset).use { BitmapFactory.decodeStream(it, null, bounds) }
        val sampled = context.assets.open(asset).use {
            BitmapFactory.decodeStream(it, null, decodeOpts(bounds, targetW, targetH))
        }
        scaleToCover(sampled, targetW, targetH)
    } catch (e: Exception) {
        Log.w(TAG, "decodeAsset failed $asset", e)
        null
    }

    private fun decodeOpts(bounds: BitmapFactory.Options, targetW: Int, targetH: Int): BitmapFactory.Options {
        var sample = 1
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW > 0 && srcH > 0) {
            while (srcW / (sample * 2) >= targetW && srcH / (sample * 2) >= targetH) {
                sample *= 2
            }
        }
        return BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
    }

    private fun scaleToCover(src: Bitmap?, targetW: Int, targetH: Int): Bitmap? {
        if (src == null || src.isRecycled) return null
        if (targetW <= 0 || targetH <= 0) return src
        if (src.width <= targetW && src.height <= targetH) return src
        val scale = max(targetW.toFloat() / src.width, targetH.toFloat() / src.height)
        if (scale >= 0.98f) return src
        val nw = (src.width * scale).toInt().coerceAtLeast(1)
        val nh = (src.height * scale).toInt().coerceAtLeast(1)
        return try {
            val out = Bitmap.createScaledBitmap(src, nw, nh, true)
            if (out != src) src.recycle()
            out
        } catch (e: Exception) {
            Log.w(TAG, "scaleToCover failed", e)
            src
        }
    }

    private const val TAG = "DisplayBoost"
}

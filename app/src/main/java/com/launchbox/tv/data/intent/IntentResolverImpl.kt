package com.launchbox.tv.data.intent

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import com.launchbox.tv.R
import com.launchbox.tv.data.IntentResolver
import com.launchbox.tv.data.home.GOOGLE_TV_PACKAGE

/**
 * Phase-2 REAL implementation of [IntentResolver] (platform intents only, no new deps).
 *
 * Every entry point is fully guarded: ActivityNotFoundException /
 * SecurityException (and any other Throwable) are caught, logged, and surfaced
 * with a short Toast — the launcher UI must never crash on a resolver miss.
 *
 * Assumptions (Phase 4 verifies on-device):
 *  - Gemini resolution FIRST targets the on-box Gemini: Google TV builds ship
 *    Gemini inside the system launcher [GOOGLE_TV_PACKAGE] (launcherx),
 *    opened via its https://tv.google.com/gemini/chat deep link / chat
 *    component — verified 2026-12-07 on JUSA2637002565. Only then does it
 *    try the standalone [GEMINI_CANDIDATES], then fall back to Play Store.
 *  - Google TV launcher package is [GOOGLE_TV_PACKAGE] (from data.home).
 */
class IntentResolverImpl(private val context: Context) : IntentResolver {

    /** Phase-3: presence check so the launcher can guard the Gemini menu item. */
    override fun isGeminiInstalled(): Boolean =
        onBoxGeminiPresent() ||
            GEMINI_CANDIDATES.any { candidate ->
                try {
                    context.packageManager.getLaunchIntentForPackage(candidate) != null
                } catch (e: Exception) {
                    false
                }
            }

    /** Phase-3: Continue-watching / video deep links; chain must end at Play Store. */
    override fun openUri(uri: String): Boolean {
        if (uri.isBlank()) {
            return openPlayStore()
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No activity for URI; falling back to Play Store: $uri", e)
            return openPlayStore()
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException opening URI", e)
            toast(R.string.toast_open_failed, uri)
            return false
        } catch (e: Exception) {
            Log.w(TAG, "openUri failed", e)
            toast(R.string.toast_open_failed, uri)
            return false
        }
    }

    override fun openGemini() {
        // 1) On-box Gemini (the installed instance): Google TV/Android TV
        //    builds carry Gemini inside the system launcher, not as an app.
        if (openOnBoxGemini()) {
            return
        }
        // 2) Standalone Gemini apps (other form factors / older installs).
        for (candidate in GEMINI_CANDIDATES) {
            try {
                val launch = context.packageManager.getLaunchIntentForPackage(candidate)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    return
                }
                Log.d(TAG, "Gemini candidate not installed: $candidate")
            } catch (e: ActivityNotFoundException) {
                Log.d(TAG, "Gemini candidate not installed: $candidate", e)
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException for Gemini candidate $candidate", e)
            }
        }
        // No candidate installed — contract: toast + Play Store fallback.
        toast(R.string.toast_gemini_missing)
        openPlayStore()
    }

    private fun openOnBoxGemini(): Boolean {
        // Ladder: official deep link (stable, filter-backed entry — the one
        // verified on-device) → direct chat component (works even if the URL
        // filter is ever gated). Either hit = success.
        if (resolves(geminiTvDeepLinkIntent()) && startOnBoxIntent(geminiTvDeepLinkIntent())) {
            return true
        }
        if (geminiComponentPresent() && startOnBoxIntent(geminiTvComponentIntent())) {
            return true
        }
        Log.d(TAG, "No on-box Gemini available")
        return false
    }

    private fun geminiTvDeepLinkIntent(): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(GEMINI_TV_DEEPLINK)).setPackage(GOOGLE_TV_PACKAGE)

    private fun geminiTvComponentIntent(): Intent =
        Intent().setClassName(GOOGLE_TV_PACKAGE, GEMINI_CHAT_ACTIVITY)

    private fun onBoxGeminiPresent(): Boolean =
        resolves(geminiTvDeepLinkIntent()) || geminiComponentPresent()

    /** Chat component present in the launcher package (NameNotFoundException if absent). */
    private fun geminiComponentPresent(): Boolean = try {
        // getActivityInfo throws when the component is missing; it never returns null.
        context.packageManager.getActivityInfo(
            android.content.ComponentName(GOOGLE_TV_PACKAGE, GEMINI_CHAT_ACTIVITY), 0
        )
        true
    } catch (e: Exception) {
        false
    }

    /** resolveActivity guard so a non-resolving intent never throws. */
    private fun resolves(intent: Intent): Boolean = try {
        context.packageManager.resolveActivity(intent, 0) != null
    } catch (e: Exception) {
        false
    }

    /** Fully guarded startActivity for an on-box Gemini intent. */
    private fun startOnBoxIntent(intent: Intent): Boolean = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        Log.d(TAG, "Gemini on-box intent failed to launch", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "SecurityException launching on-box Gemini intent", e)
        false
    } catch (e: Exception) {
        Log.w(TAG, "Unexpected error launching on-box Gemini intent", e)
        false
    }

    override fun openPlayStore(): Boolean {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(MARKET_BASE))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return true
        } catch (e: ActivityNotFoundException) {
            Log.d(TAG, "market:// not handled; falling back to web store")
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException opening market://", e)
            toast(R.string.toast_open_failed, context.getString(R.string.tile_play_store))
            return false
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(WEB_STORE_BASE))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Web store also unavailable", e)
            toast(R.string.toast_open_failed, context.getString(R.string.tile_play_store))
            return false
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException opening web store", e)
            toast(R.string.toast_open_failed, context.getString(R.string.tile_play_store))
            return false
        }
    }

    override fun openGoogleTv() {
        try {
            val intent = context.packageManager.getLaunchIntentForPackage(GOOGLE_TV_PACKAGE)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return
            }
            Log.w(TAG, "Google TV launcher not installed")
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Google TV launcher not installed", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException launching Google TV", e)
        }
        toast(R.string.toast_gtv_missing)
    }

    override fun openAppDetails(packageName: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        } catch (e: ActivityNotFoundException) {
            Log.d(TAG, "market://details not handled; falling back to web")
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException opening market details", e)
        }
        try {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("$WEB_DETAILS_BASE?id=$packageName")
            )
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Web app details also unavailable", e)
            toast(R.string.toast_open_failed, packageName)
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException opening web details", e)
            toast(R.string.toast_open_failed, packageName)
        }
    }

    private fun toast(resId: Int, vararg args: Any?) {
        try {
            val text = if (args.isNotEmpty()) {
                context.getString(resId, *args.map { a -> a?.toString() ?: "" }.toTypedArray())
            } else {
                context.getString(resId)
            }
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Log.w(TAG, "Toast failed (never crash)", t)
        }
    }

    companion object {
        private const val TAG = "IntentResolver"

        /**
         * On-box Gemini (Google TV builds): Gemini ships INSIDE the system
         * launcher; these target that installed instance (verified 2026-12-07).
         */
        private const val GEMINI_TV_DEEPLINK = "https://tv.google.com/gemini/chat"
        private const val GEMINI_CHAT_ACTIVITY =
            "com.google.android.apps.tv.launcherx.gemini.chat.ChatActivity"

        /** Standalone Gemini app packages, tried after the on-box instance. */
        val GEMINI_CANDIDATES = listOf(
            "com.google.android.apps.gemini",
            "com.google.android.apps.googleassistant"
        )

        /** Play Store ladder: market:// scheme, then the web store. */
        private const val MARKET_BASE = "market://"
        private const val WEB_STORE_BASE = "https://play.google.com/store"
        private const val WEB_DETAILS_BASE = "https://play.google.com/store/apps/details"
    }
}

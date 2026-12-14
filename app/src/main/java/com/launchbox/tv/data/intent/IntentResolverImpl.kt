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
 * Assumptions (on-device):
 *  - The remote mic is AtvRemote BLE hold-to-talk. onSearchRequested must
 *    return true without starting assist, or a SEARCH tap races Katniss
 *    before the remote audio stream exists.
 *  - Katniss VoiceAssistTrampoline and launcherx ChatActivity reject this
 *    package as untrusted. The Gemini/mic tile uses RecognizerIntent.
 */
class IntentResolverImpl(private val context: Context) : IntentResolver {

    /** Phase-3: presence check so the launcher can guard the Gemini menu item. */
    override fun isGeminiInstalled(): Boolean =
        resolves(geminiChatIntent()) ||
            resolves(assistIntent()) ||
            geminiComponentPresent() ||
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
        // Do not call SearchManager.launchAssist here: without a held remote
        // HTT stream Katniss logs "no audio stream available" and hides.
        if (startGeminiDeepLink()) return
        if (startGeminiChat()) return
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
        toast(R.string.toast_gemini_missing)
        openPlayStore()
    }

    override fun openVoiceAssist() {
        if (startGeminiDeepLink()) return
        if (startGeminiChat()) return
        toast(R.string.toast_gemini_missing)
    }

    private fun startGeminiChat(): Boolean {
        if (resolves(geminiChatIntent()) && startOnBoxIntent(geminiChatIntent())) return true
        val explicit = Intent(GEMINI_CHAT_ACTION)
            .addCategory(Intent.CATEGORY_DEFAULT)
            .setClassName(GOOGLE_TV_PACKAGE, GEMINI_CHAT_ACTIVITY)
        if (geminiComponentPresent() && startOnBoxIntent(explicit)) return true
        Log.d(TAG, "Gemini chat not available")
        return false
    }

    private fun startGeminiDeepLink(): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(GEMINI_TV_DEEPLINK))
            .setPackage(GOOGLE_TV_PACKAGE)
        if (resolves(intent) && startOnBoxIntent(intent)) return true
        Log.d(TAG, "Gemini deep link not available")
        return false
    }

    private fun geminiChatIntent(): Intent =
        Intent(GEMINI_CHAT_ACTION)
            .addCategory(Intent.CATEGORY_DEFAULT)
            .setPackage(GOOGLE_TV_PACKAGE)

    private fun assistIntent(): Intent =
        Intent(Intent.ACTION_ASSIST).addCategory(Intent.CATEGORY_DEFAULT)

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
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        )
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
            val intent = context.packageManager.getLeanbackLaunchIntentForPackage(GOOGLE_TV_PACKAGE)
                ?: context.packageManager.getLaunchIntentForPackage(GOOGLE_TV_PACKAGE)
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

        private const val GEMINI_TV_DEEPLINK = "https://tv.google.com/gemini/chat"
        private const val GEMINI_CHAT_ACTION = "android.apps.tv.launcherx.GEMINI_CHAT"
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

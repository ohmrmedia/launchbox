package com.launchbox.tv.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONArray
import java.io.File

/**
 * Sideload updates from GitHub Releases — not from a git branch.
 *
 * CI ([.github/workflows/release-apk.yml]) builds an APK on push to `main`
 * and attaches `launchbox.apk` to a release tagged `v{versionCode}`.
 * The box queries the Releases API, compares [versionCode], downloads, and
 * hands the APK to the system installer (the user still confirms).
 */
object AppUpdate {

    const val REPO = "ohmrmedia/launchbox"
    const val ASSET = "launchbox.apk"
    private const val RELEASES =
        "https://api.github.com/repos/$REPO/releases?per_page=20"

    data class Remote(
        val versionCode: Int,
        val versionName: String,
        val downloadUrl: String
    )

    fun installedCode(context: Context): Int =
        try {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else {
                @Suppress("DEPRECATION")
                info.versionCode
            }
        } catch (_: Exception) {
            0
        }

    fun installedName(context: Context): String =
        try {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName ?: ""
        } catch (_: Exception) {
            ""
        }

    /** Off the main thread. Highest versionCode that has a [ASSET] attachment. */
    fun query(context: Context): Remote? {
        val body = BackgroundStore.fetchText(
            RELEASES,
            context,
            accept = "application/vnd.github+json"
        ) ?: return null
        return parse(body)
    }

    fun parse(body: String): Remote? {
        val arr = JSONArray(body)
        var best: Remote? = null
        for (i in 0 until arr.length()) {
            val rel = arr.getJSONObject(i)
            if (rel.optBoolean("draft") || rel.optBoolean("prerelease")) continue
            val assets = rel.optJSONArray("assets") ?: continue
            var url: String? = null
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                if (a.optString("name") == ASSET) {
                    val api = a.optString("url")
                    val browser = a.optString("browser_download_url")
                    url = if (api.isNotBlank()) api else browser
                    break
                }
            }
            if (url.isNullOrBlank()) continue
            val code = parseCode(rel.optString("tag_name"))
            if (code <= 0) continue
            val name = rel.optString("name").ifBlank { rel.optString("tag_name") }
            if (best == null || code > best.versionCode) {
                best = Remote(code, name, url)
            }
        }
        return best
    }

    fun downloadApk(context: Context, remote: Remote): File? {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val dest = File(dir, ASSET)
        val ok = BackgroundStore.fetchTo(
            remote.downloadUrl,
            dest,
            context,
            accept = "application/octet-stream"
        )
        return if (ok && dest.length() > 0L) dest else null
    }

    fun install(activity: Activity, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            try {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")
                    )
                )
            } catch (_: Exception) {
                return false
            }
            return false
        }
        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apk
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            activity.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Tag is `v{versionCode}` (see the release workflow). */
    fun parseCode(tag: String): Int {
        val t = tag.trim().removePrefix("v").removePrefix("V")
        return t.toIntOrNull() ?: 0
    }
}

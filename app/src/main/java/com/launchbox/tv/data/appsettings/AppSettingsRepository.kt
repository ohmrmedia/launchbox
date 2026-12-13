package com.launchbox.tv.data.appsettings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.util.Log
import android.widget.Toast
import com.launchbox.tv.R
import com.launchbox.tv.data.FavoritesRepository

/**
 * Phase-6 per-package flags written by the Settings All-Apps inspector and
 * read by the home grid / Continue Watching ribbon.
 *
 * Hidden and Continue-Watching membership are stored in
 * [PREFS_FILE] as ';'-separated package lists. Favorite state is delegated
 * to [FavoritesRepository] so the existing pin store stays the source of
 * truth.
 */
interface AppSettingsRepository {
    fun isFavorite(packageName: String): Boolean
    fun setFavorite(packageName: String, on: Boolean)
    fun isHidden(packageName: String): Boolean
    fun setHidden(packageName: String, on: Boolean)
    fun isContinueEnabled(packageName: String): Boolean
    fun setContinueEnabled(packageName: String, on: Boolean)
    fun canUninstall(packageName: String): Boolean
    fun uninstall(activity: Activity, packageName: String): Boolean
}

class AppSettingsRepositoryImpl(
    private val context: Context,
    private val favorites: FavoritesRepository
) : AppSettingsRepository {

    override fun isFavorite(packageName: String): Boolean =
        favorites.isFavorite(packageName)

    override fun setFavorite(packageName: String, on: Boolean) {
        if (packageName.isBlank()) return
        if (on != favorites.isFavorite(packageName)) {
            favorites.toggleFavorite(packageName)
        }
    }

    override fun isHidden(packageName: String): Boolean =
        packageName in readSet(KEY_HIDDEN)

    override fun setHidden(packageName: String, on: Boolean) {
        writeFlag(KEY_HIDDEN, packageName, on)
    }

    override fun isContinueEnabled(packageName: String): Boolean =
        packageName in readSet(KEY_CONTINUE)

    override fun setContinueEnabled(packageName: String, on: Boolean) {
        writeFlag(KEY_CONTINUE, packageName, on)
    }

    override fun canUninstall(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        return try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            val flags = info.flags
            (flags and ApplicationInfo.FLAG_SYSTEM) == 0
        } catch (e: Exception) {
            false
        }
    }

    override fun uninstall(activity: Activity, packageName: String): Boolean {
        if (!canUninstall(packageName)) {
            Toast.makeText(activity, R.string.toast_uninstall_system, Toast.LENGTH_SHORT).show()
            return false
        }
        return try {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            activity.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "uninstall failed for $packageName", e)
            Toast.makeText(activity, R.string.toast_uninstall_failed, Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun readSet(key: String): Set<String> =
        prefs().getString(key, "")
            .orEmpty()
            .split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    private fun writeFlag(key: String, packageName: String, on: Boolean) {
        if (packageName.isBlank()) return
        val next = readSet(key).toMutableSet()
        if (on) next.add(packageName) else next.remove(packageName)
        prefs().edit().putString(key, next.joinToString(";")).apply()
    }

    private fun prefs() = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    companion object {
        const val PREFS_FILE = "launchbox_app_settings"
        const val KEY_HIDDEN = "hidden"
        const val KEY_CONTINUE = "continue"
        private const val TAG = "AppSettings"
    }
}

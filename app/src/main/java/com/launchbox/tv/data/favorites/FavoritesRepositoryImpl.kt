package com.launchbox.tv.data.favorites

import android.content.Context
import android.util.Log
import com.launchbox.tv.data.AppEntry
import com.launchbox.tv.data.AppsRepository
import com.launchbox.tv.data.FavoritesRepository

/**
 * Phase-3 REAL [FavoritesRepository]: persists pinned favorites in private
 * SharedPreferences ("launchbox_favorites", key "pinned") as a
 * ';'-separated list of "packageName|displayName" tokens.
 *
 *  - [loadFavorites] re-resolves each token against the live [appsRepository]
 *    grid so icons/labels stay fresh; unknown packages still render (name is
 *    remembered) with a null icon, and [launchSafe] on them simply fails with
 *    a real toast — no crash, no phantom success.
 *  - [isFavorite] / [toggleFavorite] are the UI's contract for the favorite
 *    heart/plus affordance.
 */
class FavoritesRepositoryImpl(
    private val context: Context,
    private val appsRepository: AppsRepository
) : FavoritesRepository {

    override fun loadFavorites(): List<AppEntry> {
        val tokens = readTokens()
        if (tokens.isEmpty()) return emptyList()
        val live = try { appsRepository.loadAppsForSettings() } catch (e: Exception) { emptyList() }
        val byPackage = live.associateBy { it.packageName }
        return tokens.map { token ->
            val (pkg, rememberedName) = splitToken(token)
            byPackage[pkg]
                ?: AppEntry(
                    packageName = pkg,
                    displayName = rememberedName.ifBlank { pkg },
                    iconDrawableOrUrl = null,
                    source = SOURCE
                )
        }
    }

    override fun toggleFavorite(packageName: String) {
        if (packageName.isBlank()) return
        val current = readTokens()
        val idx = current.indexOfFirst { splitToken(it).first == packageName }
        val next = if (idx >= 0) {
            current.toMutableList().apply { removeAt(idx) }
        } else {
            val live = try { appsRepository.loadAppsForSettings() } catch (e: Exception) { emptyList() }
            val displayName = live.firstOrNull { it.packageName == packageName }?.displayName ?: packageName
            current + "$packageName|$displayName"
        }
        writeTokens(next)
        Log.d(TAG, "toggleFavorite(${packageName}) -> ${next.size} pinned")
    }

    override fun isFavorite(packageName: String): Boolean =
        packageName.isNotBlank() && readTokens().any { splitToken(it).first == packageName }

    private fun readTokens(): List<String> =
        prefs().getString(PREF, "")!!.split(";")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun writeTokens(tokens: List<String>) {
        prefs().edit().putString(PREF, tokens.joinToString(";")).apply()
    }

    private fun splitToken(token: String): Pair<String, String> {
        val cut = token.indexOf('|')
        return if (cut <= 0) token to ""
        else token.substring(0, cut) to token.substring(cut + 1)
    }

    private fun prefs() = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    private companion object {
        const val TAG = "FavoritesRepository"
        const val PREFS_FILE = "launchbox_favorites"
        const val PREF = "pinned"
        const val SOURCE = "favorites_persist"
    }
}

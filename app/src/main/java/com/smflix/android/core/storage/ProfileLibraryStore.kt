package com.smflix.android.core.storage

import android.content.SharedPreferences

/**
 * Persists profile-scoped watchlist and watched-title state.
 *
 * Existing SharedPreferences names and profile-key normalization are preserved.
 * The legacy unscoped watchlist key is read only for Main Profile and copied
 * into its profile-scoped key, matching the previous migration behavior.
 */
object ProfileLibraryStore {
    private fun profileKey(base: String, profileName: String): String =
        base + "_" + profileName.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")

    fun readWatchlistTitles(
        preferences: SharedPreferences,
        profileName: String,
        defaultTitles: Set<String> = emptySet()
    ): Set<String> {
        val key = profileKey("watchlist_titles", profileName)
        val legacy = if (profileName == "Main Profile") {
            preferences.getStringSet("watchlist_titles", null)
        } else null
        val titles = preferences.getStringSet(key, legacy) ?: defaultTitles
        if (!preferences.contains(key)) {
            preferences.edit().putStringSet(key, titles.toSet()).apply()
        }
        return titles.toSet()
    }

    fun writeWatchlistTitles(
        preferences: SharedPreferences,
        profileName: String,
        titles: Set<String>
    ) {
        preferences.edit().putStringSet(profileKey("watchlist_titles", profileName), titles.toSet()).apply()
    }

    fun readWatchedTitles(preferences: SharedPreferences, profileName: String): Set<String> =
        preferences.getStringSet(profileKey("watched_titles", profileName), emptySet())?.toSet() ?: emptySet()

    fun writeWatchedTitles(
        preferences: SharedPreferences,
        profileName: String,
        titles: Set<String>
    ) {
        preferences.edit().putStringSet(profileKey("watched_titles", profileName), titles.toSet()).apply()
    }
}

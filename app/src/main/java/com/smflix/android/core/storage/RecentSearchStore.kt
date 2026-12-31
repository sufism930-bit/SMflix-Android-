package com.smflix.android.core.storage

import android.content.SharedPreferences

/**
 * Persists profile-scoped recent search history.
 *
 * Keeps the existing SharedPreferences file, newline-delimited format,
 * profile key normalization, Main Profile legacy fallback, and 8-item limit.
 */
object RecentSearchStore {
    private const val MAX_RECENT_SEARCHES = 8
    private const val LEGACY_KEY = "recent_searches"

    private fun profileKey(profileName: String): String =
        "recent_searches_" + profileName.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_")

    fun read(preferences: SharedPreferences, profileName: String): List<String> {
        val key = profileKey(profileName)
        val legacy = if (profileName == "Main Profile") {
            preferences.getString(LEGACY_KEY, "")
        } else ""
        val stored = preferences.getString(key, legacy ?: "") ?: ""
        val searches = stored.split("\n").filter { it.isNotBlank() }.take(MAX_RECENT_SEARCHES)

        // Copy legacy Main Profile history once, without deleting the old key.
        if (profileName == "Main Profile" && !preferences.contains(key) && stored.isNotBlank()) {
            preferences.edit().putString(key, stored).apply()
        }
        return searches
    }

    fun record(
        preferences: SharedPreferences,
        profileName: String,
        current: List<String>,
        rawQuery: String
    ): List<String> {
        val term = rawQuery.trim()
        if (term.isEmpty()) return current.take(MAX_RECENT_SEARCHES)

        val updated = current
            .filterNot { it.equals(term, ignoreCase = true) }
            .let { listOf(term) + it }
            .take(MAX_RECENT_SEARCHES)
        preferences.edit().putString(profileKey(profileName), updated.joinToString("\n")).apply()
        return updated
    }

    fun clear(preferences: SharedPreferences, profileName: String) {
        // Store an empty scoped value instead of removing it, so legacy Main
        // Profile history cannot reappear on the next app launch.
        preferences.edit().putString(profileKey(profileName), "").apply()
    }

    internal fun recordInMemory(current: List<String>, rawQuery: String): List<String> {
        val term = rawQuery.trim()
        if (term.isEmpty()) return current.take(MAX_RECENT_SEARCHES)
        return (listOf(term) + current.filterNot { it.equals(term, ignoreCase = true) })
            .take(MAX_RECENT_SEARCHES)
    }
}

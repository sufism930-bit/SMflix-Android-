package com.smflix.android.core.storage

import android.content.SharedPreferences

/**
 * Owns playback resume-position persistence.
 *
 * The legacy preference file and key format are intentionally retained so existing
 * resume positions remain readable after the architecture migration.
 */
object PlaybackProgressStore {
    private fun key(mediaId: String) = "resume_position_$mediaId"

    fun read(preferences: SharedPreferences, mediaId: String): Long =
        preferences.getLong(key(mediaId), 0L)

    fun save(preferences: SharedPreferences, mediaId: String, positionMs: Long) {
        if (mediaId.isBlank() || positionMs <= 0L) return
        preferences.edit().putLong(key(mediaId), positionMs).apply()
    }

    fun clear(preferences: SharedPreferences, mediaId: String) {
        if (mediaId.isBlank()) return
        preferences.edit().remove(key(mediaId)).apply()
    }
}

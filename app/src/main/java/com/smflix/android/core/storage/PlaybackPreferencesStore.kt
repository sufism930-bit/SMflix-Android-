package com.smflix.android.core.storage

import android.content.SharedPreferences

/**
 * Owns persisted player preferences while retaining the two legacy preference
 * files and every existing key/default for upgrade compatibility.
 */
object PlaybackPreferencesStore {
    fun readSpeed(playback: SharedPreferences): Float = playback.getFloat("speed", 1f)
    fun writeSpeed(playback: SharedPreferences, value: Float) { playback.edit().putFloat("speed", value).apply() }

    fun readQuality(settings: SharedPreferences): String = settings.getString("playback_quality", "Auto") ?: "Auto"
    fun writeQuality(settings: SharedPreferences, value: String) { settings.edit().putString("playback_quality", value).apply() }

    fun readAspect(playback: SharedPreferences): String = playback.getString("aspect", "Fit") ?: "Fit"
    fun writeAspect(playback: SharedPreferences, value: String) { playback.edit().putString("aspect", value).apply() }

    fun readSubtitleSize(settings: SharedPreferences): Float =
        subtitleSizeForLabel(settings.getString("subtitle_size", "Medium"))

    internal fun subtitleSizeForLabel(label: String?): Float = when (label) {
        "Small" -> 14f
        "Large" -> 22f
        "Extra large" -> 26f
        else -> 18f
    }

    internal fun subtitleSizeLabel(value: Float): String = when {
        value < 16f -> "Small"
        value < 20f -> "Medium"
        value < 24f -> "Large"
        else -> "Extra large"
    }

    fun writeSubtitleSize(playback: SharedPreferences, settings: SharedPreferences, value: Float) {
        playback.edit().putFloat("subtitle_size", value).apply()
        settings.edit().putString("subtitle_size", subtitleSizeLabel(value)).apply()
    }

    fun readAudioLanguage(settings: SharedPreferences): String = settings.getString("audio_language", "English") ?: "English"
    fun readPreferOriginalAudio(settings: SharedPreferences): Boolean = settings.getBoolean("prefer_original_audio", false)
    fun readSubtitleLanguage(settings: SharedPreferences): String = settings.getString("subtitle_language", "Off") ?: "Off"

    fun readGestures(playback: SharedPreferences): Boolean = playback.getBoolean("gestures", true)
    fun writeGestures(playback: SharedPreferences, value: Boolean) { playback.edit().putBoolean("gestures", value).apply() }

    fun readPictureInPicture(settings: SharedPreferences): Boolean = settings.getBoolean("picture_in_picture", true)
    fun writePictureInPicture(settings: SharedPreferences, value: Boolean) { settings.edit().putBoolean("picture_in_picture", value).apply() }

    fun readResumeEnabled(settings: SharedPreferences): Boolean = settings.getBoolean("resume_position", true)
    fun writeResumeEnabled(settings: SharedPreferences, value: Boolean) { settings.edit().putBoolean("resume_position", value).apply() }

    fun readDataSaver(settings: SharedPreferences): Boolean = settings.getBoolean("playback_data_saver", false)
    fun writeDataSaver(settings: SharedPreferences, value: Boolean) { settings.edit().putBoolean("playback_data_saver", value).apply() }

    fun readKeepAwake(playback: SharedPreferences): Boolean = playback.getBoolean("keep_awake", true)
    fun writeKeepAwake(playback: SharedPreferences, value: Boolean) { playback.edit().putBoolean("keep_awake", value).apply() }

    fun readRepeat(playback: SharedPreferences): Boolean = playback.getBoolean("loop_video", false)
    fun writeRepeat(playback: SharedPreferences, value: Boolean) { playback.edit().putBoolean("loop_video", value).apply() }
}

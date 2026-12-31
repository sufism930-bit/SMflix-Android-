package com.smflix.android.core.storage

import android.content.SharedPreferences

/**
 * Typed access to app-wide settings stored in the existing SharedPreferences file.
 *
 * Preference names and defaults intentionally match the legacy implementation so
 * upgrades retain the user's current settings without a migration or reset.
 */
object AppSettingsStore {
    fun readFontScale(preferences: SharedPreferences): Float =
        fontScaleFor(preferences.getString("accessibility_font_scale", "1.0×"))

    internal fun fontScaleFor(value: String?): Float = when (value) {
        "0.9×" -> 0.9f
        "1.05×" -> 1.05f
        "1.1×" -> 1.1f
        "1.15×" -> 1.15f
        else -> 1.0f
    }

    fun readReduceMotion(preferences: SharedPreferences): Boolean =
        preferences.getBoolean("reduce_animations", false)

    fun readHighContrast(preferences: SharedPreferences): Boolean =
        preferences.getString("accessibility_contrast", "Standard") == "High contrast"

    fun readActiveProfile(preferences: SharedPreferences): String =
        preferences.getString("active_profile", "Main Profile") ?: "Main Profile"

    fun readDarkAppearance(preferences: SharedPreferences): Boolean =
        preferences.getBoolean("dark_appearance", true)

    fun readHeroAutoplay(preferences: SharedPreferences): Boolean =
        preferences.getBoolean("hero_autoplay", true)

    fun readHapticIntensity(preferences: SharedPreferences): String =
        preferences.getString("haptic_intensity", "Strong") ?: "Strong"

    fun readRefreshRate(preferences: SharedPreferences): String =
        preferences.getString("refresh_rate", "Auto") ?: "Auto"

    fun readLogoTheme(preferences: SharedPreferences): String =
        preferences.getString("logo_theme", "Burgundy") ?: "Burgundy"

    fun writeActiveProfile(preferences: SharedPreferences, value: String) {
        preferences.edit().putString("active_profile", value).apply()
    }

    fun writeDarkAppearance(preferences: SharedPreferences, value: Boolean) {
        preferences.edit().putBoolean("dark_appearance", value).apply()
    }

    fun writeHeroAutoplay(preferences: SharedPreferences, value: Boolean) {
        preferences.edit().putBoolean("hero_autoplay", value).apply()
    }

    fun writeHapticIntensity(preferences: SharedPreferences, value: String) {
        preferences.edit().putString("haptic_intensity", value).apply()
    }

    fun writeRefreshRate(preferences: SharedPreferences, value: String) {
        preferences.edit().putString("refresh_rate", value).apply()
    }

    fun writeLogoTheme(preferences: SharedPreferences, value: String) {
        preferences.edit().putString("logo_theme", value).apply()
    }
}

package com.smflix.android

import android.content.SharedPreferences
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Local Content Rating PIN storage and verification.
 *
 * The PIN is never persisted in plaintext. Failed-attempt state is stored in
 * the same private preferences file so restarting the app does not reset lockout.
 */
internal object ContentRatingPin {
    private const val HASH_KEY = "rating_pin_hash"
    private const val SALT_KEY = "rating_pin_salt"
    private const val FAILURE_COUNT_KEY = "rating_pin_failure_count"
    private const val LOCK_UNTIL_KEY = "rating_pin_lock_until"
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val MAX_FAILURES = 5
    private const val LOCKOUT_MILLIS = 30_000L

    fun isConfigured(prefs: SharedPreferences): Boolean =
        !prefs.getString(HASH_KEY, null).isNullOrBlank() &&
            !prefs.getString(SALT_KEY, null).isNullOrBlank()

    fun save(prefs: SharedPreferences, pin: String) {
        require(pin.length in 4..8 && pin.all(Char::isDigit)) { "PIN must contain 4–8 digits" }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val hash = derive(pin, salt)
        prefs.edit()
            .putString(SALT_KEY, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(HASH_KEY, Base64.encodeToString(hash, Base64.NO_WRAP))
            .remove(FAILURE_COUNT_KEY)
            .remove(LOCK_UNTIL_KEY)
            .apply()
    }

    fun verify(prefs: SharedPreferences, pin: String): Boolean {
        if (lockoutRemainingSeconds(prefs) > 0 || !isConfigured(prefs)) return false
        return try {
            val salt = Base64.decode(prefs.getString(SALT_KEY, null), Base64.NO_WRAP)
            val expected = Base64.decode(prefs.getString(HASH_KEY, null), Base64.NO_WRAP)
            MessageDigest.isEqual(expected, derive(pin, salt))
        } catch (_: Exception) {
            false
        }
    }

    fun recordFailure(prefs: SharedPreferences): Int {
        val remaining = lockoutRemainingSeconds(prefs)
        if (remaining > 0) return remaining
        val failures = prefs.getInt(FAILURE_COUNT_KEY, 0) + 1
        return if (failures >= MAX_FAILURES) {
            prefs.edit()
                .putInt(FAILURE_COUNT_KEY, 0)
                .putLong(LOCK_UNTIL_KEY, System.currentTimeMillis() + LOCKOUT_MILLIS)
                .apply()
            (LOCKOUT_MILLIS / 1_000L).toInt()
        } else {
            prefs.edit().putInt(FAILURE_COUNT_KEY, failures).apply()
            0
        }
    }

    fun lockoutRemainingSeconds(prefs: SharedPreferences): Int {
        val remainingMillis = prefs.getLong(LOCK_UNTIL_KEY, 0L) - System.currentTimeMillis()
        if (remainingMillis <= 0L) {
            if (prefs.contains(LOCK_UNTIL_KEY)) prefs.edit().remove(LOCK_UNTIL_KEY).apply()
            return 0
        }
        return ((remainingMillis + 999L) / 1_000L).toInt()
    }

    fun clearFailures(prefs: SharedPreferences) {
        prefs.edit().remove(FAILURE_COUNT_KEY).remove(LOCK_UNTIL_KEY).apply()
    }

    fun clear(prefs: SharedPreferences) {
        prefs.edit()
            .remove(HASH_KEY)
            .remove(SALT_KEY)
            .remove(FAILURE_COUNT_KEY)
            .remove(LOCK_UNTIL_KEY)
            .apply()
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

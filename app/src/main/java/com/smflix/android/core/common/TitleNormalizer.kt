package com.smflix.android.core.common

/**
 * Produces a stable comparison key for catalogue titles.
 *
 * Keeps the existing SMflix matching rule: lowercase and remove every
 * character outside ASCII letters and digits.
 */
object TitleNormalizer {
    fun normalizedKey(value: String): String =
        value.lowercase().replace(Regex("[^a-z0-9]"), "")
}

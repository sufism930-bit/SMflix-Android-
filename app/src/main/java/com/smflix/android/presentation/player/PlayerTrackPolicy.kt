package com.smflix.android.presentation.player

import java.util.Locale

/** Language matching shared by audio and subtitle preference selection. */
internal object PlayerTrackPolicy {
    fun matchesPreferredLanguage(
        languageTag: String?,
        label: String,
        preferredLanguage: String
    ): Boolean {
        val preferred = preferredLanguage.trim()
        if (preferred.isBlank()) return false

        val preferredCode = when (preferred.lowercase(Locale.ROOT)) {
            "english" -> "en"
            "hindi" -> "hi"
            else -> Locale.forLanguageTag(preferred).language
        }.takeIf { it.isNotBlank() && !it.equals("und", true) }

        val trackCode = languageTag
            ?.takeIf { it.isNotBlank() && !it.equals("und", true) }
            ?.let { Locale.forLanguageTag(it).language }
            ?.takeIf { it.isNotBlank() && !it.equals("und", true) }

        if (trackCode != null && preferredCode != null) {
            return trackCode.equals(preferredCode, ignoreCase = true)
        }

        return Regex("(^|[^\\p{L}])${Regex.escape(preferred)}([^\\p{L}]|$)", RegexOption.IGNORE_CASE)
            .containsMatchIn(label)
    }
}

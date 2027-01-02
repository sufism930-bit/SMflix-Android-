package com.smflix.android.addons

/** Canonical metadata rules for providers implementing Nuvio's getStreams contract. */
internal object NuvioProviderContract {
    fun mediaType(smflixType: String): String =
        when (smflixType.trim().lowercase()) {
            "series", "show", "tv" -> "tv"
            else -> "movie"
        }

    fun season(value: Int?): Int = value?.takeIf { it > 0 } ?: 1

    fun episode(value: Int?): Int = value?.takeIf { it > 0 } ?: 1
}

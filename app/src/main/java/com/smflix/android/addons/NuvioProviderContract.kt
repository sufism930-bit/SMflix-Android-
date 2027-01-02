package com.smflix.android.addons

import org.json.JSONObject

/** Canonical metadata rules for providers implementing Nuvio's getStreams contract. */
internal object NuvioProviderContract {
    fun mediaType(smflixType: String): String =
        when (smflixType.trim().lowercase()) {
            "series", "show", "tv" -> "tv"
            else -> "movie"
        }

    fun season(value: Int?): Int = value?.takeIf { it > 0 } ?: 1

    fun episode(value: Int?): Int = value?.takeIf { it > 0 } ?: 1

    fun metadata(
        title: String,
        year: String,
        smflixType: String,
        externalId: String,
        season: Int? = null,
        episode: Int? = null
    ): JSONObject = JSONObject()
        .put("title", title)
        .put("year", year)
        .put("type", mediaType(smflixType))
        .put("contract", "nuvio")
        .put("season", season(season))
        .put("episode", episode(episode))
        .put("userConfig", JSONObject())
        .put("externalId", externalId)
        .put("tmdbId", externalId)
}

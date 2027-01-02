package com.smflix.android.addons

import org.json.JSONArray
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

    /** Builds the exact host-to-runtime argument envelope used by SMflix's Nuvio adapter. */
    fun arguments(
        title: String,
        year: String,
        smflixType: String,
        externalId: String,
        providerId: String,
        providerVersion: String,
        season: Int? = null,
        episode: Int? = null,
        userConfig: JSONObject = JSONObject()
    ): JSONArray {
        val metadata = metadata(title, year, smflixType, externalId, season, episode)
            .put("providerId", providerId)
            .put("providerVersion", providerVersion)
            .put("userConfig", JSONObject(userConfig.toString()))
        return JSONArray()
            .put(externalId)
            .put(smflixType.trim().lowercase())
            .put(metadata)
    }
}

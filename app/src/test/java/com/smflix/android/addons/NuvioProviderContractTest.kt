package com.smflix.android.addons

import org.junit.Assert.assertEquals
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertTrue
import org.junit.Test

class NuvioProviderContractTest {
    @Test
    fun mapsSmflixSeriesToNuvioTvAndMoviesToMovie() {
        assertEquals("tv", NuvioProviderContract.mediaType("series"))
        assertEquals("tv", NuvioProviderContract.mediaType("SHOW"))
        assertEquals("tv", NuvioProviderContract.mediaType("tv"))
        assertEquals("movie", NuvioProviderContract.mediaType("movie"))
    }

    @Test
    fun buildsNuvioMetadataWithTmdbIdentityAndExpectedMediaType() {
        val metadata = NuvioProviderContract.metadata(
            title = "Example Series",
            year = "2026",
            smflixType = "series",
            externalId = "12345"
        )
        assertEquals("Example Series", metadata.getString("title"))
        assertEquals("2026", metadata.getString("year"))
        assertEquals("tv", metadata.getString("type"))
        assertEquals("nuvio", metadata.getString("contract"))
        assertEquals("12345", metadata.getString("tmdbId"))
        assertEquals(1, metadata.getInt("season"))
        assertEquals(1, metadata.getInt("episode"))
        assertTrue(metadata.getJSONObject("userConfig").length() == 0)
    }

    @Test
    fun defaultsMissingOrInvalidEpisodeNumbersToFirstEpisode() {
        assertEquals(1, NuvioProviderContract.season(null))
        assertEquals(1, NuvioProviderContract.episode(null))
        assertEquals(1, NuvioProviderContract.season(0))
        assertEquals(1, NuvioProviderContract.episode(-1))
        assertEquals(3, NuvioProviderContract.season(3))
        assertEquals(8, NuvioProviderContract.episode(8))
    }

    @Test
    fun buildsStableGetStreamsEnvelopeWithProviderIdentityAndEpisodeDefaults() {
        val args = NuvioProviderContract.arguments(
            title = "Example Series",
            year = "2026",
            smflixType = "SERIES",
            externalId = "12345",
            providerId = "cb-meowtv",
            providerVersion = "2.4.1"
        )
        assertEquals(3, args.length())
        assertEquals("12345", args.getString(0))
        assertEquals("series", args.getString(1))
        val metadata = args.getJSONObject(2)
        assertEquals("tv", metadata.getString("type"))
        assertEquals("nuvio", metadata.getString("contract"))
        assertEquals("cb-meowtv", metadata.getString("providerId"))
        assertEquals("2.4.1", metadata.getString("providerVersion"))
        assertEquals(1, metadata.getInt("season"))
        assertEquals(1, metadata.getInt("episode"))
    }

    @Test
    fun preservesExplicitEpisodeAndUserConfigurationInEnvelope() {
        val config = JSONObject().put("language", "en").put("quality", "1080p")
        val args = NuvioProviderContract.arguments(
            title = "Example Series",
            year = "2026",
            smflixType = "series",
            externalId = "12345",
            providerId = "cb-example",
            providerVersion = "1.0.0",
            season = 2,
            episode = 7,
            userConfig = config
        )
        val metadata = args.getJSONObject(2)
        assertEquals(2, metadata.getInt("season"))
        assertEquals(7, metadata.getInt("episode"))
        assertEquals("en", metadata.getJSONObject("userConfig").getString("language"))
        assertEquals("1080p", metadata.getJSONObject("userConfig").getString("quality"))
    }

}

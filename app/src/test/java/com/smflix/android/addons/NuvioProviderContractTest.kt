package com.smflix.android.addons

import org.junit.Assert.assertEquals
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
    fun defaultsMissingOrInvalidEpisodeNumbersToFirstEpisode() {
        assertEquals(1, NuvioProviderContract.season(null))
        assertEquals(1, NuvioProviderContract.episode(null))
        assertEquals(1, NuvioProviderContract.season(0))
        assertEquals(1, NuvioProviderContract.episode(-1))
        assertEquals(3, NuvioProviderContract.season(3))
        assertEquals(8, NuvioProviderContract.episode(8))
    }
}

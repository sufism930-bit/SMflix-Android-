package com.smflix.android

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class AnimePlaybackRoutingTest {
    private fun film(
        type: String,
        source: String = "AniList",
        id: String = "12345",
        season: Int? = null,
        episode: Int? = null
    ) = Film(
        title = "Sample Anime",
        type = type,
        year = "2026",
        tint = androidx.compose.ui.graphics.Color(Color.BLACK),
        description = "Test fixture",
        source = source,
        externalId = id,
        seasonNumber = season,
        episodeNumber = episode
    )

    @Test
    fun episodicAnimeUsesTvMetadataLookupButAnimeMoviesUseMovieLookup() {
        assertEquals(true, isEpisodicFilm(film("ANIME • SERIES")))
        assertEquals(false, isEpisodicFilm(film("ANIME • MOVIE")))
        assertEquals(true, isEpisodicFilm(film("SERIES • TMDB", "TMDB", "77")))
    }

    @Test
    fun animeSeriesUseSeriesManifestTypeAndAnimeMoviesUseMovieType() {
        assertEquals("series", resolveStreamProviderContentType(film("ANIME • SERIES")))
        assertEquals("series", resolveStreamProviderContentType(film("ANIME • ANILIST")))
        assertEquals("movie", resolveStreamProviderContentType(film("ANIME • MOVIE")))
        assertEquals("series", resolveStreamProviderContentType(film("ANIME • SERIES", season = 1, episode = 4)))
    }

    @Test
    fun animeSeriesLookupKeepsNamespacedParentIdUntilEpisodeIsSelected() {
        val series = film("ANIME • SERIES")
        assertEquals("anilist:12345", resolveEpisodeAwareLookupId(series))
        assertEquals("anilist:12345:1:7", resolveEpisodeAwareLookupId(series.copy(seasonNumber = 1, episodeNumber = 7)))
    }

    @Test
    fun ordinarySeriesAndMoviesKeepTheirProviderTypes() {
        assertEquals("series", resolveStreamProviderContentType(film("SERIES • TMDB", "TMDB", "77")))
        assertEquals("movie", resolveStreamProviderContentType(film("MOVIE • TMDB", "TMDB", "88")))
    }

    @Test
    fun animeEpisodeLookupUsesNamespacedIdAndSeasonEpisodeSuffix() {
        val selectedEpisode = film("ANIME • SERIES", season = 1, episode = 7)
        assertEquals("anilist:12345:1:7", resolveEpisodeAwareLookupId(selectedEpisode))
    }

    @Test
    fun episodeLookupSuffixIsAddedToResolvedImdbId() {
        val selectedEpisode = film("SERIES • TMDB", source = "TMDB", id = "987", season = 2, episode = 3)
        assertEquals("tt1234567:2:3", resolveEpisodeAwareLookupId(selectedEpisode, "tt1234567"))
    }

    @Test
    fun catalogIntegrationSkipsDisabledAndNonCatalogProviders() {
        val catalogProvider = ExtensionEngine.Provider(
            id = "catalog",
            name = "Catalog",
            version = "1",
            url = "https://catalog.example/manifest.json",
            format = ExtensionEngine.Format.MANIFEST,
            categories = setOf(ExtensionEngine.Category.CATALOGS)
        )
        val streamOnlyProvider = catalogProvider.copy(
            id = "stream-only",
            categories = setOf(ExtensionEngine.Category.STREAMS)
        )
        val disabledCatalogProvider = catalogProvider.copy(id = "disabled", enabled = false)

        assertEquals(
            listOf("catalog"),
            catalogEligibleManifestProviders(listOf(streamOnlyProvider, disabledCatalogProvider, catalogProvider))
                .map { it.id }
        )
    }
}

package com.smflix.android.addons

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestAddonParserTest {
    @Test
    fun parsesManifestResourcesTypesAndPrefixes() {
        val manifest = ManifestAddonParser.parseManifest(JSONObject(
            """{"id":"org.example.hyper","name":"Hyper","version":"1.2.3","resources":["stream",{"name":"meta"}],"types":["movie","series"],"idPrefixes":["tt"],"catalogs":[{"id":"top","type":"movie","name":"Top"}]}"""
        ))
        assertEquals("org.example.hyper", manifest.id)
        assertEquals(listOf("stream", "meta"), manifest.resources)
        assertEquals(listOf("movie", "series"), manifest.types)
        assertEquals(listOf("tt"), manifest.idPrefixes)
        assertEquals("top", manifest.catalogs.single().id)
        assertTrue(manifest.supportsResource("stream", "movie", "tt123"))
        assertFalse(manifest.supportsResource("stream", "channel", "tt123"))
    }

    @Test
    fun parsesResourceSpecificTypesAndPrefixes() {
        val manifest = ManifestAddonParser.parseManifest(JSONObject(
            """{"id":"org.example","name":"Example","version":"1","types":["movie","series"],"idPrefixes":["tt"],"resources":[{"name":"stream","types":["series"],"idPrefixes":["tt1"]},{"name":"meta","types":["movie"]}]}"""
        ))
        assertTrue(manifest.supportsResource("stream", "series", "tt123"))
        assertFalse(manifest.supportsResource("stream", "movie", "tt123"))
        assertFalse(manifest.supportsResource("stream", "series", "xx123"))
        assertTrue(manifest.supportsResource("meta", "movie", "anything"))
    }

    @Test
    fun parsesCatalogExtrasBehaviorHintsAndLogoUrl() {
        val manifest = ManifestAddonParser.parseManifest(JSONObject(
            """{"id":"org.example","name":"Example","version":"1","description":"Demo","types":["movie"],"resources":["catalog"],"logo":"/logo.png","behaviorHints":{"configurable":true,"configurationRequired":true,"adult":false,"p2p":true},"catalogs":[{"id":"search","type":"movie","extra":[{"name":"search","isRequired":true,"options":["one","two"],"optionsLimit":2,"default":"one"}],"extraRequired":["search"],"showInHome":false}]}"""
        ), "https://addons.example/path/manifest.json")
        assertEquals("Demo", manifest.description)
        assertEquals("https://addons.example/logo.png", manifest.logo)
        assertTrue(manifest.behaviorHints.configurable)
        assertTrue(manifest.behaviorHints.configurationRequired)
        assertTrue(manifest.behaviorHints.p2p)
        val catalog = manifest.catalogs.single()
        assertEquals(listOf("search"), catalog.extraRequired)
        assertEquals(false, catalog.showInHome)
        assertEquals("one", catalog.extra.single().defaultValue)
        assertEquals(2, catalog.extra.single().optionsLimit)
        assertNull(catalog.extra.single().defaultValue?.takeIf { it.isBlank() })
    }

    @Test
    fun buildsCatalogEndpointWithDeclaredExtrasAndPagination() {
        assertEquals(
            "https://addon.example/catalog/movie/top.skip=100.genre=Action.json",
            ManifestAddonParser.catalogEndpoint(
                "https://addon.example/manifest.json", "movie", "top", 2,
                mapOf("genre" to "Action")
            )
        )
    }

    @Test
    fun parsesCatalogResponseItems() {
        val items=ManifestAddonParser.parseCatalogItems(JSONObject(
            """{"metas":[{"id":"tt123","type":"movie","name":"Example Film","poster":"https://img.example/p.jpg","year":"2024","genre":["Drama"],"imdbRating":"8.1"}]}"""
        ))
        assertEquals(1,items.size)
        assertEquals("tt123",items.single().id)
        assertEquals("Example Film",items.single().title)
        assertEquals(2024,items.single().releaseYear)
        assertEquals(listOf("Drama"),items.single().genres)
    }

    @Test
    fun mergesDirectAndStremioProxyRequestHeaders() {
        val streams = ManifestAddonParser.parseStreams(JSONObject(
            """{"streams":[{"url":"https://cdn.example/video.m3u8","name":"1080p","type":"hls","headers":{"Origin":"https://site.example","User-Agent":"SMflix"},"behaviorHints":{"proxyHeaders":{"request":{"Referer":"https://site.example/watch","User-Agent":"ProviderUA"}}}}]}"""
        ))
        val stream = streams.single()
        assertEquals("https://site.example", stream.headers["Origin"])
        assertEquals("https://site.example/watch", stream.headers["Referer"])
        assertEquals("ProviderUA", stream.headers["User-Agent"])
        assertEquals("hls", stream.type)
    }

    @Test
    fun buildsEpisodeQualifiedSeriesEndpointWithDefaults() {
        assertEquals(
            "https://addon.example/stream/series/tt1234567:1:1.json",
            ManifestAddonParser.streamEndpoint("https://addon.example/manifest.json", "series", "tt1234567")
        )
    }

    @Test
    fun ignoresMalformedNonHttpStreamEntries() {
        val streams = ManifestAddonParser.parseStreams(JSONObject(
            """{"streams":[{"url":"javascript:alert(1)"},{"url":"https://cdn.example/a.mp4"}]}"""
        ))
        assertEquals(1, streams.size)
        assertTrue(streams.single().url.startsWith("https://"))
    }
}

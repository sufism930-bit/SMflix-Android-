package com.smflix.android.addons

import org.json.JSONObject
import org.junit.Assert.assertEquals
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
            ManifestAddonParser.streamEndpoint(
                "https://addon.example/manifest.json", "series", "tt1234567"
            )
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

package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class UniversalProviderEngineTest {
    @Test
    fun sharedManifestDetectorClassifiesManifestShapesWithoutEngineCoupling() {
        assertTrue(StremioManifestDetector.isManifestPayload(
            "https://example.com/addon/manifest.json",
            JSONObject()
        ))
        assertTrue(StremioManifestDetector.isManifestPayload(
            "https://example.com/addon",
            JSONObject("""{"id":"catalog-addon","catalogs":[{"type":"movie"}]}""")
        ))
        assertTrue(StremioManifestDetector.isManifestPayload(
            "https://example.com/addon",
            JSONObject("""{"id":"stream-addon","resources":["stream"]}""")
        ))
    }

    @Test
    fun directMediaExtensionsAreRecognizedWithoutNetworkAccess() {
        listOf("https://media.example/video.mp4", "https://media.example/master.m3u8",
            "https://media.example/video.mpd", "https://media.example/channel.m3u")
            .forEach { assertTrue(UniversalProviderEngine.isDirectMedia(it)) }
    }

    @Test
    fun directMediaDetectionDoesNotFetchMediaBody() {
        val result = UniversalProviderEngine.testUrl("https://8.8.8.8/movie.mp4")
        assertEquals(UniversalProviderEngine.Kind.DIRECT_MEDIA, result.kind)
    }

    @Test
    fun playlistParserResolvesAbsoluteAndRelativeEntries() {
        val playlist = """#EXTM3U
#EXTINF:-1,Absolute
https://8.8.8.8/a.m3u8
#EXTINF:-1,Relative
../streams/b.m3u8
"""
        val streams = UniversalProviderEngine.parsePlaylist(playlist, "https://8.8.8.8/lists/main.m3u")
        assertEquals(2, streams.size)
        assertEquals("Absolute", streams[0].title)
        assertEquals("https://8.8.8.8/streams/b.m3u8", streams[1].url)
    }

    @Test(expected = IllegalArgumentException::class)
    fun privateNetworkMediaUrlsAreRejected() {
        UniversalProviderEngine.validateRemoteUrl("http://127.0.0.1/private.mp4")
    }

    @Test
    fun playlistParserSkipsLoopbackTargets() {
        val playlist = """#EXTM3U
#EXTINF:-1,Unsafe
http://127.0.0.1/private.m3u8
"""
        val streams = UniversalProviderEngine.parsePlaylist(playlist, "https://8.8.8.8/list.m3u")
        assertTrue(streams.isEmpty())
    }

    @Test
    fun playlistParserSkipsCommentsAndNonHttpTargets() {
        val playlist = """#EXTM3U
#EXTINF:-1,Valid
https://8.8.8.8/live.m3u8
javascript:alert(1)
"""
        val streams = UniversalProviderEngine.parsePlaylist(playlist, "https://8.8.8.8/list.m3u")
        assertEquals(1, streams.size)
        assertTrue(streams.single().url.startsWith("https://"))
    }
    @Test
    fun playlistContractApiPreservesNormalizedStreamData() {
        val playlist = """#EXTM3U
#EXTINF:-1,Contract item
https://8.8.8.8/contract.m3u8
"""
        val streams = UniversalProviderEngine.parsePlaylistContracts(playlist, "https://8.8.8.8/list.m3u")
        assertEquals(1, streams.size)
        assertEquals("Contract item", streams.single().title)
        assertEquals("https://8.8.8.8/contract.m3u8", streams.single().url)
        assertEquals("HLS", streams.single().type)
        assertEquals(streams.single(), com.smflix.android.data.addons.AddonRuntimeMappers.run {
            UniversalProviderEngine.parsePlaylist(playlist, "https://8.8.8.8/list.m3u").single().toContract()
        })
    }

    @Test
    fun restStreamsCanBeConsumedAsNeutralContracts() {
        val payload = JSONObject().put("streams", org.json.JSONArray().put(
            JSONObject()
                .put("name", "REST provider")
                .put("title", "Film")
                .put("url", "https://8.8.8.8/film.mpd")
                .put("quality", "1080p")
        ))
        val stream = UniversalProviderEngine.mapRestStreamContracts(payload, "Fallback").single()
        assertEquals("REST provider", stream.name)
        assertEquals("Film", stream.title)
        assertEquals("DASH", stream.type)
        assertEquals("1080p", stream.quality)
    }

    @Test
    fun providerHealthAndDiagnosticsExposeNeutralSnapshots() {
        UniversalProviderEngine.clearDiagnostics()
        UniversalProviderEngine.record("contract-provider", true, 3000, "ignored")
        val health = UniversalProviderEngine.healthContract("contract-provider")
        val diagnostic = UniversalProviderEngine.diagnosticsContracts().first { it.provider == "contract-provider" }
        assertEquals(com.smflix.android.domain.addons.AddonHealthStatus.SLOW, health.status)
        assertEquals(1, health.successCount)
        assertEquals(1, health.totalChecks)
        assertEquals("SUCCESS", diagnostic.level)
    }


    @Test
    fun normalizedStreamsUseNeutralSubtitleContractsWithoutExtensionModels() {
        val subtitle = com.smflix.android.domain.addons.AddonSubtitle(
            id = "en",
            url = "https://8.8.8.8/subtitles/en.vtt",
            language = "en",
            label = "English"
        )
        val stream = UniversalProviderEngine.NormalizedStream(
            name = "Neutral",
            title = "Film",
            url = "https://8.8.8.8/film.m3u8",
            type = "HLS",
            subtitles = listOf(subtitle)
        )
        val contract = com.smflix.android.data.addons.AddonRuntimeMappers.run { stream.toContract() }
        assertEquals(subtitle, contract.subtitles.single())
        val legacy = com.smflix.android.data.addons.AddonRuntimeMappers.run { contract.toUniversalModel() }
        assertEquals(subtitle, legacy.subtitles.single())
    }

}

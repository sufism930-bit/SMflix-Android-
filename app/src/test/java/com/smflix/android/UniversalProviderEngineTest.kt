package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalProviderEngineTest {
    @Test
    fun addonHttpMetadataIsAddedToTheSharedDiagnosticsBufferWithoutArbitraryHeaderText() {
        UniversalProviderEngine.clearDiagnostics()
        UniversalProviderEngine.setDiagnosticsEnabled(true)

        UniversalProviderEngine.recordAddonHttpDiagnostic(
            "GET", 403, "text/html; charset=UTF-8", 512
        )
        val entry = UniversalProviderEngine.diagnostics().first()
        assertEquals("SMflixAddonHTTP", entry.provider)
        assertEquals("INFO", entry.level)
        assertEquals(
            "method=GET status=403 contentType=text/html; charset=UTF-8 bodyBytes=512",
            entry.reason
        )

        UniversalProviderEngine.recordAddonHttpDiagnostic(
            "GET", 200, "text/html; token=should-not-appear", 12
        )
        assertTrue(UniversalProviderEngine.diagnostics().first().reason.contains("contentType=unknown"))
        assertFalse(UniversalProviderEngine.diagnostics().first().reason.contains("token"))
    }

    @Test
    fun textPlainHttpDiagnosticIncludesOnlySafeHeaderNames() {
        UniversalProviderEngine.clearDiagnostics()
        UniversalProviderEngine.setDiagnosticsEnabled(true)

        UniversalProviderEngine.recordAddonHttpDiagnostic(
            "GET", 200, "text/plain; charset=utf-8", 1025,
            "textPlainCheck=plain-text-response requestHeaderNames=accept,user-agent responseHeaderNames=content-type"
        )
        val reason = UniversalProviderEngine.diagnostics().first().reason
        assertTrue(reason.contains("textPlainCheck=plain-text-response"))
        assertTrue(reason.contains("requestHeaderNames=accept,user-agent"))
        assertFalse(reason.contains("Authorization"))
        assertFalse(reason.contains("secret"))
    }

    @Test
    fun validatedRemoteUrlReturnsTheValidatedHttpUrlInsteadOfUnit() {
        val validated = UniversalProviderEngine.validateRemoteUrl("https://8.8.8.8/movie.mp4")
        assertEquals("https://8.8.8.8/movie.mp4", validated.toExternalForm())
        assertTrue(validated.protocol == "http" || validated.protocol == "https")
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
}

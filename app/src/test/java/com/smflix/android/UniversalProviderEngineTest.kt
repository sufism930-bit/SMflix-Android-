package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalProviderEngineTest {
    @Test
    fun directMediaExtensionsAreRecognizedWithoutNetworkAccess() {
        listOf("https://media.example/video.mp4", "https://media.example/master.m3u8",
            "https://media.example/video.mpd", "https://media.example/channel.m3u")
            .forEach { assertTrue(UniversalProviderEngine.isDirectMedia(it)) }
    }

    @Test
    fun directMediaDetectionDoesNotFetchMediaBody() {
        val result = UniversalProviderEngine.testUrl("https://media.example/movie.mp4")
        assertEquals(UniversalProviderEngine.Kind.DIRECT_MEDIA, result.kind)
    }

    @Test
    fun playlistParserResolvesAbsoluteAndRelativeEntries() {
        val playlist = """#EXTM3U
#EXTINF:-1,Absolute
https://cdn.example/a.m3u8
#EXTINF:-1,Relative
../streams/b.m3u8
"""
        val streams = UniversalProviderEngine.parsePlaylist(playlist, "https://cdn.example/lists/main.m3u")
        assertEquals(2, streams.size)
        assertEquals("Absolute", streams[0].title)
        assertEquals("https://cdn.example/streams/b.m3u8", streams[1].url)
    }

    @Test
    fun playlistParserSkipsCommentsAndNonHttpTargets() {
        val playlist = """#EXTM3U
#EXTINF:-1,Valid
https://cdn.example/live.m3u8
javascript:alert(1)
"""
        val streams = UniversalProviderEngine.parsePlaylist(playlist, "https://cdn.example/list.m3u")
        assertEquals(1, streams.size)
        assertTrue(streams.single().url.startsWith("https://"))
    }
}

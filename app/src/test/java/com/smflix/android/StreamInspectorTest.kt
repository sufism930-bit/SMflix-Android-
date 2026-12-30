package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamInspectorTest {
    @Test fun streamProbeUrlValidationReturnsARealHttpUrl() {
        val validated = UniversalProviderEngine.validateRemoteUrl("https://8.8.8.8/master.m3u8")
        assertEquals("https://8.8.8.8/master.m3u8", validated.toExternalForm())
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            UniversalProviderEngine.validateRemoteUrl("file:///tmp/not-a-stream")
        }
    }

    @Test fun rejectsUnitAndNonHttpStreamUrls() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            validatePlayableStreamUrl("kotlin.Unit")
        }
        val invalid = org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            validatePlayableStreamUrl("file:///storage/video.mp4", "provider='TestProvider', film='Sample', variable=selected.url")
        }
        org.junit.Assert.assertTrue(invalid.message.orEmpty().contains("TestProvider"))
        org.junit.Assert.assertTrue(invalid.message.orEmpty().contains("selected.url"))
        org.junit.Assert.assertEquals("https://cdn.example/movie.mp4",
            validatePlayableStreamUrl(" https://cdn.example/movie.mp4 "))
    }

    @Test fun detectsHlsFromUrlAndMimeType() {
        assertEquals(StreamInspector.Format.HLS,
            StreamInspector.detectFormat("https://cdn.example/video.m3u8?token=x", "application/octet-stream"))
        assertEquals(StreamInspector.Format.HLS,
            StreamInspector.detectFormat("https://cdn.example/play", "application/vnd.apple.mpegurl"))
        assertEquals(StreamInspector.Format.HLS,
            StreamInspector.detectFormat("https://cdn.example/play", "text/plain", "#EXTM3U"))
    }

    @Test fun detectsDashFromUrlAndMimeType() {
        assertEquals(StreamInspector.Format.DASH,
            StreamInspector.detectFormat("https://cdn.example/manifest.mpd", "application/octet-stream"))
        assertEquals(StreamInspector.Format.DASH,
            StreamInspector.detectFormat("https://cdn.example/play", "application/dash+xml"))
    }

    @Test fun detectsDashAfterExtensionlessRedirectWhenOriginalUrlIsPreservedAsHint() {
        assertEquals(StreamInspector.Format.DASH,
            StreamInspector.detectFormat("https://cdn.example/tokenized/stream", "application/octet-stream",
                hint = "DASH https://cdn.example/manifest.mpd"))
    }

    @Test fun detectsProgressiveMp4AndMatroska() {
        assertEquals(StreamInspector.Format.PROGRESSIVE,
            StreamInspector.detectFormat("https://cdn.example/movie.mp4", "video/mp4"))
        assertEquals(StreamInspector.Format.PROGRESSIVE,
            StreamInspector.detectFormat("https://cdn.example/movie.mkv", "application/x-matroska"))
    }

    @Test fun dashDetectionWinsOverMp4QualityHintWhenManifestIsDash() {
        assertEquals(StreamInspector.Format.DASH,
            StreamInspector.detectFormat("https://cdn.example/manifest.mpd", "application/dash+xml", hint = "MP4"))
    }

    @Test fun blocksForwardingCustomHeadersAcrossHostRedirects() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            StreamInspector.validateRedirectHeaderScope(
                "https://origin.example/video.m3u8",
                "https://cdn.example/video.m3u8",
                mapOf("Authorization" to "Bearer secret")
            )
        }
        StreamInspector.validateRedirectHeaderScope(
            "https://origin.example/video.m3u8",
            "https://origin.example/redirected/video.m3u8",
            mapOf("Authorization" to "Bearer secret")
        )
        StreamInspector.validateRedirectHeaderScope(
            "https://origin.example/video.m3u8",
            "https://cdn.example/video.m3u8",
            emptyMap()
        )
    }

    @Test fun detectsHtmlLandingPagesEvenWhenContentTypeIsIncorrect() {
        assertEquals(true, StreamInspector.looksLikeHtml("<!doctype html><html><body>Access denied</body></html>"))
        assertEquals(true, StreamInspector.looksLikeHtml("  <html><head></head><body>Not found</body></html>"))
        assertEquals(false, StreamInspector.looksLikeHtml("#EXTM3U\\n#EXT-X-VERSION:3"))
        assertEquals(false, StreamInspector.looksLikeHtml("<MPD xmlns=\\\"urn:mpeg:dash:schema:mpd:2011\\\"></MPD>"))
    }

    @Test fun mimeTypeWinsOverIncorrectProviderHint() {
        assertEquals(StreamInspector.Format.PROGRESSIVE,
            StreamInspector.detectFormat("https://cdn.example/movie.mp4", "video/mp4", hint = "HLS"))
        assertEquals(StreamInspector.Format.HLS,
            StreamInspector.detectFormat("https://cdn.example/playlist", "application/octet-stream", hint = "HLS"))
    }
}

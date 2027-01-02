package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamInspectorTest {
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

    @Test fun mimeTypeWinsOverIncorrectProviderHint() {
        assertEquals(StreamInspector.Format.PROGRESSIVE,
            StreamInspector.detectFormat("https://cdn.example/movie.mp4", "video/mp4", hint = "HLS"))
        assertEquals(StreamInspector.Format.HLS,
            StreamInspector.detectFormat("https://cdn.example/playlist", "application/octet-stream", hint = "HLS"))
    }
    @Test fun rejectsHtmlPagesEvenWhenServerReturnsHttp200() {
        assertEquals("Server returned an HTML page instead of media",
            StreamInspector.responseRejectionReason(200, "text/html; charset=utf-8",
                "https://cdn.example/watch", "<!doctype html><html><body>blocked</body></html>"))
    }

    @Test fun rejectsJsonAndPlainTextResponses() {
        assertEquals("Server returned JSON instead of media",
            StreamInspector.responseRejectionReason(200, "application/json",
                "https://cdn.example/stream", """{"error":"not found"}"""))
        assertEquals("Server returned plain text instead of media",
            StreamInspector.responseRejectionReason(200, "text/plain",
                "https://cdn.example/stream", "Access denied"))
    }

    @Test fun acceptsHlsDashAndBinaryMediaResponses() {
        assertEquals(null, StreamInspector.responseRejectionReason(200, "application/vnd.apple.mpegurl",
            "https://cdn.example/playlist", "#EXTM3U"))
        assertEquals(null, StreamInspector.responseRejectionReason(200, "application/dash+xml",
            "https://cdn.example/manifest", "<MPD></MPD>"))
        assertEquals(null, StreamInspector.responseRejectionReason(206, "video/mp4",
            "https://cdn.example/video", ""))
        assertEquals(null, StreamInspector.responseRejectionReason(200, "application/octet-stream",
            "https://cdn.example/movie.mp4", ""))
    }

    @Test fun rejectsNonSuccessfulHttpResponsesBeforeInspectingBody() {
        assertEquals("HTTP 403", StreamInspector.responseRejectionReason(403, "video/mp4",
            "https://cdn.example/movie.mp4", ""))
    }

}

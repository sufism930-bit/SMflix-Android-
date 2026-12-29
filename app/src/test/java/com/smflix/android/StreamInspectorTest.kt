package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamInspectorTest {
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

    @Test fun detectsProgressiveMp4AndMatroska() {
        assertEquals(StreamInspector.Format.PROGRESSIVE,
            StreamInspector.detectFormat("https://cdn.example/movie.mp4", "video/mp4"))
        assertEquals(StreamInspector.Format.PROGRESSIVE,
            StreamInspector.detectFormat("https://cdn.example/movie.mkv", "application/x-matroska"))
    }

    @Test fun mimeTypeWinsOverIncorrectProviderHint() {
        assertEquals(StreamInspector.Format.PROGRESSIVE,
            StreamInspector.detectFormat("https://cdn.example/movie.mp4", "video/mp4", hint = "HLS"))
        assertEquals(StreamInspector.Format.HLS,
            StreamInspector.detectFormat("https://cdn.example/playlist", "application/octet-stream", hint = "HLS"))
    }
}

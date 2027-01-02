package com.smflix.android

import androidx.media3.common.MimeTypes
import com.smflix.android.presentation.player.ExternalSubtitlePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalSubtitlePolicyTest {
    @Test
    fun acceptsOnlyHttpAndHttpsUrlsWithoutEmbeddedCredentials() {
        assertTrue(ExternalSubtitlePolicy.isSupportedRemoteUrl("https://cdn.example/subtitle.srt?sig=abc"))
        assertTrue(ExternalSubtitlePolicy.isSupportedRemoteUrl("http://cdn.example/subtitle.vtt"))
        assertFalse(ExternalSubtitlePolicy.isSupportedRemoteUrl("file:///sdcard/subtitle.srt"))
        assertFalse(ExternalSubtitlePolicy.isSupportedRemoteUrl("ftp://cdn.example/subtitle.srt"))
        assertFalse(ExternalSubtitlePolicy.isSupportedRemoteUrl("https://user:pass@cdn.example/subtitle.srt"))
        assertFalse(ExternalSubtitlePolicy.isSupportedRemoteUrl("not a url"))
    }

    @Test
    fun detectsSubtitleFormatFromUrlPathEvenWhenQueryParametersExist() {
        assertEquals(MimeTypes.APPLICATION_SUBRIP, ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/movie.srt?token=abc"))
        assertEquals(MimeTypes.TEXT_VTT, ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/movie.vtt?expires=10"))
        assertEquals(MimeTypes.APPLICATION_TTML, ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/movie.ttml"))
        assertEquals(MimeTypes.APPLICATION_TTML, ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/movie.xml"))
        assertEquals(MimeTypes.TEXT_SSA, ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/movie.ass"))
        assertEquals(MimeTypes.TEXT_SSA, ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/movie.ssa"))
    }

    @Test
    fun declaredMimeTypeSupportsExtensionlessSignedSubtitleUrls() {
        assertEquals(
            MimeTypes.APPLICATION_SUBRIP,
            ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/subtitle?id=42", "application/x-subrip; charset=utf-8")
        )
        assertEquals(
            MimeTypes.APPLICATION_TTML,
            ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/subtitle?id=42", "application/ttml+xml")
        )
        assertEquals(
            MimeTypes.TEXT_VTT,
            ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/subtitle?id=42", "text/webvtt")
        )
    }

    @Test
    fun unknownMimeAndExtensionKeepLegacyWebVttFallback() {
        assertEquals(MimeTypes.TEXT_VTT, ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/subtitle?id=42"))
        assertEquals(MimeTypes.TEXT_VTT, ExternalSubtitlePolicy.mimeTypeFor("https://cdn.example/subtitle.bin", "application/octet-stream"))
    }

    @Test
    fun sanitizesSubtitleHeadersAndRejectsUnsafeFramingOrInjectedValues() {
        val safe = ExternalSubtitlePolicy.sanitizeHeaders(
            mapOf(
                "Authorization" to "Bearer subtitle-token",
                "Cookie" to "subtitle-session=abc",
                "Referer" to "https://subtitle.example/",
                "Host" to "attacker.example",
                "Content-Length" to "100",
                "Bad\\nHeader" to "value",
                "X-Injected" to "value\\r\\nAuthorization: Bearer stolen"
            )
        )
        assertEquals(
            mapOf(
                "Authorization" to "Bearer subtitle-token",
                "Cookie" to "subtitle-session=abc",
                "Referer" to "https://subtitle.example/"
            ),
            safe
        )
    }
}

package com.smflix.android.presentation.player

import androidx.media3.common.MimeTypes
import java.net.URL
import java.util.Locale

/**
 * Validates external subtitle endpoints and resolves an explicit or URL-derived Media3 MIME type.
 * Network access and DNS pinning remain enforced by PolicyHttpDataSource at request time.
 */
internal object ExternalSubtitlePolicy {
    fun isSupportedRemoteUrl(address: String): Boolean {
        val parsed = runCatching { URL(address.trim()) }.getOrNull() ?: return false
        return (parsed.protocol.equals("https", true) || parsed.protocol.equals("http", true)) &&
            parsed.host.isNotBlank() && parsed.userInfo == null
    }

    /**
     * Keep provider-supplied authentication headers scoped to the subtitle URL.
     * Reject hop-by-hop/framing headers and values that could inject extra headers.
     */
    fun sanitizeHeaders(headers: Map<String,String>): Map<String,String> {
        val forbidden = setOf(
            "host", "content-length", "connection", "transfer-encoding", "proxy-connection",
            "keep-alive", "upgrade", "trailer", "te", "proxy-authenticate", "proxy-authorization"
        )
        return headers.entries.asSequence()
            .take(32)
            .filter { (name, value) ->
                name.isNotBlank() && name.length <= 128 &&
                    name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || "!#$%&'*+-.^_`|~".contains(it) } &&
                    name.lowercase(Locale.ROOT) !in forbidden &&
                    value.length <= 4096 && '\r' !in value && '\n' !in value
            }
            .associate { it.key to it.value }
    }

    fun mimeTypeFor(address: String, declaredMimeType: String? = null): String {
        val declared = normalizeDeclaredMimeType(declaredMimeType)
        if (declared != null) return declared

        val path = runCatching { URL(address).path.lowercase(Locale.ROOT) }.getOrDefault("")
        return when {
            path.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
            path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ttml") || path.endsWith(".xml") -> MimeTypes.APPLICATION_TTML
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            else -> MimeTypes.TEXT_VTT
        }
    }

    private fun normalizeDeclaredMimeType(value: String?): String? {
        val mime = value?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        return when (mime) {
            "application/x-subrip", "application/subrip", "text/srt" -> MimeTypes.APPLICATION_SUBRIP
            "text/vtt", "text/webvtt" -> MimeTypes.TEXT_VTT
            "application/ttml+xml", "application/ttml", "text/ttml" -> MimeTypes.APPLICATION_TTML
            "text/x-ssa", "application/x-ass", "text/ssa" -> MimeTypes.TEXT_SSA
            else -> null
        }
    }
}

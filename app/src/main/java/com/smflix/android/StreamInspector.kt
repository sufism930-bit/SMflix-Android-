package com.smflix.android

import com.smflix.android.core.network.RemoteHttpPolicy
import java.net.URL
import java.util.Locale

internal object StreamInspector {
    enum class Format { HLS, DASH, PROGRESSIVE }

    data class Result(
        val format: Format,
        val httpStatus: Int,
        val contentType: String,
        val finalUrl: String
    ) {
        val formatLabel: String get() = when (format) {
            Format.HLS -> "HLS"
            Format.DASH -> "DASH"
            Format.PROGRESSIVE -> "MP4 / Progressive"
        }
    }

    fun inspect(url: String, headers: Map<String, String>, hint: String = ""): Result {
        val response = RemoteHttpPolicy.getBytePrefix(
            address = url,
            headers = headers,
            rangeHeader = "bytes=0-1023",
            connectTimeoutMs = 10_000,
            readTimeoutMs = 10_000,
            maxBytes = 1024,
            maxRedirects = 5
        )
        val contentType = response.contentType.lowercase(Locale.ROOT)
        val prefix = response.bodyPrefix.toString(Charsets.UTF_8)
            .trimStart().take(256).lowercase(Locale.ROOT)
        val format = detectFormat(response.finalUrl, contentType, prefix, hint)
        return Result(
            format,
            response.statusCode,
            contentType.ifBlank { "unknown" },
            response.finalUrl
        )
    }

    internal fun detectFormat(url: String, contentType: String, bodyPrefix: String = "", hint: String = ""): Format {
        val path = runCatching { URL(url).path.lowercase(Locale.ROOT) }
            .getOrDefault(url.substringBefore('?').lowercase(Locale.ROOT))
        val mime = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        val body = bodyPrefix.trimStart().lowercase(Locale.ROOT)
        val hlsMime = mime in setOf(
            "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl"
        )
        val dashBody = body.startsWith("<") && body.contains("<mpd")
        return when {
            path.endsWith(".m3u8") || hlsMime || body.startsWith("#extm3u") -> Format.HLS
            path.endsWith(".mpd") || mime == "application/dash+xml" || dashBody -> Format.DASH
            path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".mkv") ||
                mime.startsWith("video/") || mime == "application/mp4" ||
                mime == "application/x-matroska" -> Format.PROGRESSIVE
            hint.contains("HLS", true) -> Format.HLS
            hint.contains("DASH", true) -> Format.DASH
            else -> Format.PROGRESSIVE
        }
    }

    fun diagnostic(streamName: String, result: Result): String =
        "$streamName • HTTP ${result.httpStatus} • Content-Type: ${result.contentType} • ${result.formatLabel}"
}

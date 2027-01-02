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
        val finalUrl: String,
        val isPlayableResponse: Boolean,
        val rejectionReason: String? = null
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
        val rejection = responseRejectionReason(response.statusCode, contentType, response.finalUrl, prefix)
        return Result(
            format,
            response.statusCode,
            contentType.ifBlank { "unknown" },
            response.finalUrl,
            rejection == null,
            rejection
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

    /** Rejects successful HTTP responses that contain a web page, JSON, or plain text instead of media. */
    internal fun responseRejectionReason(statusCode: Int, contentType: String, url: String, bodyPrefix: String = ""): String? {
        if (statusCode !in 200..299) return "HTTP $statusCode"
        val mime = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        val body = bodyPrefix.trimStart().lowercase(Locale.ROOT)
        val format = detectFormat(url, mime, body)
        val recognizedManifest = format == Format.HLS && (mime.contains("mpegurl") || body.startsWith("#extm3u") || url.substringBefore('?').endsWith(".m3u8", true)) ||
            format == Format.DASH && (mime == "application/dash+xml" || body.contains("<mpd") || url.substringBefore('?').endsWith(".mpd", true))
        if (mime in setOf("text/html", "application/xhtml+xml") || body.startsWith("<!doctype html") || body.startsWith("<html")) {
            return "Server returned an HTML page instead of media"
        }
        if (mime.contains("json") || body.startsWith("{") || body.startsWith("[")) {
            if (!recognizedManifest) return "Server returned JSON instead of media"
        }
        if (mime.startsWith("text/") && !recognizedManifest) {
            return "Server returned plain text instead of media"
        }
        if (mime.isBlank() || mime == "unknown") {
            val knownMediaUrl = listOf(".m3u8", ".mpd", ".mp4", ".m4v", ".mkv", ".ts", ".webm").any {
                url.substringBefore('?').endsWith(it, true)
            }
            if (!knownMediaUrl && body.startsWith("<")) return "Server returned a document instead of media"
        }
        return null
    }

    fun diagnostic(streamName: String, result: Result): String =
        "$streamName • HTTP ${result.httpStatus} • Content-Type: ${result.contentType} • ${result.formatLabel}"
}

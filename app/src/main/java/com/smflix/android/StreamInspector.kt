package com.smflix.android

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal object StreamInspector {
    enum class Format { HLS, DASH, PROGRESSIVE }

    data class Result(
        val format: Format,
        val httpStatus: Int,
        val contentType: String,
        val finalUrl: String,
        val isHtml: Boolean = false
    ) {
        val formatLabel: String get() = when (format) {
            Format.HLS -> "HLS"
            Format.DASH -> "DASH"
            Format.PROGRESSIVE -> "MP4 / Progressive"
        }
    }

    fun inspect(
        url: String,
        headers: Map<String, String>,
        hint: String = "",
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 10_000,
        maxRedirects: Int = 5
    ): Result {
        require(connectTimeoutMs > 0 && readTimeoutMs > 0 && maxRedirects >= 0)
        var current = URL(UniversalProviderEngine.validateRemoteUrl(url).toString())
        var redirectCount = 0
        while (redirectCount <= maxRedirects) {
            val connection = (current.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=0-1023")
                setRequestProperty("Accept", "*/*")
                headers.forEach { (name, value) ->
                    if (name.isNotBlank() && value.isNotBlank()) setRequestProperty(name, value)
                }
            }
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException("HTTP $status redirect did not include a Location header")
                    if (redirectCount == maxRedirects) throw IllegalStateException("Too many stream redirects")
                    val next = URL(current, location)
                    validateRedirectHeaderScope(current.toString(), next.toString(), headers)
                    current = URL(UniversalProviderEngine.validateRemoteUrl(next.toString()).toString())
                    redirectCount++
                    continue
                }
                val contentType = connection.contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
                val body = runCatching {
                    val input = if (status >= 400) connection.errorStream else connection.inputStream
                    input?.use { stream -> ByteArray(1024).also { buffer ->
                        val count = stream.read(buffer)
                        if (count <= 0) byteArrayOf() else buffer.copyOf(count)
                    } } ?: byteArrayOf()
                }.getOrDefault(byteArrayOf())
                val prefix = body.toString(Charsets.UTF_8).trimStart().take(256).lowercase(Locale.ROOT)
                val format = detectFormat(current.toString(), contentType, prefix, hint)
                return Result(
                    format,
                    status,
                    contentType.ifBlank { "unknown" },
                    current.toString(),
                    looksLikeHtml(prefix)
                )
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException("Too many stream redirects")
    }

    /** Never forward caller-supplied headers (which may contain credentials) across hosts. */
    internal fun validateRedirectHeaderScope(fromUrl: String, toUrl: String, headers: Map<String, String>) {
        val fromHost = URL(fromUrl).host
        val toHost = URL(toUrl).host
        require(headers.isEmpty() || fromHost.equals(toHost, ignoreCase = true)) {
            "Cross-host stream redirect blocked because custom request headers cannot be forwarded safely"
        }
    }

    internal fun looksLikeHtml(bodyPrefix: String): Boolean {
        val body = bodyPrefix.trimStart().lowercase(Locale.ROOT)
        return body.startsWith("<!doctype html") || body.startsWith("<html") ||
            (body.startsWith("<head") && body.contains("</head>")) ||
            (body.startsWith("<body") && body.contains("</body>"))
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

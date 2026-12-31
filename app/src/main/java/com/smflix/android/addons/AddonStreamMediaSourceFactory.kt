package com.smflix.android.addons

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import java.net.URI
import java.util.TreeMap

/**
 * Creates a fresh Media3 HTTP data source and media source for one addon stream.
 *
 * The returned factory owns only this stream's request headers. Always create a new
 * media source per AddonStream; no mutable header state is shared between sessions.
 *
 * Example:
 * player.setMediaSource(AddonStreamMediaSourceFactory.createMediaSource(context, stream))
 * player.prepare()
 */
object AddonStreamMediaSourceFactory {
    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 30_000
    const val DEFAULT_USER_AGENT = "SMflix-Android"

    private const val MAX_HEADER_COUNT = 32
    private const val MAX_HEADER_NAME_LENGTH = 128
    private const val MAX_HEADER_VALUE_LENGTH = 8_192
    private const val MAX_TOTAL_HEADER_BYTES = 32 * 1_024

    private val HEADER_NAME_PATTERN = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
    private val RESTRICTED_HEADERS = setOf(
        "host",
        "content-length",
        "connection",
        "transfer-encoding",
        "upgrade",
        "proxy-authorization",
        "proxy-connection"
    )

    /**
     * Builds an isolated DataSource.Factory for [stream]. Header names are normalized
     * case-insensitively; conflicting duplicates are rejected instead of silently
     * choosing one value.
     */
    fun createDataSourceFactory(stream: AddonStream): DataSource.Factory {
        validateStreamUri(stream.url)
        val headers = normalizeHeaders(stream.headers)

        val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            ?: DEFAULT_USER_AGENT
        return DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(READ_TIMEOUT_MS)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
    }

    /**
     * Creates a Media3 MediaSource for progressive, HLS, or DASH URLs. Media3's
     * DefaultMediaSourceFactory selects the appropriate source from the URI/MIME type.
     */
    @androidx.annotation.OptIn(UnstableApi::class)
    fun createMediaSource(context: Context, stream: AddonStream): MediaSource {
        val uri = validateStreamUri(stream.url)
        val dataSourceFactory = createDataSourceFactory(stream)
        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(uri.toASCIIString()))

        val path = uri.path.orEmpty().lowercase()
        val format = listOfNotNull(stream.type, stream.container, stream.kind).joinToString(" ").lowercase()
        if (path.endsWith(".m3u8") || format.contains("hls") || format.contains("mpegurl")) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        } else if (path.endsWith(".mpd") || format.contains("dash")) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
        } else if (path.endsWith(".mp4") || format.contains("mp4")) {
            mediaItemBuilder.setMimeType(MimeTypes.VIDEO_MP4)
        }

        stream.title?.trim()?.takeIf { it.isNotEmpty() }?.let { title ->
            mediaItemBuilder.setMediaMetadata(
                MediaMetadata.Builder().setTitle(title).build()
            )
        }

        return DefaultMediaSourceFactory(context.applicationContext)
            .setDataSourceFactory(dataSourceFactory)
            .createMediaSource(mediaItemBuilder.build())
    }

    /** Validates and returns a parsed HTTP(S) URI; malformed or credential-bearing URLs fail early. */
    fun validateStreamUri(rawUrl: String): URI {
        val value = rawUrl.trim()
        require(value.isNotEmpty()) { "Addon stream URL is empty" }
        require(value.none { it.isWhitespace() || it.isISOControl() }) {
            "Addon stream URL contains whitespace or control characters"
        }

        val uri = try {
            URI(value)
        } catch (error: Exception) {
            throw IllegalArgumentException("Addon stream URL is invalid", error)
        }

        require(uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) {
            "Only HTTP(S) addon streams are supported"
        }
        require(!uri.host.isNullOrBlank()) { "Addon stream URL must include a valid host" }
        require(uri.rawUserInfo == null) { "Addon stream URL must not contain embedded credentials" }
        require(uri.port == -1 || uri.port in 1..65_535) { "Addon stream URL has an invalid port" }
        return uri
    }

    private fun normalizeHeaders(source: Map<String, String>): Map<String, String> {
        require(source.size <= MAX_HEADER_COUNT) {
            "Addon stream has too many HTTP headers"
        }

        val normalized = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        var totalBytes = 0

        source.forEach { (rawName, rawValue) ->
            val name = rawName.trim()
            val value = rawValue.trim()
            require(name.isNotEmpty() && name.length <= MAX_HEADER_NAME_LENGTH &&
                HEADER_NAME_PATTERN.matches(name)) {
                "Addon stream contains an invalid HTTP header name"
            }
            require(name.lowercase() !in RESTRICTED_HEADERS) {
                "Addon stream contains a restricted HTTP header: $name"
            }
            require(value.length <= MAX_HEADER_VALUE_LENGTH &&
                value.none { it == '\r' || it == '\n' || it == '\u0000' || (it.code < 0x20 && it != '\t') }) {
                "Addon stream contains an invalid HTTP header value"
            }

            val previous = normalized[name]
            require(previous == null || previous == value) {
                "Addon stream contains conflicting case-insensitive HTTP headers: $name"
            }
            normalized[name] = value
            totalBytes += name.toByteArray(Charsets.UTF_8).size +
                value.toByteArray(Charsets.UTF_8).size
            require(totalBytes <= MAX_TOTAL_HEADER_BYTES) {
                "Addon stream HTTP headers exceed the size limit"
            }
        }

        return normalized
    }
}

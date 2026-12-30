package com.smflix.android

import org.json.JSONArray
import org.json.JSONObject

/**
 * Converts the versioned JS operation result into the app's stable provider models.
 * All plugin-controlled strings and nested collections are bounded before they
 * cross the MediaProvider boundary. Streams and subtitles use the same URL policy
 * as the existing player/provider path.
 */
internal object SandboxPluginResultMapper {
    private const val MAX_TEXT = 4_096
    private const val MAX_HEADERS = 32
    private const val MAX_SUBTITLES = 32
    private val HEADER_NAME = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}$")
    private val blockedHeaders = setOf(
        "host", "content-length", "connection", "transfer-encoding", "proxy-authorization",
        "proxy-authenticate", "te", "trailer", "upgrade"
    )

    fun catalog(raw: String, operation: SandboxPluginOperationContract.Operation): List<CatalogItem> {
        require(operation == SandboxPluginOperationContract.Operation.CATALOG ||
            operation == SandboxPluginOperationContract.Operation.SEARCH)
        val array = SandboxPluginOperationContract.decodeResult(operation, raw) as JSONArray
        return (0 until array.length()).map { index ->
            val item = array.optJSONObject(index)
                ?: throw IllegalArgumentException("Catalog item must be an object")
            val id = requiredText(item, "id", 1, 512)
            val title = requiredText(item, "title", 1, 512)
            CatalogItem(
                id = id,
                title = title,
                poster = optionalText(item, "poster"),
                type = optionalText(item, "type"),
                year = item.opt("year")?.toString()?.take(4)?.toIntOrNull()?.takeIf { it in 1800..2200 },
                rating = item.opt("rating")?.toString()?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10.0 },
                genres = readStringArray(item.optJSONArray("genres"), 32, 80),
                description = optionalText(item, "description", 2_000),
                background = optionalText(item, "background")
            )
        }
    }

    fun meta(raw: String): MediaMeta {
        val operation = SandboxPluginOperationContract.Operation.META
        val item = SandboxPluginOperationContract.decodeResult(operation, raw) as JSONObject
        return MediaMeta(
            id = requiredText(item, "id", 1, 512),
            title = requiredText(item, "title", 1, 512),
            description = optionalText(item, "description", 2_000),
            poster = optionalText(item, "poster"),
            background = optionalText(item, "background"),
            type = optionalText(item, "type"),
            year = item.opt("year")?.toString()?.take(4)?.toIntOrNull()?.takeIf { it in 1800..2200 },
            rating = item.opt("rating")?.toString()?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10.0 },
            raw = JSONObject(item.toString())
        )
    }

    fun streams(raw: String): List<StreamSource> {
        val operation = SandboxPluginOperationContract.Operation.STREAMS
        val array = SandboxPluginOperationContract.decodeResult(operation, raw) as JSONArray
        return (0 until array.length()).map { index ->
            val item = array.optJSONObject(index)
                ?: throw IllegalArgumentException("Stream entry must be an object")
            val name = requiredText(item, "name", 1, 160)
            val url = requiredText(item, "url", 1, 4_096)
            val headers = readHeaders(item.optJSONObject("headers"))
            val subtitles = readSubtitles(item.optJSONArray("subtitles"), url)
            val mime = optionalText(item, "mimeType", 128)
                ?: optionalText(item, "type", 128)
                ?: StreamMime.resolve(url)
            val stream = StreamSource(name, url, StreamMime.resolve(url, mime), headers, subtitles)
            stream.validatedUrl()
            stream
        }
    }

    private fun readHeaders(json: JSONObject?): Map<String, String> {
        if (json == null) return emptyMap()
        require(json.length() <= MAX_HEADERS) { "Too many stream headers" }
        val result = linkedMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = json.opt(key)
            require(HEADER_NAME.matches(key) && key.lowercase() !in blockedHeaders) {
                "Invalid stream header name"
            }
            require(value is String && value.length <= MAX_TEXT &&
                value.none { it == '\r' || it == '\n' || it == '\u0000' }) {
                "Invalid stream header value"
            }
            result[key] = value
        }
        return result
    }

    private fun readSubtitles(array: JSONArray?, streamUrl: String): List<SubtitleTrack> {
        if (array == null) return emptyList()
        require(array.length() <= MAX_SUBTITLES) { "Too many subtitle tracks" }
        return (0 until array.length()).map { index ->
            val item = array.optJSONObject(index)
                ?: throw IllegalArgumentException("Subtitle entry must be an object")
            val url = requiredText(item, "url", 1, 4_096)
            require(isSameOriginSubtitleUrl(streamUrl, url)) {
                "Cross-origin subtitle URL rejected"
            }
            SubtitleTrack(
                id = optionalText(item, "id", 256),
                url = url,
                language = optionalText(item, "language", 64),
                label = optionalText(item, "label", 128)
            )
        }
    }

    private fun readStringArray(array: JSONArray?, maxItems: Int, maxLength: Int): List<String> {
        if (array == null) return emptyList()
        require(array.length() <= maxItems) { "Too many string values" }
        return (0 until array.length()).map { index ->
            val value = array.opt(index)
            require(value is String && value.isNotBlank() && value.length <= maxLength) {
                "Invalid string collection entry"
            }
            value
        }
    }

    private fun requiredText(json: JSONObject, key: String, min: Int, max: Int): String {
        val value = json.opt(key)
        require(value is String && value.length in min..max &&
            value.none { it == '\r' || it == '\n' || it == '\u0000' }) {
            "Invalid plugin result field: $key"
        }
        return value
    }

    private fun optionalText(json: JSONObject, key: String, max: Int = MAX_TEXT): String? {
        val value = json.opt(key) ?: return null
        if (value == JSONObject.NULL) return null
        require(value is String && value.length <= max &&
            value.none { it == '\r' || it == '\n' || it == '\u0000' }) {
            "Invalid plugin result field: $key"
        }
        return value.takeIf { it.isNotBlank() }
    }
}

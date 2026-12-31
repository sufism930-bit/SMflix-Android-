package com.smflix.android.addons

import com.smflix.android.ExtensionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** Stremio-compatible stream shape after direct and behaviorHints headers are merged. */
data class ResolvedStream(
    val url: String,
    val name: String? = null,
    val title: String? = null,
    val quality: String? = null,
    val type: String? = null,
    val container: String? = null,
    val kind: String? = null,
    val headers: Map<String, String> = emptyMap()
) {
    fun toAddonStream(): AddonStream = AddonStream(
        url = url,
        quality = quality,
        title = title ?: name,
        headers = headers,
        type = type,
        container = container,
        kind = kind
    )
}

/**
 * Parser/fetcher for the Stremio manifest + stream protocol.
 *
 * ExtensionEngine remains the canonical provider registry/router. This focused adapter
 * provides a testable contract for manifest metadata and /stream/{type}/{id}.json calls.
 */
object ManifestAddonParser {
    fun parseManifest(json: JSONObject): AddonManifest {
        val id = json.optString("id").trim()
        val name = json.optString("name").trim()
        val version = json.optString("version").trim()
        require(id.isNotBlank() && name.isNotBlank() && version.isNotBlank()) {
            "Manifest must include id, name and version"
        }
        val resources = stringOrNameArray(json.optJSONArray("resources"))
        val types = stringArray(json.optJSONArray("types"))
        require(types.isNotEmpty()) { "Manifest must declare at least one supported type" }
        val prefixes = stringArray(json.optJSONArray("idPrefixes"))
        val catalogsJson = json.optJSONArray("catalogs") ?: JSONArray()
        val catalogs = buildList {
            for (index in 0 until catalogsJson.length()) {
                val item = catalogsJson.optJSONObject(index) ?: continue
                val catalogId = item.optString("id").trim()
                val type = item.optString("type").trim()
                if (catalogId.isNotBlank() && type.isNotBlank()) {
                    add(AddonCatalogDefinition(catalogId, type, item.optString("name").ifBlank { catalogId }))
                }
            }
        }
        return AddonManifest(
            id = id,
            name = name,
            version = version,
            types = types,
            logo = json.optString("logo").takeUnless { it.isBlank() || it == "null" },
            catalogs = catalogs,
            resources = resources,
            idPrefixes = prefixes
        )
    }

    fun parseStreams(json: JSONObject): List<ResolvedStream> {
        val streams = json.optJSONArray("streams") ?: return emptyList()
        return buildList {
            for (index in 0 until streams.length()) {
                val item = streams.optJSONObject(index) ?: continue
                val url = item.optString("url").trim()
                if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) continue
                val headers = linkedMapOf<String, String>()
                mergeHeaders(headers, item.optJSONObject("headers"))
                val proxyRequest = item.optJSONObject("behaviorHints")
                    ?.optJSONObject("proxyHeaders")?.optJSONObject("request")
                mergeHeaders(headers, proxyRequest)
                add(
                    ResolvedStream(
                        url = url,
                        name = item.optString("name").takeUnless { it.isBlank() || it == "null" },
                        title = item.optString("title").takeUnless { it.isBlank() || it == "null" },
                        quality = item.optString("quality").takeUnless { it.isBlank() || it == "null" },
                        type = item.optString("type").takeUnless { it.isBlank() || it == "null" },
                        container = item.optString("container").takeUnless { it.isBlank() || it == "null" },
                        kind = item.optString("kind").takeUnless { it.isBlank() || it == "null" },
                        headers = headers
                    )
                )
            }
        }
    }

    fun streamEndpoint(manifestUrl: String, type: String, id: String, season: Int? = null, episode: Int? = null): String {
        require(type.isNotBlank() && id.isNotBlank()) { "Stream type and id are required" }
        val base = manifestUrl.substringBefore('?').substringBeforeLast('/').trimEnd('/')
        require(base.startsWith("https://", true) || base.startsWith("http://", true)) {
            "Manifest URL must be HTTP(S)"
        }
        val resolvedId = if (type.equals("series", true)) {
            val s = season ?: 1
            val e = episode ?: 1
            "$id:$s:$e"
        } else id
        fun segment(value: String) = URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20").replace("%3A", ":")
        return "$base/stream/${segment(type)}/${segment(resolvedId)}.json"
    }

    suspend fun fetchStreams(
        manifestUrl: String,
        type: String,
        id: String,
        season: Int? = null,
        episode: Int? = null
    ): List<ResolvedStream> = withContext(Dispatchers.IO) {
        val endpoint = streamEndpoint(manifestUrl, type, id, season, episode)
        parseStreams(JSONObject(ExtensionEngine.fetchText(endpoint, "application/json, text/plain, */*")))
    }

    private fun stringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optString(index).trim().takeIf { it.isNotBlank() && it != "null" }?.let(::add)
            }
        }
    }

    private fun stringOrNameArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val value = array.opt(index)
                val name = if (value is JSONObject) value.optString("name") else value?.toString().orEmpty()
                name.trim().takeIf { it.isNotBlank() && it != "null" }?.let(::add)
            }
        }
    }

    private fun mergeHeaders(target: MutableMap<String, String>, source: JSONObject?) {
        if (source == null) return
        val keys = source.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = source.opt(key)?.toString()?.takeIf { it.isNotBlank() } ?: continue
            val existing = target.keys.firstOrNull { it.equals(key, ignoreCase = true) }
            if (existing != null) target.remove(existing)
            target[key] = value
        }
    }
}

package com.smflix.android.addons

import com.smflix.android.ExtensionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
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
        url = url, quality = quality, title = title ?: name, headers = headers,
        type = type, container = container, kind = kind
    )
}

/** Independent SMflix implementation of the Stremio manifest and stream contracts. */
object ManifestAddonParser {
    fun parseManifest(json: JSONObject, manifestUrl: String? = null): AddonManifest {
        val id = json.optString("id").trim()
        val name = json.optString("name").trim()
        val version = json.optString("version").trim()
        require(id.isNotBlank() && name.isNotBlank() && version.isNotBlank()) {
            "Manifest must include id, name and version"
        }

        val types = stringArray(json.optJSONArray("types"))
        val prefixes = stringArray(json.optJSONArray("idPrefixes"))
        val resourceJson = json.optJSONArray("resources") ?: JSONArray()
        val resourceDefinitions = buildList {
            for (index in 0 until resourceJson.length()) {
                when (val item = resourceJson.opt(index)) {
                    is JSONObject -> {
                        val resourceName = item.optString("name").trim()
                        if (resourceName.isNotBlank()) add(
                            AddonResourceDefinition(
                                resourceName,
                                stringArray(item.optJSONArray("types")).ifEmpty { types },
                                stringArray(item.optJSONArray("idPrefixes")).ifEmpty { prefixes }
                            )
                        )
                    }
                    is String -> item.trim().takeIf(String::isNotBlank)?.let {
                        add(AddonResourceDefinition(it, types, prefixes))
                    }
                }
            }
        }
        val catalogsJson = json.optJSONArray("catalogs") ?: JSONArray()
        val catalogs = buildList {
            for (index in 0 until catalogsJson.length()) {
                val item = catalogsJson.optJSONObject(index) ?: continue
                val catalogId = item.optString("id").trim()
                val type = item.optString("type").trim()
                if (catalogId.isBlank() || type.isBlank()) continue
                val extraJson = item.optJSONArray("extra") ?: JSONArray()
                val extra = buildList {
                    for (extraIndex in 0 until extraJson.length()) {
                        val entry = extraJson.optJSONObject(extraIndex) ?: continue
                        val extraName = entry.optString("name").trim()
                        if (extraName.isBlank()) continue
                        add(
                            AddonExtraProperty(
                                name = extraName,
                                isRequired = entry.optBoolean("isRequired", false),
                                options = stringArray(entry.optJSONArray("options")),
                                optionsLimit = entry.optInt("optionsLimit").takeIf { entry.has("optionsLimit") && !entry.isNull("optionsLimit") && it > 0 },
                                defaultValue = entry.opt("default")?.takeUnless { it == JSONObject.NULL }?.toString()
                                    ?.takeIf { it.isNotBlank() }
                            )
                        )
                    }
                }
                add(
                    AddonCatalogDefinition(
                        id = catalogId,
                        type = type,
                        name = item.optString("name").trim().ifBlank { catalogId },
                        extra = extra,
                        extraRequired = stringArray(item.optJSONArray("extraRequired")),
                        showInHome = if (item.has("showInHome") && !item.isNull("showInHome")) item.optBoolean("showInHome") else null
                    )
                )
            }
        }
        val hints = json.optJSONObject("behaviorHints")
        val logo = json.optString("logo").takeUnless { it.isBlank() || it == "null" }
        return AddonManifest(
            id = id, name = name, version = version, types = types,
            logo = logo?.let { resolveAgainstManifest(it, manifestUrl) },
            catalogs = catalogs,
            resources = resourceDefinitions.map { it.name },
            idPrefixes = prefixes,
            description = json.optString("description").takeUnless { it == "null" }.orEmpty(),
            resourceDefinitions = resourceDefinitions,
            behaviorHints = AddonBehaviorHints(
                configurable = hints?.optBoolean("configurable", false) ?: false,
                configurationRequired = hints?.optBoolean("configurationRequired", false) ?: false,
                adult = hints?.optBoolean("adult", false) ?: false,
                p2p = hints?.optBoolean("p2p", false) ?: false
            ),
            transportUrl = manifestUrl
        )
    }

    fun catalogEndpoint(manifestUrl:String,type:String,catalogId:String,page:Int,extra:Map<String,String> = emptyMap()):String {
        require(type.isNotBlank() && catalogId.isNotBlank()) { "Catalog type and id are required" }
        val base=manifestUrl.substringBefore('?').substringBeforeLast('/').trimEnd('/')
        fun segment(value:String)=URLEncoder.encode(value,"UTF-8").replace("+","%20")
        val suffix=buildList {
            if(page>1) add("skip" to ((page-1)*100).toString())
            extra.forEach { (key,value) -> add(key to value) }
        }
        val filters=if(suffix.isEmpty()) "" else "/"+suffix.joinToString("&") { segment(it.first)+"="+segment(it.second) }
        return "$base/catalog/${segment(type)}/${segment(catalogId)}$filters.json"
    }

    fun parseCatalogItems(json:JSONObject):List<AddonCatalogItem> {
        val items=json.optJSONArray("metas") ?: json.optJSONArray("items") ?: JSONArray()
        return (0 until items.length()).mapNotNull { index ->
            val item=items.optJSONObject(index) ?: return@mapNotNull null
            val id=item.optString("id").ifBlank { item.optString("imdb_id") }
            val title=item.optString("name").ifBlank { item.optString("title") }
            if(id.isBlank() || title.isBlank()) return@mapNotNull null
            AddonCatalogItem(
                id=id, type=item.optString("type").ifBlank { "movie" }, title=title,
                poster=item.optString("poster").ifBlank { item.optString("poster_path") }.ifBlank { null },
                description=item.optString("description").ifBlank { item.optString("overview") }.ifBlank { null },
                releaseYear=item.optString("year").take(4).toIntOrNull(),
                genres=when(val genre=item.opt("genre")) {
                    is JSONArray -> (0 until genre.length()).map { genre.optString(it) }
                    is String -> genre.split(",").map { it.trim() }.filter { it.isNotBlank() }
                    else -> emptyList()
                },
                rating=item.optString("imdbRating").ifBlank { item.optString("rating") }.ifBlank { null }
            )
        }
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
            val s = (season ?: 1).coerceAtLeast(1)
            val e = (episode ?: 1).coerceAtLeast(1)
            "$id:$s:$e"
        } else id
        fun segment(value: String) = URLEncoder.encode(value, "UTF-8")
            .replace("+", "%20").replace("%3A", ":")
        return "$base/stream/${segment(type)}/${segment(resolvedId)}.json"
    }

    suspend fun fetchStreams(
        manifestUrl: String, type: String, id: String,
        season: Int? = null, episode: Int? = null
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

    private fun resolveAgainstManifest(value: String, manifestUrl: String?): String {
        if (manifestUrl.isNullOrBlank()) return value
        return try {
            val uri = URI(value)
            if (uri.isAbsolute) value
            else URI(manifestUrl).resolve(uri).toString()
        } catch (_: Exception) {
            value
        }
    }
}

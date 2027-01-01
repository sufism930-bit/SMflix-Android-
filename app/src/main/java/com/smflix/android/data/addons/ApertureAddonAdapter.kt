package com.smflix.android.data.addons

import com.smflix.android.ExtensionEngine
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads Aperture's declarative addon metadata without loading or evaluating provider scripts.
 * The returned descriptor is metadata only; its provider URL remains quarantined by ExtensionEngine.
 */
internal object ApertureAddonAdapter {
    data class Descriptor(
        val id: String,
        val name: String,
        val version: String,
        val providerUrl: String,
        val categories: Set<ExtensionEngine.Category>,
        val mediaTypes: Set<String>,
        val languages: Set<String>,
        val capabilities: Set<String>
    )

    fun parse(entry: JSONObject, manifest: JSONObject): Descriptor? {
        val ecosystem = entry.optString("ecosystem").ifBlank { manifest.optString("ecosystem") }
        val type = entry.optString("type").ifBlank { manifest.optString("type") }
        if (!ecosystem.equals("aperture", true) && !type.equals("PROVIDER_REPO", true)) return null

        val providerEntries = manifest.optJSONArray("providers") ?: JSONArray()
        val firstProvider = providerEntries.optJSONObject(0) ?: JSONObject()
        val providerUrl = entry.optString("providerUrl")
            .ifBlank { firstProvider.optString("url") }
            .trim()
        if (providerUrl.isBlank()) return null

        val rawCapabilities = strings(entry.optJSONArray("capabilities"))
            .ifEmpty { strings(manifest.optJSONArray("capabilities")) }
        val categories = buildSet {
            rawCapabilities.forEach { capability ->
                when (capability.lowercase()) {
                    "catalog", "catalogs" -> add(ExtensionEngine.Category.CATALOGS)
                    "meta", "metadata" -> add(ExtensionEngine.Category.METADATA)
                    "stream", "streams" -> add(ExtensionEngine.Category.STREAMS)
                    "subtitle", "subtitles" -> add(ExtensionEngine.Category.SUBTITLES)
                }
            }
            if (isEmpty()) add(ExtensionEngine.Category.OTHER)
        }
        return Descriptor(
            id = entry.optString("id").ifBlank { manifest.optString("id") }.ifBlank { "aperture_addon" },
            name = entry.optString("name").ifBlank { manifest.optString("name") }.ifBlank { "Aperture addon" },
            version = entry.optString("version").ifBlank { manifest.optString("version") }.ifBlank { "unknown" },
            providerUrl = providerUrl,
            categories = categories,
            mediaTypes = strings(entry.optJSONArray("types")).ifEmpty { strings(firstProvider.optJSONArray("types")) },
            languages = strings(entry.optJSONArray("languages")).ifEmpty { strings(firstProvider.optJSONArray("languages")) },
            capabilities = rawCapabilities
        )
    }

    private fun strings(array: JSONArray?): Set<String> {
        if (array == null) return emptySet()
        return (0 until array.length()).mapNotNull { index ->
            array.opt(index)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }.toSet()
    }
}

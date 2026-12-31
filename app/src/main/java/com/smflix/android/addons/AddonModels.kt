package com.smflix.android.addons

/** Data contract for a client-side SMflix addon. */
data class AddonManifest(
    val id: String,
    val name: String,
    val version: String,
    val types: List<String>,
    val logo: String? = null,
    val catalogs: List<AddonCatalogDefinition> = emptyList(),
    /** Backwards-compatible resource names. */
    val resources: List<String> = emptyList(),
    val idPrefixes: List<String> = emptyList(),
    val description: String = "",
    val resourceDefinitions: List<AddonResourceDefinition> = emptyList(),
    val behaviorHints: AddonBehaviorHints = AddonBehaviorHints(),
    val transportUrl: String? = null
)

data class AddonResourceDefinition(
    val name: String,
    val types: List<String> = emptyList(),
    val idPrefixes: List<String> = emptyList()
)

data class AddonBehaviorHints(
    val configurable: Boolean = false,
    val configurationRequired: Boolean = false,
    val adult: Boolean = false,
    val p2p: Boolean = false
)

data class AddonCatalogDefinition(
    val id: String,
    val type: String,
    val name: String,
    val extra: List<AddonExtraProperty> = emptyList(),
    val extraRequired: List<String> = emptyList(),
    val showInHome: Boolean? = null
)

data class AddonExtraProperty(
    val name: String,
    val isRequired: Boolean = false,
    val options: List<String> = emptyList(),
    val optionsLimit: Int? = null,
    val defaultValue: String? = null
)

data class AddonCatalogItem(
    val id: String,
    val type: String,
    val title: String,
    val poster: String? = null,
    val description: String? = null,
    val releaseYear: Int? = null,
    val genres: List<String> = emptyList(),
    val rating: String? = null
)

data class AddonCatalogResponse(
    val catalogId: String,
    val items: List<AddonCatalogItem>,
    val hasMore: Boolean = false,
    val nextPage: String? = null
)

data class AddonStream(
    val url: String,
    val quality: String? = null,
    val title: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val type: String? = null,
    val container: String? = null,
    val kind: String? = null
)

data class AddonStreamResponse(val streams: List<AddonStream>)

data class AddonPlaybackContext(
    val title: String,
    val year: String,
    val type: String,
    val season: Int? = null,
    val episode: Int? = null
)

/** True when this manifest declares a resource applicable to the requested content. */
fun AddonManifest.supportsResource(resourceName: String, type: String, id: String): Boolean {
    val declarations = resourceDefinitions
    if (declarations.isEmpty()) {
        return resourceName in resources &&
            (types.isEmpty() || type in types) &&
            (idPrefixes.isEmpty() || id.isBlank() || idPrefixes.any(id::startsWith))
    }
    return declarations.any { resource ->
        resource.name == resourceName &&
            (resource.types.isEmpty() || type in resource.types) &&
            (resource.idPrefixes.isEmpty() || id.isBlank() || resource.idPrefixes.any(id::startsWith))
    }
}

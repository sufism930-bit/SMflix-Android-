package com.smflix.android.addons

/**
 * Data contract for a client-side SMflix addon.
 *
 * These are transport/domain models only. Parsing, validation, JavaScript execution,
 * networking, and playback integration are intentionally handled in later phases.
 */
data class AddonManifest(
    val id: String,
    val name: String,
    val version: String,
    val types: List<String>,
    val logo: String? = null,
    val catalogs: List<AddonCatalogDefinition> = emptyList(),
    val resources: List<String> = emptyList(),
    val idPrefixes: List<String> = emptyList()
)

/** A catalog declaration exposed by an addon manifest. */
data class AddonCatalogDefinition(
    val id: String,
    val type: String,
    val name: String
)

/** A normalized item returned by getCatalog() or search(). */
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

/** Result for one catalog request. */
data class AddonCatalogResponse(
    val catalogId: String,
    val items: List<AddonCatalogItem>,
    val hasMore: Boolean = false,
    val nextPage: String? = null
)

/** A playable source returned by getStreams(). */
data class AddonStream(
    val url: String,
    val quality: String? = null,
    val title: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val type: String? = null,
    val container: String? = null,
    val kind: String? = null
)

/** Normalized stream response; one title may expose multiple sources. */
data class AddonStreamResponse(
    val streams: List<AddonStream>
)

/** Content identity passed to JS providers so they can resolve their own detail/episode references. */
data class AddonPlaybackContext(
    val title: String,
    val year: String,
    val type: String,
    val season: Int? = null,
    val episode: Int? = null
)

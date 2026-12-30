package com.smflix.android

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

/**
 * Stable contract shared by Stremio manifests, repository-indexed providers and
 * sandboxed JavaScript providers. Adapters own format-specific translation only.
 */
interface MediaProvider {
    val providerId: String
    val displayName: String
    val version: String
    val priority: Int
    val enabled: Boolean

    suspend fun getCatalog(type: String, catalogId: String, page: Int): List<CatalogItem>
    suspend fun search(query: String): List<CatalogItem>
    suspend fun getMeta(id: String): MediaMeta
    suspend fun getStreams(id: String): List<StreamSource>
}

data class CatalogItem(
    val id: String,
    val title: String,
    val poster: String? = null,
    val type: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),
    val description: String? = null,
    val background: String? = null
)

data class MediaMeta(
    val id: String,
    val title: String,
    val description: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val type: String? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val raw: JSONObject = JSONObject()
)

data class SubtitleTrack(
    val id: String? = null,
    val url: String,
    val language: String? = null,
    val label: String? = null
)

data class StreamSource(
    val name: String,
    val url: String,
    val mimeType: String,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<SubtitleTrack> = emptyList(),
    val quality: String? = null
) {
    fun validatedUrl(): String = validatePlayableStreamUrl(url, "StreamSource(name=$name)")
}

/**
 * External subtitles share the playback HTTP data source, including provider headers.
 * Only same-origin subtitle URLs are accepted so credentials/Referer headers cannot
 * accidentally be forwarded to an unrelated subtitle host.
 */
internal fun isSameOriginSubtitleUrl(streamUrl: String, subtitleUrl: String): Boolean = runCatching {
    val stream = URL(validatePlayableStreamUrl(streamUrl, "subtitle stream origin"))
    val subtitle = URL(validatePlayableStreamUrl(subtitleUrl, "external subtitle"))
    fun effectivePort(url: URL): Int = if (url.port >= 0) url.port else url.defaultPort
    stream.protocol.equals(subtitle.protocol, true) &&
        stream.host.equals(subtitle.host, true) &&
        effectivePort(stream) == effectivePort(subtitle)
}.getOrDefault(false)

enum class ExtensionFormat { MANIFEST, REPOSITORY, JAVASCRIPT, UNKNOWN }

/**
 * Manifest URL wins over repository heuristics. This prevents a Stremio manifest
 * containing both id/resources and incidental repository-like keys being misrouted.
 */
object ExtensionFormatDetector {
    fun detect(url: String, json: JSONObject? = null): ExtensionFormat {
        val path = runCatching { URL(url).path.lowercase() }
            .getOrDefault(url.substringBefore('?').lowercase())
        if (path.endsWith("/manifest.json")) return ExtensionFormat.MANIFEST
        if (json != null && ExtensionEngine.isManifestPayload(url, json)) return ExtensionFormat.MANIFEST
        if (path.endsWith(".js") || path.endsWith(".mjs")) return ExtensionFormat.JAVASCRIPT
        if (path.endsWith("/repo.json") || path.endsWith("/index.json")) return ExtensionFormat.REPOSITORY
        if (json != null && ExtensionEngine.repositoryEntries(json).length() > 0) {
            return ExtensionFormat.REPOSITORY
        }
        return ExtensionFormat.UNKNOWN
    }
}

private fun ExtensionEngine.CatalogItem.toCommon() = CatalogItem(
    id = id, title = title, poster = poster, type = type, year = year,
    rating = rating, genres = genre, description = description, background = background
)

private fun ExtensionEngine.StreamSource.toCommon() = StreamSource(
    name = name.ifBlank { title },
    url = url,
    mimeType = StreamMime.resolve(url, type),
    headers = headers,
    subtitles = subtitles.map {
        SubtitleTrack(it.id, it.url, it.lang, it.label)
    },
    quality = quality
)

/** Central MIME resolver shared by all adapters and the player boundary. */
object StreamMime {
    const val DASH = "application/dash+xml"
    const val HLS = "application/vnd.apple.mpegurl"
    const val MP4 = "video/mp4"
    const val MATROSKA = "video/x-matroska"

    fun resolve(url: String, contentType: String? = null): String {
        val content = contentType.orEmpty().substringBefore(';').trim().lowercase()
        if (content.contains("dash") || content == DASH) return DASH
        if (content.contains("mpegurl") || content.contains("m3u8")) return HLS
        if (content.contains("matroska")) return MATROSKA
        if (content.startsWith("video/mp4")) return MP4
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".mpd") -> DASH
            path.endsWith(".m3u8") -> HLS
            path.endsWith(".mkv") -> MATROSKA
            path.endsWith(".mp4") || path.endsWith(".m4v") -> MP4
            else -> contentType?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        }
    }
}

/** Stremio /manifest.json adapter backed by the existing, tested manifest engine. */
class ManifestAdapter(
    private val provider: ExtensionEngine.Provider,
    private val contentType: String = "movie"
) : MediaProvider {
    override val providerId get() = provider.id
    override val displayName get() = provider.name
    override val version get() = provider.version
    override val priority get() = provider.priority
    override val enabled get() = provider.enabled && provider.format == ExtensionEngine.Format.MANIFEST

    override suspend fun getCatalog(type: String, catalogId: String, page: Int): List<CatalogItem> =
        withContext(Dispatchers.IO) {
            check(enabled) { "Manifest provider is disabled: $providerId" }
            ExtensionEngine.catalog(providerId, type, catalogId.ifBlank { null },
                if (page > 0) mapOf("skip" to (page * 100).toString()) else emptyMap()).map { it.toCommon() }
        }

    override suspend fun search(query: String): List<CatalogItem> = withContext(Dispatchers.IO) {
        check(enabled) { "Manifest provider is disabled: $providerId" }
        // Stremio catalog search is represented by catalog extra parameters.
        ExtensionEngine.catalog(providerId, contentType, null, mapOf("search" to query)).map { it.toCommon() }
    }

    override suspend fun getMeta(id: String): MediaMeta = withContext(Dispatchers.IO) {
        check(enabled) { "Manifest provider is disabled: $providerId" }
        val item = ExtensionEngine.meta(providerId, contentType, id)
            ?: throw IllegalStateException("Provider returned no metadata for $id")
        MediaMeta(item.id, item.title, description = item.description, poster = item.poster,
            background = item.background, type = item.type, year = item.year, rating = item.rating,
            raw = JSONObject().put("id", item.id).put("title", item.title)
                .put("description", item.description).put("background", item.background))
    }

    override suspend fun getStreams(id: String): List<StreamSource> = withContext(Dispatchers.IO) {
        check(enabled) { "Manifest provider is disabled: $providerId" }
        ExtensionEngine.streams(providerId, contentType, id).map { it.toCommon() }
    }
}

/**
 * Repository adapter exposes indexed manifest children through the common contract.
 * Executable children are represented in the index but are not run by this adapter.
 */
class RepoIndexAdapter(
    private val repository: ExtensionEngine.Repository,
    private val providers: () -> List<ExtensionEngine.Provider> = { ExtensionEngine.state().providers }
) {
    val providerId: String get() = repository.id
    val displayName: String get() = repository.name
    val version: String get() = repository.version
    val indexedCount: Int get() = repository.packageCount

    fun entries(): List<ExtensionEngine.Provider> =
        providers().filter { it.repositoryUrl == repository.url }.sortedBy { it.priority }

    fun enabledManifestProviders(): List<MediaProvider> =
        entries().filter {
            it.format == ExtensionEngine.Format.MANIFEST && it.enabled
        }.map { ManifestAdapter(it) }

    fun setManifestProviderAllowed(id: String, allowed: Boolean) {
        val entry = entries().firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Provider is not part of repository $providerId")
        require(entry.format == ExtensionEngine.Format.MANIFEST) {
            "This entry is executable or unsupported and cannot be enabled without the isolated JS runtime."
        }
        ExtensionEngine.setProviderEnabled(id, allowed)
    }
}

/**
 * The JS runtime must be supplied by an isolated Android process implementation.
 * No in-process JavaScript engine is accepted: plugin code is untrusted.
 */
interface SandboxedJsRuntime {
    suspend fun catalog(pluginUrl: String, type: String, catalogId: String, page: Int): List<CatalogItem>
    suspend fun search(pluginUrl: String, query: String): List<CatalogItem>
    suspend fun meta(pluginUrl: String, id: String): MediaMeta
    suspend fun streams(pluginUrl: String, id: String): List<StreamSource>
}

class JsPluginAdapter(
    private val pluginUrl: String,
    override val providerId: String,
    override val displayName: String,
    override val version: String,
    override val priority: Int,
    override val enabled: Boolean,
    private val runtime: SandboxedJsRuntime
) : MediaProvider {
    private fun requireEnabled() {
        check(enabled) { "JavaScript provider is not trusted/enabled" }
        UniversalProviderEngine.validateRemoteUrl(pluginUrl)
    }

    override suspend fun getCatalog(type: String, catalogId: String, page: Int): List<CatalogItem> {
        requireEnabled()
        return withTimeout(8_000L) { runtime.catalog(pluginUrl, type, catalogId, page) }
    }

    override suspend fun search(query: String): List<CatalogItem> {
        requireEnabled()
        return withTimeout(8_000L) { runtime.search(pluginUrl, query) }
    }

    override suspend fun getMeta(id: String): MediaMeta {
        requireEnabled()
        return withTimeout(8_000L) { runtime.meta(pluginUrl, id) }
    }

    override suspend fun getStreams(id: String): List<StreamSource> {
        requireEnabled()
        return withTimeout(15_000L) {
            runtime.streams(pluginUrl, id).map {
                val safeUrl = it.validatedUrl()
                it.copy(url = safeUrl, mimeType = StreamMime.resolve(safeUrl, it.mimeType))
            }
        }
    }
}

data class ProviderAttempt(
    val providerId: String,
    val httpCode: Int?,
    val latencyMs: Long,
    val success: Boolean,
    val reason: String? = null
)

/** Ordered provider router with per-provider timeout and structured diagnostics. */
class MediaProviderRouter(
    private val providers: () -> List<MediaProvider>,
    private val timeoutMs: Long = 15_000L,
    private val onAttempt: (ProviderAttempt) -> Unit = {}
) {
    suspend fun <T : Any> firstSuccessful(
        operation: String,
        call: suspend (MediaProvider) -> T?
    ): T? {
        for (provider in providers().filter { it.enabled }.sortedBy { it.priority }) {
            val started = System.nanoTime()
            try {
                val value = withTimeout(timeoutMs) { call(provider) }
                val elapsed = (System.nanoTime() - started) / 1_000_000
                val success = value != null
                val reason = if (success) null else "Empty $operation response"
                val attempt = ProviderAttempt(provider.providerId, null, elapsed, success, reason)
                onAttempt(attempt)
                UniversalProviderEngine.record(provider.providerId, success, elapsed, reason.orEmpty())
                if (value != null) return value
            } catch (timeout: TimeoutCancellationException) {
                val elapsed = (System.nanoTime() - started) / 1_000_000
                val reason = "Timeout after ${timeoutMs}ms"
                onAttempt(ProviderAttempt(provider.providerId, null, elapsed, false, reason))
                UniversalProviderEngine.record(provider.providerId, false, elapsed, reason)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                // Preserve caller cancellation; only this router's own timeout is a fallback event.
                throw cancelled
            } catch (error: Exception) {
                val elapsed = (System.nanoTime() - started) / 1_000_000
                val message = error.message ?: error.javaClass.simpleName
                val code = Regex("""HTTP\s+(\d{3})""", RegexOption.IGNORE_CASE)
                    .find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
                onAttempt(ProviderAttempt(provider.providerId, code, elapsed, false, message.take(300)))
                UniversalProviderEngine.record(provider.providerId, false, elapsed, message)
            }
        }
        return null
    }
}

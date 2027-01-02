package com.smflix.android.data.datasource

import android.content.Context
import com.smflix.android.Film
import com.smflix.android.ExtensionEngine
import com.smflix.android.ExtensionRestRuntime
import com.smflix.android.UniversalProviderEngine
import com.smflix.android.core.network.HttpJsonClient
import com.smflix.android.core.network.RemoteHttpPolicy
import com.smflix.android.addons.AddonRunner
import com.smflix.android.addons.AddonRunnerIpc
import com.smflix.android.addons.NuvioProviderContract
import com.smflix.android.core.storage.ApiCredentialVault
import com.smflix.android.data.addons.AddonRuntimeMappers
import com.smflix.android.data.addons.AddonRuntimeMappers.toExtensionModel
import org.json.JSONObject
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Resolves ordered playback candidates while preserving existing provider preferences and safety policy. */
object PlaybackStreamDataSource {
    private suspend fun resolveExternalStreamLookupId(context: Context, film: Film): String =
        withContext(Dispatchers.IO) {
            val fallback = film.externalId.trim()
            if (!film.source.equals("TMDB", true) || fallback.toLongOrNull() == null) return@withContext fallback
            val token = ApiCredentialVault.read(context, "tmdb").orEmpty()
                .ifBlank { ApiCredentialVault.read(context, "tmdb_v4").orEmpty() }
                .ifBlank { ApiCredentialVault.read(context, "tmdb_v3").orEmpty() }
            if (token.isBlank()) return@withContext fallback
            val kind = if (film.type.startsWith("SERIES", true)) "tv" else "movie"
            runCatching {
                val endpoint = "https://api.themoviedb.org/3/" + kind + "/" + fallback + "/external_ids"
                val json = try {
                    JSONObject(HttpJsonClient.publicGet(endpoint, headers = mapOf("Authorization" to "Bearer " + token)))
                } catch (_: Exception) {
                    JSONObject(HttpJsonClient.publicGet(endpoint + "?api_key=" + URLEncoder.encode(token, "UTF-8")))
                }
                json.optString("imdb_id").takeIf { it.isNotBlank() } ?: fallback
            }.getOrDefault(fallback)
        }

    /** Backward-compatible first-candidate API for existing callers. */
    suspend fun resolve(context: Context, film: Film): ExtensionEngine.StreamSource? =
        resolveCandidates(context, film).firstOrNull()

    /** Returns candidates in provider priority order; playback validates each before selecting it. */
    suspend fun resolveCandidates(context: Context, film: Film): List<ExtensionEngine.StreamSource> =
        withContext(Dispatchers.IO) {
            val sourcePrefs = context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE)
            val safeMode = sourcePrefs.getBoolean("addons_safe_mode", true)
            ExtensionEngine.setSafeMode(safeMode)
            val activeProfile = sourcePrefs.getString("active_profile", "Main Profile") ?: "Main Profile"
            val profileSourcesKey = if (activeProfile == "Main Profile") "smflix_addons"
                else "smflix_addons_profile_" + activeProfile.lowercase().replace(Regex("[^a-z0-9]+"), "_")
            ExtensionEngine.deactivateAllProviders()
            val savedSources = runCatching { JSONArray(sourcePrefs.getString(profileSourcesKey, "[]")) }.getOrDefault(JSONArray())
            val directUrl = film.externalId.takeIf {
                (it.startsWith("https://", true) || it.startsWith("http://", true)) && UniversalProviderEngine.isDirectMedia(it)
            }
            if (directUrl != null) {
                return@withContext runCatching {
                    UniversalProviderEngine.validateRemoteUrl(directUrl)
                    if (directUrl.substringBefore('?').endsWith(".m3u", true)) {
                        val playlist = UniversalProviderEngine.testUrl(directUrl)
                        UniversalProviderEngine.parsePlaylist(playlist.raw, directUrl).map { entry ->
                            ExtensionEngine.StreamSource(entry.name, entry.title, entry.url, entry.quality,
                                entry.type, entry.headers, AddonRuntimeMappers.run { entry.subtitles.map { it.toExtensionModel() } })
                        }
                    } else listOf(ExtensionEngine.StreamSource("Direct link", film.title, directUrl, null,
                        if (directUrl.substringBefore('?').endsWith(".m3u8", true)) "HLS" else "HTTP"))
                }.getOrDefault(emptyList())
            }
            for (i in 0 until savedSources.length()) {
                val entry = savedSources.optJSONObject(i) ?: continue
                if (!entry.optBoolean("enabled", true)) continue
                val url = entry.optString("url").trim()
                if (url.isBlank()) continue
                runCatching { ExtensionEngine.install(url); ExtensionEngine.setProvidersEnabledByUrl(url, true) }
            }
            val savedProviderChoices = runCatching {
                JSONObject(sourcePrefs.getString("smflix_provider_enabled", "{}"))
            }.getOrDefault(JSONObject())
            ExtensionEngine.state().providers.forEach { provider ->
                val sourceEnabled = (0 until savedSources.length()).any { index ->
                    val source = savedSources.optJSONObject(index) ?: return@any false
                    source.optBoolean("enabled", true) &&
                        (source.optString("url") == provider.url || source.optString("url") == provider.repositoryUrl)
                }
                if (sourceEnabled && savedProviderChoices.has(provider.id)) {
                    ExtensionEngine.setProviderEnabled(
                        provider.id,
                        savedProviderChoices.optBoolean(provider.id, provider.enabled)
                    )
                }
            }
            if (safeMode) return@withContext emptyList()
            val type = if (film.type.startsWith("SERIES", true)) "series" else "movie"
            val lookupId = resolveExternalStreamLookupId(context, film)
            // Nuvio-style providers explicitly consume TMDB IDs; keep the original TMDB ID
            // instead of replacing it with the IMDb ID used by Stremio manifest routing.
            val nuvioLookupId = if (film.source.equals("TMDB", true) && film.externalId.isNotBlank()) {
                film.externalId.trim()
            } else lookupId
            val candidates = mutableListOf<ExtensionEngine.StreamSource>()
            ExtensionEngine.state().providers
                .filter { it.enabled && it.format == ExtensionEngine.Format.MANIFEST && ExtensionEngine.Category.STREAMS in it.categories }
                .sortedBy { it.priority }
                .forEach { provider ->
                    runCatching { ExtensionEngine.streams(provider.id, type, lookupId) }
                        .getOrDefault(emptyList()).forEach { candidates += it }
                }

            // Execute only JS providers the user explicitly enabled; Safe Mode exits above.
            ExtensionEngine.state().providers
                .filter {
                    it.enabled && it.format == ExtensionEngine.Format.JS_QUARANTINED &&
                        ExtensionEngine.Category.STREAMS in it.categories
                }
                .sortedBy { it.priority }
                .forEach { provider ->
                    runCatching {
                        val scriptResponse = RemoteHttpPolicy.getText(
                            provider.url,
                            RemoteHttpPolicy.RequestOptions(
                                connectTimeoutMs = 5_000,
                                readTimeoutMs = 8_000,
                                maxBytes = AddonRunnerIpc.MAX_SCRIPT_BYTES,
                                maxRedirects = 3,
                                headers = mapOf("Accept" to "application/javascript, text/javascript, */*"),
                                responseTooLargeMessage = "Provider script exceeds the 512 KiB execution limit"
                            )
                        )
                        require(scriptResponse.statusCode in 200..299) {
                            "Provider script request returned HTTP ${scriptResponse.statusCode}"
                        }
                        val contentType = scriptResponse.responseHeaders.entries
                            .firstOrNull { it.key.equals("content-type", true) }
                            ?.value?.firstOrNull().orEmpty().substringBefore(';').trim().lowercase()
                        val scriptPrefix = scriptResponse.body.trimStart().take(256).lowercase()
                        require(
                            contentType !in setOf("text/html", "application/xhtml+xml", "application/json") &&
                                !scriptPrefix.startsWith("<!doctype html") &&
                                !scriptPrefix.startsWith("<html") &&
                                !scriptPrefix.startsWith("<?xml")
                        ) {
                            "Provider script URL returned a document instead of JavaScript"
                        }
                        val providerType = NuvioProviderContract.mediaType(type)
                        val metadata = JSONObject()
                            .put("title", film.title)
                            .put("year", film.year)
                            .put("type", providerType)
                            .put("contract", "nuvio")
                            .put("season", NuvioProviderContract.season(null))
                            .put("episode", NuvioProviderContract.episode(null))
                            .put("userConfig", JSONObject())
                            .put("externalId", nuvioLookupId)
                            .put("tmdbId", nuvioLookupId)
                        val arguments = JSONArray()
                            .put(nuvioLookupId)
                            .put(type)
                            .put(metadata)
                        val execution = AddonRunner(context).execute(
                            script = scriptResponse.body,
                            method = "getStreams",
                            argumentsJson = arguments.toString(),
                            pluginEnabled = provider.enabled,
                            safeMode = safeMode
                        )
                        require(execution.ok) { execution.error ?: "Provider execution failed" }
                        ExtensionEngine.externalStreams(provider.id, execution.json.orEmpty())
                    }.onFailure {
                        // Keep the provider installed and enabled; report failure only for this lookup.
                        ExtensionEngine.recordExternalProviderFailure(provider.id, it.message ?: "Provider execution failed")
                    }.getOrDefault(emptyList()).forEach { candidates += it }
                }
            ExtensionRestRuntime.configs(context, activeProfile).filter { it.enabled }.forEach { config ->
                runCatching { ExtensionRestRuntime.getStreams(context, config, lookupId, activeProfile) }
                    .getOrDefault(emptyList()).forEach { value ->
                        candidates += ExtensionEngine.StreamSource(value.name, value.title, value.url, value.quality,
                            value.type, value.headers, AddonRuntimeMappers.run { value.subtitles.map { it.toExtensionModel() } })
                    }
            }
            candidates.distinctBy { it.url to it.name }
        }
}

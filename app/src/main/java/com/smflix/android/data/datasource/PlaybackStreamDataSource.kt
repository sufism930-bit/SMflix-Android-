package com.smflix.android.data.datasource

import android.content.Context
import com.smflix.android.Film
import com.smflix.android.ExtensionEngine
import com.smflix.android.ExtensionRestRuntime
import com.smflix.android.UniversalProviderEngine
import com.smflix.android.core.network.HttpJsonClient
import com.smflix.android.core.storage.ApiCredentialVault
import com.smflix.android.data.addons.AddonRuntimeMappers
import com.smflix.android.data.addons.AddonRuntimeMappers.toExtensionModel
import org.json.JSONObject
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Resolves a playable stream without coupling provider lookup to the Compose player UI.
 *
 * Existing profile preference keys, provider activation rules, safe-mode behavior,
 * direct-playlist handling and manifest/REST fallback order are intentionally preserved.
 */
object PlaybackStreamDataSource {
    /** Resolve TMDB numeric IDs to IMDb IDs before querying stream add-ons. */
    private suspend fun resolveExternalStreamLookupId(context: Context, film: Film): String =
        withContext(Dispatchers.IO) {
            val fallback = film.externalId.trim()
            if (!film.source.equals("TMDB", true) || fallback.toLongOrNull() == null) {
                return@withContext fallback
            }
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
                    JSONObject(HttpJsonClient.publicGet(endpoint + "?api_key=" + URLEncoder.encode(token, "UTF-8"))))
                }
                json.optString("imdb_id").takeIf { it.isNotBlank() } ?: fallback
            }.getOrDefault(fallback)
        }

    suspend fun resolve(context: Context, film: Film): ExtensionEngine.StreamSource? =
        withContext(Dispatchers.IO) {
            val sourcePrefs = context.getSharedPreferences("smflix_settings", Context.MODE_PRIVATE)
            val safeMode = sourcePrefs.getBoolean("addons_safe_mode", true)
            ExtensionEngine.setSafeMode(safeMode)
            val activeProfile = sourcePrefs.getString("active_profile", "Main Profile") ?: "Main Profile"
            val profileSourcesKey = if (activeProfile == "Main Profile") {
                "smflix_addons"
            } else {
                "smflix_addons_profile_" + activeProfile.lowercase().replace(Regex("[^a-z0-9]+"), "_")
            }
            ExtensionEngine.deactivateAllProviders()
            val savedSources = runCatching {
                JSONArray(sourcePrefs.getString(profileSourcesKey, "[]"))
            }.getOrDefault(JSONArray())

            val directUrl = film.externalId.takeIf {
                (it.startsWith("https://", true) || it.startsWith("http://", true)) &&
                    UniversalProviderEngine.isDirectMedia(it)
            }
            if (directUrl != null) {
                runCatching {
                    UniversalProviderEngine.validateRemoteUrl(directUrl)
                    if (directUrl.substringBefore('?').endsWith(".m3u", true)) {
                        val playlist = UniversalProviderEngine.testUrl(directUrl)
                        UniversalProviderEngine.parsePlaylist(playlist.raw, directUrl).firstOrNull()?.let { entry ->
                            ExtensionEngine.StreamSource(
                                entry.name, entry.title, entry.url, entry.quality,
                                entry.type, entry.headers, AddonRuntimeMappers.run { entry.subtitles.map { it.toExtensionModel() } }
                            )
                        }
                    } else {
                        ExtensionEngine.StreamSource(
                            "Direct link", film.title, directUrl, null,
                            if (directUrl.substringBefore('?').endsWith(".m3u8", true)) "HLS" else "HTTP"
                        )
                    }
                }.getOrNull()
            } else {
                for (i in 0 until savedSources.length()) {
                    val entry = savedSources.optJSONObject(i) ?: continue
                    if (!entry.optBoolean("enabled", true)) continue
                    val url = entry.optString("url").trim()
                    if (url.isBlank()) continue
                    runCatching {
                        ExtensionEngine.install(url)
                        ExtensionEngine.setProvidersEnabledByUrl(url, true)
                    }
                }
                val type = if (film.type.startsWith("SERIES", true)) "series" else "movie"
                val lookupId = resolveExternalStreamLookupId(context, film)
                val manifestStream = ExtensionEngine.withFallback(ExtensionEngine.Category.STREAMS) { provider ->
                    ExtensionEngine.streams(provider.id, type, lookupId).firstOrNull()
                }
                manifestStream ?: ExtensionRestRuntime.configs(context, activeProfile)
                    .asSequence()
                    .filter { it.enabled }
                    .mapNotNull { config ->
                        runCatching {
                            ExtensionRestRuntime.getStreams(context, config, lookupId, activeProfile)
                                .firstOrNull()
                                ?.let { value ->
                                    ExtensionEngine.StreamSource(
                                        value.name, value.title, value.url, value.quality,
                                        value.type, value.headers, AddonRuntimeMappers.run { value.subtitles.map { it.toExtensionModel() } }
                                    )
                                }
                        }.getOrNull()
                    }
                    .firstOrNull()
            }
        }
}

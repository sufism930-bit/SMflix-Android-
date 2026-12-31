package com.smflix.android.data.datasource

import com.smflix.android.ExtensionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Coordinates add-on source installation, refresh, restoration and lifecycle.
 * UI code consumes snapshots and does not perform repository network operations.
 */
object AddonSourceDataSource {
    data class Snapshot(
        val providers: List<ExtensionEngine.Provider>,
        val repositories: List<ExtensionEngine.Repository>,
    )

    fun snapshot(): Snapshot = ExtensionEngine.state().let {
        Snapshot(it.providers, it.repositories)
    }

    suspend fun install(url: String, enabled: Boolean): List<ExtensionEngine.Provider> =
        withContext(Dispatchers.IO) {
            val found = ExtensionEngine.install(url)
            ExtensionEngine.setProvidersEnabledByUrl(url, enabled)
            found
        }

    suspend fun refresh(url: String): List<ExtensionEngine.Provider> =
        withContext(Dispatchers.IO) { ExtensionEngine.refreshRepository(url) }

    fun setEnabled(url: String, enabled: Boolean): Snapshot {
        ExtensionEngine.setProvidersEnabledByUrl(url, enabled)
        return snapshot()
    }

    fun remove(url: String, isRepository: Boolean): Snapshot {
        if (isRepository) ExtensionEngine.removeRepository(url)
        else ExtensionEngine.removeProvidersByUrl(url)
        return snapshot()
    }

    fun setSafeMode(enabled: Boolean) {
        ExtensionEngine.setSafeMode(enabled)
    }

    /** Restores previously enabled sources without allowing one bad URL to block others. */
    suspend fun restoreEnabledSources(urls: List<String>, safeMode: Boolean): Snapshot =
        withContext(Dispatchers.IO) {
            ExtensionEngine.setSafeMode(safeMode)
            urls.filter { it.isNotBlank() }.forEach { url ->
                runCatching {
                    ExtensionEngine.install(url)
                    ExtensionEngine.setProvidersEnabledByUrl(url, true)
                }
            }
            snapshot()
        }
}

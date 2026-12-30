package com.smflix.android

import android.content.Context
import java.security.MessageDigest

/**
 * Persistent, explicit opt-in for declarative providers discovered through a repository.
 *
 * Trust is scoped to both repository URL and provider ID. Declarative manifests and
 * JavaScript providers may be explicitly allowed; JS execution is delegated only to the
 * isolated QuickJS addon runner. ZIP/CS3 packages remain quarantined.
 */
object RepositoryTrustStore {
    private const val PREFS = "smflix_repository_trust_v1"

    private fun key(repositoryUrl: String, providerId: String): String {
        val raw = "$repositoryUrl\u0000$providerId"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return "allow_" + digest.joinToString("") { "%02x".format(it) }
    }

    fun isAllowed(context: Context, repositoryUrl: String, providerId: String): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(key(repositoryUrl, providerId), false)

    /** Only declarative manifests or JS scripts backed by the isolated QuickJS runner may be allowed. */
    fun setAllowed(
        context: Context,
        repository: RepoIndexAdapter,
        providerId: String,
        allowed: Boolean
    ) {
        val entry = repository.entries().firstOrNull { it.id == providerId }
            ?: throw IllegalArgumentException("Provider is not part of repository ${repository.providerId}")
        require(entry.format == ExtensionEngine.Format.MANIFEST ||
            entry.format == ExtensionEngine.Format.JS_QUARANTINED) {
            "Unsupported package entries remain quarantined."
        }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(key(repositoryUrl = entry.repositoryUrl ?: error("Missing repository URL"), providerId = providerId), allowed)
            .apply()
        ExtensionEngine.setProviderEnabled(providerId, allowed)
    }

    /** Re-applies saved per-provider permissions after repositories are indexed. */
    fun restore(context: Context, repository: RepoIndexAdapter) {
        repository.entries().forEach { entry ->
            val canRun = entry.format == ExtensionEngine.Format.MANIFEST ||
                entry.format == ExtensionEngine.Format.JS_QUARANTINED
            val allowed = canRun && isAllowed(context, entry.repositoryUrl.orEmpty(), entry.id)
            ExtensionEngine.setProviderEnabled(entry.id, allowed)
        }
    }

    fun allowedProviders(context: Context, repository: RepoIndexAdapter): List<MediaProvider> {
        restore(context, repository)
        return repository.enabledManifestProviders()
    }
}

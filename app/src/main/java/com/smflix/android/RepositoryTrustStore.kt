package com.smflix.android

import android.content.Context
import java.security.MessageDigest

/**
 * Persistent, explicit opt-in for declarative providers discovered through a repository.
 *
 * Trust is scoped to both repository URL and provider ID so that an ID collision in a
 * different repository cannot inherit permission. Executable JS/package entries are never
 * accepted by this controller; they remain quarantined until a real isolated runtime exists.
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

    /** Only declarative Stremio manifests can be explicitly allowed from a repository. */
    fun setAllowed(
        context: Context,
        repository: RepoIndexAdapter,
        providerId: String,
        allowed: Boolean
    ) {
        val entry = repository.entries().firstOrNull { it.id == providerId }
            ?: throw IllegalArgumentException("Provider is not part of repository ${repository.providerId}")
        require(entry.format == ExtensionEngine.Format.MANIFEST) {
            "Executable or unsupported repository entries remain quarantined."
        }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(key(repositoryUrl = entry.repositoryUrl ?: error("Missing repository URL"), providerId = providerId), allowed)
            .apply()
        ExtensionEngine.setProviderEnabled(providerId, allowed)
    }

    /** Re-applies saved permissions after repositories have been indexed on app startup. */
    fun restore(context: Context, repository: RepoIndexAdapter) {
        repository.entries().forEach { entry ->
            val allowed = entry.format == ExtensionEngine.Format.MANIFEST &&
                isAllowed(context, entry.repositoryUrl.orEmpty(), entry.id)
            ExtensionEngine.setProviderEnabled(entry.id, allowed)
        }
    }

    fun allowedProviders(context: Context, repository: RepoIndexAdapter): List<MediaProvider> {
        restore(context, repository)
        return repository.enabledManifestProviders()
    }
}

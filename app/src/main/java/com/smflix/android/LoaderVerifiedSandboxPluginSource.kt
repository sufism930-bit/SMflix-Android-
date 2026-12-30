package com.smflix.android

/**
 * Resolves a provider's executable URL to its separately published signed metadata URL.
 * The mapping is discovery only; the publisher signature remains the trust decision.
 */
fun interface SignedPluginMetadataLocator {
    fun metadataUrlFor(scriptUrl: String): String?
}

/** Must durably accept a signed version before the script can reach the JS runtime. */
fun interface SandboxPluginVersionPolicy {
    fun accept(metadata: SignedSandboxPlugin): Boolean
}

/**
 * Connects the source loader to AndroidXVerifiedJsOperationRunner's verified-source contract.
 * Repository metadata may locate the sidecar, but cannot supply or override publisher keys.
 * A monotonic version policy is mandatory and runs before the verified script is returned.
 */
class LoaderVerifiedSandboxPluginSource(
    private val loader: SandboxPluginSourceLoader,
    private val metadataLocator: SignedPluginMetadataLocator,
    private val versionPolicy: SandboxPluginVersionPolicy
) : VerifiedSandboxPluginSource {
    override suspend fun load(pluginUrl: String): VerifiedSandboxPlugin {
        val metadataUrl = metadataLocator.metadataUrlFor(pluginUrl)
            ?: throw SecurityException("Signed metadata is not registered for this provider")
        val verified = loader.load(metadataUrl)
        if (verified.metadata.pluginUrl != pluginUrl) {
            throw SecurityException("Signed metadata does not authorize this provider URL")
        }
        if (!versionPolicy.accept(verified.metadata)) {
            throw SecurityException("Plugin version rollback or same-version content replacement rejected")
        }
        return verified
    }
}


/**
 * Discovery-only locator for signed metadata sidecars declared by repository index entries.
 * The field is deliberately explicit: repository URLs never become trust anchors.
 */
class RepositorySignedPluginMetadataLocator(
    private val providers: () -> List<ExtensionEngine.Provider> = { ExtensionEngine.state().providers }
) : SignedPluginMetadataLocator {
    override fun metadataUrlFor(scriptUrl: String): String? {
        val provider = providers().firstOrNull {
            it.url == scriptUrl && it.format == ExtensionEngine.Format.JS_QUARANTINED
        } ?: return null
        val repositoryUrl = provider.repositoryUrl ?: return null
        val metadataReference = provider.repoEntry
            ?.optString("signedMetadataUrl")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching { java.net.URL(java.net.URL(repositoryUrl), metadataReference).toString() }
            .getOrNull()
    }
}

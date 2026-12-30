package com.smflix.android

/**
 * Resolves a provider's executable URL to its separately published signed metadata URL.
 * The mapping is discovery only; the publisher signature remains the trust decision.
 */
fun interface SignedPluginMetadataLocator {
    fun metadataUrlFor(scriptUrl: String): String?
}

/**
 * Connects the source loader to AndroidXVerifiedJsOperationRunner's verified-source contract.
 * Repository metadata may locate the sidecar, but cannot supply or override publisher keys.
 */
class LoaderVerifiedSandboxPluginSource(
    private val loader: SandboxPluginSourceLoader,
    private val metadataLocator: SignedPluginMetadataLocator
) : VerifiedSandboxPluginSource {
    override suspend fun load(pluginUrl: String): VerifiedSandboxPlugin {
        val metadataUrl = metadataLocator.metadataUrlFor(pluginUrl)
            ?: throw SecurityException("Signed metadata is not registered for this provider")
        val verified = loader.load(metadataUrl)
        if (verified.metadata.pluginUrl != pluginUrl) {
            throw SecurityException("Signed metadata does not authorize this provider URL")
        }
        return verified
    }
}

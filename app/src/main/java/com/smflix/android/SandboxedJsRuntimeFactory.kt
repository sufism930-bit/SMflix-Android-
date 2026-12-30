package com.smflix.android

import android.content.Context
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec

/**
 * Explicit composition root for the publisher-verified JavaScript provider pipeline.
 *
 * This factory is intentionally not installed as an application default. Callers must
 * supply app-pinned publisher public keys out-of-band. Repository entries only locate
 * signed metadata sidecars and never contribute trust anchors. With no configured keys,
 * construction fails closed and no JavaScript provider can be executed.
 *
 * Creating this runtime does not enable any provider: the repository entry must still be
 * quarantined/approved by the caller, and the signed metadata + script + monotonic version
 * checks run on every source load.
 */
class SandboxedJsRuntimeFactory(
    context: Context,
    pinnedPublisherKeys: Map<String, ByteArray>,
    private val providers: () -> List<ExtensionEngine.Provider> = { ExtensionEngine.state().providers },
    transport: SandboxHttpTransport = SandboxHttpBroker()
) {
    private val appContext = context.applicationContext
    private val trustedKeys: TrustedPublisherKeySource
    private val httpTransport = transport

    init {
        require(pinnedPublisherKeys.isNotEmpty()) {
            "No app-pinned JavaScript publisher keys are configured"
        }
        require(pinnedPublisherKeys.size <= MAX_PINNED_PUBLISHERS) {
            "Too many JavaScript publisher keys are configured"
        }
        require(pinnedPublisherKeys.keys.all { KEY_ID.matches(it) }) {
            "Invalid JavaScript publisher key ID"
        }
        pinnedPublisherKeys.values.forEach { encodedKey ->
            require(encodedKey.size in 1..MAX_PUBLIC_KEY_BYTES) {
                "Invalid JavaScript publisher public-key size"
            }
            require(runCatching {
                KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encodedKey))
            }.isSuccess) {
                "JavaScript publisher keys must be valid DER-encoded EC public keys"
            }
        }
        trustedKeys = PinnedPublisherKeys(pinnedPublisherKeys)
    }

    /** Builds the isolated runtime with brokered HTTP and durable anti-rollback checks. */
    fun create(): SandboxedJsRuntime {
        val verifier = SandboxPluginTrustVerifier(trustedKeys)
        val loader = SandboxPluginSourceLoader(
            fetcher = BrokerSandboxPluginDocumentFetcher(httpTransport),
            verifier = verifier
        )
        val source = LoaderVerifiedSandboxPluginSource(
            loader = loader,
            metadataLocator = RepositorySignedPluginMetadataLocator(providers),
            versionPolicy = MonotonicSandboxPluginVersionPolicy(
                SharedPreferencesSandboxPluginVersionStore(appContext)
            )
        )
        val dispatcher = SandboxHttpMessageDispatcher(
            SandboxHttpBridge(httpTransport)
        )
        return AndroidXVerifiedJsOperationRunner(
            context = appContext,
            source = source,
            dispatcher = dispatcher
        )
    }

    private companion object {
        const val MAX_PINNED_PUBLISHERS = 64
        const val MAX_PUBLIC_KEY_BYTES = 1024
        val KEY_ID = Regex("^[A-Za-z0-9._-]{1,128}$")
    }
}

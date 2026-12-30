package com.smflix.android

import java.util.Base64
import java.net.URL
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Signed publisher metadata for a remotely hosted JavaScript plugin.
 *
 * The app must ship trusted publisher public keys out-of-band. A key supplied by the
 * plugin/repository itself is never trusted. No publisher is trusted by default.
 */
data class SignedSandboxPlugin(
    val pluginId: String,
    val pluginUrl: String,
    val version: String,
    val scriptSha256: String,
    val publisherKeyId: String,
    val signatureBase64: String
)

data class VerifiedSandboxPlugin internal constructor(
    val metadata: SignedSandboxPlugin,
    val script: String
)

fun interface TrustedPublisherKeySource {
    /** Return a DER-encoded X.509 EC public key only when keyId is pinned by the app. */
    fun publicKeyDer(keyId: String): ByteArray?
}

class SandboxPluginTrustVerifier(
    private val trustedKeys: TrustedPublisherKeySource
) {
    /**
     * Verifies publisher authenticity before any script download. This lets the loader
     * reject unknown publishers using only the small signed metadata document.
     */
    fun isPublisherSignatureValid(metadata: SignedSandboxPlugin): Boolean {
        if (!isValidSignedMetadata(metadata)) return false
        val keyBytes = trustedKeys.publicKeyDer(metadata.publisherKeyId) ?: return false
        return runCatching {
            val publicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(keyBytes))
            val signatureBytes = Base64.getDecoder().decode(metadata.signatureBase64)
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(canonicalPayload(metadata).toByteArray(Charsets.UTF_8))
            verifier.verify(signatureBytes)
        }.getOrDefault(false)
    }

    /**
     * Returns a verified executable only when both publisher signature and exact script
     * digest match. No network access occurs in this verifier.
     */
    fun verify(metadata: SignedSandboxPlugin, script: String): VerifiedSandboxPlugin? {
        if (!isPublisherSignatureValid(metadata) || !isValidScript(metadata, script)) return null
        return VerifiedSandboxPlugin(metadata, script)
    }

    private fun isValidSignedMetadata(metadata: SignedSandboxPlugin): Boolean {
        if (!SAFE_FIELD.matches(metadata.pluginId) || metadata.pluginId.length > MAX_ID_CHARS) return false
        if (!SAFE_FIELD.matches(metadata.version) || metadata.version.length > MAX_VERSION_CHARS) return false
        if (!SAFE_FIELD.matches(metadata.publisherKeyId) || metadata.publisherKeyId.length > MAX_KEY_ID_CHARS) return false
        if (!DIGEST.matches(metadata.scriptSha256)) return false
        if (metadata.signatureBase64.isBlank() || metadata.signatureBase64.length > MAX_SIGNATURE_CHARS) return false
        val safeUrl = runCatching { SandboxHttpPolicy.validateTarget(metadata.pluginUrl) }.getOrNull()
            ?: return false
        val parsedUrl = runCatching { URL(metadata.pluginUrl) }.getOrNull() ?: return false
        val canonical = URL("https", safeUrl.asciiHost, -1, parsedUrl.file).toString()
        return canonical == metadata.pluginUrl
    }

    private fun isValidScript(metadata: SignedSandboxPlugin, script: String): Boolean {
        if (script.isBlank() || script.length > SandboxIpcProtocol.MAX_SCRIPT_CHARS) return false
        if (script.toByteArray(Charsets.UTF_8).size > SandboxIpcProtocol.MAX_SCRIPT_BYTES) return false
        return SandboxIpcProtocol.sha256(script) == metadata.scriptSha256
    }

    companion object {
        private const val MAX_ID_CHARS = 160
        private const val MAX_VERSION_CHARS = 80
        private const val MAX_KEY_ID_CHARS = 128
        private const val MAX_SIGNATURE_CHARS = 1024
        private val DIGEST = Regex("^[a-f0-9]{64}$")
        private val SAFE_FIELD = Regex("^[A-Za-z0-9._:@/-]+$")

        /**
         * Newline-delimited canonical representation. Fields are restricted above so
         * a publisher cannot create ambiguous records by injecting line separators.
         */
        fun canonicalPayload(metadata: SignedSandboxPlugin): String = listOf(
            "SMFLIX-SANDBOX-PLUGIN-V1",
            metadata.pluginId,
            metadata.pluginUrl,
            metadata.version,
            metadata.scriptSha256,
            metadata.publisherKeyId
        ).joinToString("\n")
    }
}

/** No built-in publishers: callers must provide app-pinned public keys explicitly. */
class PinnedPublisherKeys(keys: Map<String, ByteArray>) : TrustedPublisherKeySource {
    private val entries = keys.mapValues { it.value.copyOf() }
    override fun publicKeyDer(keyId: String): ByteArray? = entries[keyId]?.copyOf()
}

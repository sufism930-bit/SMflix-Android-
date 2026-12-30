package com.smflix.android

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SandboxPluginTrustTest {
    private val script = "export default { async search(q) { return []; } }"

    @Test fun acceptsScriptSignedByAnAppPinnedPublisherKey() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val verifier = SandboxPluginTrustVerifier(
            PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded))
        )
        assertNotNull(verifier.verify(metadata, script))
    }

    @Test fun rejectsPublisherKeyThatIsNotPinnedByTheApp() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val verifier = SandboxPluginTrustVerifier(PinnedPublisherKeys(emptyMap()))
        assertNull(verifier.verify(metadata, script))
    }

    @Test fun rejectsScriptChangedAfterPublisherSignature() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val verifier = SandboxPluginTrustVerifier(
            PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded))
        )
        assertNull(verifier.verify(metadata, "$script // tampered"))
    }

    @Test fun rejectsMetadataChangedAfterPublisherSignature() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val verifier = SandboxPluginTrustVerifier(
            PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded))
        )
        assertNull(verifier.verify(metadata.copy(pluginUrl = "https://attacker.example/plugin.js"), script))
        assertNull(verifier.verify(metadata.copy(version = "2.0.0"), script))
        assertNull(verifier.verify(metadata.copy(pluginId = "other.plugin"), script))
    }

    @Test fun rejectsHttpAndCredentialBearingPluginUrls() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val verifier = SandboxPluginTrustVerifier(
            PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded))
        )
        assertNull(verifier.verify(metadata.copy(pluginUrl = "http://plugins.example/plugin.js"), script))
        assertNull(verifier.verify(metadata.copy(pluginUrl = "https://user:pass@plugins.example/plugin.js"), script))
        assertNull(verifier.verify(metadata.copy(pluginUrl = "https://plugins.example:8443/plugin.js"), script))
        assertNull(verifier.verify(metadata.copy(pluginUrl = "https://127.0.0.1/plugin.js"), script))
    }

    @Test fun rejectsMalformedSignaturesAndUnknownPublisherKeys() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val verifier = SandboxPluginTrustVerifier(
            PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded))
        )
        assertNull(verifier.verify(metadata.copy(signatureBase64 = "not-base64!"), script))
        assertNull(verifier.verify(metadata.copy(publisherKeyId = "unknown-key"), script))
    }

    private fun signedMetadata(pair: KeyPair): SignedSandboxPlugin {
        val unsigned = SignedSandboxPlugin(
            pluginId = "publisher.sample",
            pluginUrl = "https://plugins.example/provider.js",
            version = "1.2.3",
            scriptSha256 = SandboxIpcProtocol.sha256(script),
            publisherKeyId = "publisher-key-2026",
            signatureBase64 = ""
        )
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(pair.private)
        signer.update(SandboxPluginTrustVerifier.canonicalPayload(unsigned).toByteArray(Charsets.UTF_8))
        return unsigned.copy(signatureBase64 = Base64.getEncoder().encodeToString(signer.sign()))
    }

    private fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(256)
        generateKeyPair()
    }
}

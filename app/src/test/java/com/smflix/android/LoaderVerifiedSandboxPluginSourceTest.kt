package com.smflix.android

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LoaderVerifiedSandboxPluginSourceTest {
    private val metadataUrl = "https://plugins.example/provider.signed.json"
    private val scriptUrl = "https://plugins.example/provider.js"
    private val script = "globalThis.smflixPlugin = { search: async () => [] };"

    @Test
    fun resolvesMetadataButReturnsOnlyMatchingVerifiedScriptUrl() = runBlocking {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val loader = SandboxPluginSourceLoader(
            SandboxPluginDocumentFetcher { url, _ ->
                if (url == metadataUrl) FetchedPluginDocument(url, metadataJson(metadata))
                else FetchedPluginDocument(url, script.toByteArray(Charsets.UTF_8))
            },
            SandboxPluginTrustVerifier(PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded)))
        )
        val source = LoaderVerifiedSandboxPluginSource(
            loader,
            SignedPluginMetadataLocator { url -> if (url == scriptUrl) metadataUrl else null },
            SandboxPluginVersionPolicy { true }
        )

        val verified = source.load(scriptUrl)
        assertEquals(scriptUrl, verified.metadata.pluginUrl)
        assertEquals(script, verified.script)
    }

    @Test
    fun rejectsMissingMetadataMappingAndMismatchedSignedUrl() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val loader = SandboxPluginSourceLoader(
            SandboxPluginDocumentFetcher { url, _ ->
                if (url == metadataUrl) FetchedPluginDocument(url, metadataJson(metadata))
                else FetchedPluginDocument(url, script.toByteArray(Charsets.UTF_8))
            },
            SandboxPluginTrustVerifier(PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded)))
        )
        val noMapping = LoaderVerifiedSandboxPluginSource(loader, SignedPluginMetadataLocator { null }, SandboxPluginVersionPolicy { true })
        assertThrows(SecurityException::class.java) { runBlocking { noMapping.load(scriptUrl) } }

        val wrongMapping = LoaderVerifiedSandboxPluginSource(
            loader,
            SignedPluginMetadataLocator { metadataUrl },
            SandboxPluginVersionPolicy { true }
        )
        assertThrows(SecurityException::class.java) { runBlocking { wrongMapping.load("https://plugins.example/other.js") } }
    }

    private fun metadataJson(metadata: SignedSandboxPlugin) = JSONObject()
        .put("pluginId", metadata.pluginId)
        .put("pluginUrl", metadata.pluginUrl)
        .put("version", metadata.version)
        .put("scriptSha256", metadata.scriptSha256)
        .put("publisherKeyId", metadata.publisherKeyId)
        .put("signature", metadata.signatureBase64)
        .toString().toByteArray(Charsets.UTF_8)

    private fun signedMetadata(pair: KeyPair): SignedSandboxPlugin {
        val unsigned = SignedSandboxPlugin(
            "provider.sample", scriptUrl, "1.0.0", SandboxIpcProtocol.sha256(script),
            "pinned-publisher-v1", ""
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

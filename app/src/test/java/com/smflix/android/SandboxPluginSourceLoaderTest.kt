package com.smflix.android

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SandboxPluginSourceLoaderTest {
    private val metadataUrl = "https://plugins.example/provider.signed.json"
    private val scriptUrl = "https://plugins.example/provider.js"
    private val script = "globalThis.smflixPlugin = { search: async () => [] };"

    @Test
    fun loadsOnlyAfterMetadataAndScriptAreVerifiedByPinnedKey() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val fetched = mutableListOf<String>()
        val loader = loader(pair, metadata, script, fetched)

        val verified = loader.load(metadataUrl)

        assertEquals(listOf(metadataUrl, scriptUrl), fetched)
        assertEquals(script, verified.script)
        assertEquals("provider.sample", verified.metadata.pluginId)
    }

    @Test
    fun rejectsUnpinnedPublisherWithoutFetchingScript() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val fetched = mutableListOf<String>()
        val loader = SandboxPluginSourceLoader(
            fetcher(metadata, script, fetched),
            SandboxPluginTrustVerifier(PinnedPublisherKeys(emptyMap()))
        )

        assertThrows(SecurityException::class.java) { loader.load(metadataUrl) }
        assertEquals(listOf(metadataUrl, scriptUrl), fetched)
    }

    @Test
    fun rejectsMetadataRedirectBeforeLoadingScript() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val fetcher = SandboxPluginDocumentFetcher { url, _ ->
            if (url == metadataUrl) FetchedPluginDocument("https://evil.example/metadata.json", metadataBytes(metadata))
            else FetchedPluginDocument(url, script.toByteArray())
        }
        val loader = SandboxPluginSourceLoader(
            fetcher,
            SandboxPluginTrustVerifier(PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded)))
        )

        assertThrows(IllegalArgumentException::class.java) { loader.load(metadataUrl) }
    }

    @Test
    fun rejectsScriptRedirectEvenWhenBodyMatchesSignature() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val fetcher = SandboxPluginDocumentFetcher { url, _ ->
            if (url == metadataUrl) FetchedPluginDocument(url, metadataBytes(metadata))
            else FetchedPluginDocument("https://cdn.example/provider.js", script.toByteArray())
        }
        val loader = SandboxPluginSourceLoader(
            fetcher,
            SandboxPluginTrustVerifier(PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded)))
        )

        assertThrows(IllegalArgumentException::class.java) { loader.load(metadataUrl) }
    }

    @Test
    fun rejectsTamperedScriptAndOversizedDocuments() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val tampered = SandboxPluginSourceLoader(
            fetcher(metadata, "$script//tampered", mutableListOf()),
            SandboxPluginTrustVerifier(PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded)))
        )
        assertThrows(SecurityException::class.java) { tampered.load(metadataUrl) }

        val oversized = SandboxPluginSourceLoader(
            SandboxPluginDocumentFetcher { url, max ->
                FetchedPluginDocument(url, ByteArray(max + 1))
            },
            SandboxPluginTrustVerifier(PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded)))
        )
        assertThrows(IllegalArgumentException::class.java) { oversized.load(metadataUrl) }
    }

    @Test
    fun rejectsNonCanonicalAndNonHttpsMetadataUrls() {
        val pair = newKeyPair()
        val metadata = signedMetadata(pair)
        val loader = loader(pair, metadata, script, mutableListOf())
        assertThrows(IllegalArgumentException::class.java) { loader.load("http://plugins.example/provider.signed.json") }
        assertThrows(IllegalArgumentException::class.java) { loader.load("https://user:pass@plugins.example/provider.signed.json") }
    }

    private fun loader(
        pair: KeyPair,
        metadata: SignedSandboxPlugin,
        scriptBody: String,
        fetched: MutableList<String>
    ) = SandboxPluginSourceLoader(
        fetcher(metadata, scriptBody, fetched),
        SandboxPluginTrustVerifier(PinnedPublisherKeys(mapOf(metadata.publisherKeyId to pair.public.encoded)))
    )

    private fun fetcher(
        metadata: SignedSandboxPlugin,
        scriptBody: String,
        fetched: MutableList<String>
    ) = SandboxPluginDocumentFetcher { url, _ ->
        fetched += url
        if (url == metadataUrl) FetchedPluginDocument(url, metadataBytes(metadata))
        else FetchedPluginDocument(url, scriptBody.toByteArray(Charsets.UTF_8))
    }

    private fun metadataBytes(metadata: SignedSandboxPlugin): ByteArray = JSONObject()
        .put("pluginId", metadata.pluginId)
        .put("pluginUrl", metadata.pluginUrl)
        .put("version", metadata.version)
        .put("scriptSha256", metadata.scriptSha256)
        .put("publisherKeyId", metadata.publisherKeyId)
        .put("signature", metadata.signatureBase64)
        .toString().toByteArray(Charsets.UTF_8)

    private fun signedMetadata(pair: KeyPair): SignedSandboxPlugin {
        val unsigned = SignedSandboxPlugin(
            pluginId = "provider.sample",
            pluginUrl = scriptUrl,
            version = "1.0.0",
            scriptSha256 = SandboxIpcProtocol.sha256(script),
            publisherKeyId = "pinned-publisher-v1",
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

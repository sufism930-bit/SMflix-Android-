package com.smflix.android

import org.json.JSONObject
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Fetches a bounded HTTPS document through the app-owned, DNS-pinned transport.
 * Implementations must return the final URL after redirects; callers reject redirects
 * so signed metadata cannot silently change its retrieval origin.
 */
fun interface SandboxPluginDocumentFetcher {
    fun fetch(url: String, maxBytes: Int): FetchedPluginDocument
}

data class FetchedPluginDocument(
    val finalUrl: String,
    val body: ByteArray
)

/**
 * Loads publisher-signed plugin metadata and then its exact script. Trust is never
 * inherited from the repository: only SandboxPluginTrustVerifier's app-pinned key
 * source can mint a VerifiedSandboxPlugin.
 */
class SandboxPluginSourceLoader(
    private val fetcher: SandboxPluginDocumentFetcher,
    private val verifier: SandboxPluginTrustVerifier
) {
    fun load(metadataUrl: String): VerifiedSandboxPlugin {
        val safeMetadataUrl = canonicalHttpsUrl(metadataUrl)
        val metadataDocument = fetcher.fetch(safeMetadataUrl, MAX_METADATA_BYTES)
        require(canonicalHttpsUrl(metadataDocument.finalUrl) == safeMetadataUrl) {
            "Plugin metadata redirects are not allowed"
        }
        require(metadataDocument.body.size in 1..MAX_METADATA_BYTES) {
            "Plugin metadata document is empty or exceeds the limit"
        }
        val metadataJson = JSONObject(decodeUtf8(metadataDocument.body))
        val metadata = SignedSandboxPlugin(
            pluginId = metadataJson.getString("pluginId"),
            pluginUrl = canonicalHttpsUrl(metadataJson.getString("pluginUrl")),
            version = metadataJson.getString("version"),
            scriptSha256 = metadataJson.getString("scriptSha256"),
            publisherKeyId = metadataJson.getString("publisherKeyId"),
            signatureBase64 = metadataJson.getString("signature")
        )
        if (!verifier.isPublisherSignatureValid(metadata)) {
            throw SecurityException("Plugin publisher is not pinned or its signed metadata is invalid")
        }

        val scriptDocument = fetcher.fetch(metadata.pluginUrl, MAX_SCRIPT_BYTES)
        require(canonicalHttpsUrl(scriptDocument.finalUrl) == metadata.pluginUrl) {
            "Plugin script redirects are not allowed"
        }
        require(scriptDocument.body.size in 1..MAX_SCRIPT_BYTES) {
            "Plugin script is empty or exceeds the limit"
        }
        val script = decodeUtf8(scriptDocument.body)
        return verifier.verify(metadata, script)
            ?: throw SecurityException("Plugin publisher signature or script digest verification failed")
    }

    private fun canonicalHttpsUrl(value: String): String {
        val validated = SandboxHttpPolicy.validateTarget(value)
        val parsed = URL(value)
        val canonical = URL("https", validated.asciiHost, -1, parsed.file).toString()
        require(canonical == value) { "Plugin URLs must use canonical HTTPS form" }
        return canonical
    }

    private fun decodeUtf8(bytes: ByteArray): String =
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    companion object {
        const val MAX_METADATA_BYTES = 16 * 1024
        const val MAX_SCRIPT_BYTES = 512 * 1024
    }
}


/** Production adapter: plugin documents are fetched through the existing DNS-pinned broker. */
class BrokerSandboxPluginDocumentFetcher(
    private val transport: SandboxHttpTransport
) : SandboxPluginDocumentFetcher {
    override fun fetch(url: String, maxBytes: Int): FetchedPluginDocument {
        require(maxBytes in 1..SandboxPluginSourceLoader.MAX_SCRIPT_BYTES)
        val response = transport.execute(
            request = SandboxHttpRequestPolicy.Request(
                url = url,
                method = "GET",
                headers = mapOf("accept" to "application/json, text/plain, application/javascript, text/javascript")
            ),
            // Metadata is not authenticated yet. Use a fixed host-owned quota bucket;
            // never accept a plugin ID from the untrusted metadata document.
            pluginId = SOURCE_FETCH_QUOTA_ID,
            cancellationSignal = null
        )
        require(response.statusCode in 200..299) { "Plugin source request failed with HTTP ${response.statusCode}" }
        require(response.body.size <= maxBytes) { "Plugin source document exceeds the requested limit" }
        return FetchedPluginDocument(response.finalUrl, response.body.copyOf())
    }

    private companion object {
        const val SOURCE_FETCH_QUOTA_ID = "smflix-plugin-source-bootstrap"
    }
}

package com.smflix.android

import android.os.CancellationSignal
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class SandboxHttpBridgeTest {
    @Test fun derivesQuotaIdentityFromVerifiedPluginAndCopiesResponse() {
        var observedPluginId: String? = null
        var observedCancellation: CancellationSignal? = null
        val responseBytes = byteArrayOf(1, 2, 3)
        val transport = SandboxHttpTransport { _, pluginId, cancellation ->
            observedPluginId = pluginId
            observedCancellation = cancellation
            SandboxHttpBroker.Response(
                finalUrl = "https://media.example/catalog.json",
                statusCode = 200,
                contentType = "application/json",
                headers = mapOf("content-type" to "application/json"),
                body = responseBytes
            )
        }
        val plugin = VerifiedSandboxPlugin(
            metadata = SignedSandboxPlugin(
                pluginId = "trusted-provider",
                pluginUrl = "https://publisher.example/plugin.js",
                version = "1.0.0",
                scriptSha256 = "0".repeat(64),
                publisherKeyId = "publisher-key",
                signatureBase64 = "signature"
            ),
            script = "export default {}"
        )
        val cancellation = CancellationSignal()

        val result = SandboxHttpBridge(transport).execute(
            plugin,
            SandboxHttpRequestPolicy.Request("https://media.example/catalog.json"),
            cancellation
        )

        assertEquals("trusted-provider", observedPluginId)
        assertSame(cancellation, observedCancellation)
        assertEquals(200, result.statusCode)
        assertEquals("application/json", result.contentType)
        assertArrayEquals(responseBytes, result.body)
        assertNotSame(responseBytes, result.body)
        result.body[0] = 99
        assertEquals(1, responseBytes[0].toInt())
    }

    @Test fun forwardsTheOriginalRequestWithoutChangingItsUrl() {
        val request = SandboxHttpRequestPolicy.Request(
            url = "https://media.example/search?q=hello",
            method = "GET",
            headers = mapOf("accept" to "application/json")
        )
        var observedUrl: String? = null
        val transport = SandboxHttpTransport { received, _, _ ->
            observedUrl = received.url
            SandboxHttpBroker.Response(received.url, 204, "application/json", emptyMap(), byteArrayOf())
        }
        val plugin = VerifiedSandboxPlugin(
            SignedSandboxPlugin("provider-b", "https://publisher.example/plugin.js", "2.0.0",
                "0".repeat(64), "key-b", "signature"),
            "export default {}"
        )

        SandboxHttpBridge(transport).execute(plugin, request)

        assertEquals(request.url, observedUrl)
    }
}

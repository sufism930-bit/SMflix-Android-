package com.smflix.android

import android.os.CancellationSignal
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SandboxHttpMessageDispatcherTest {
    @Test fun dispatchUsesVerifiedPluginIdentityAndReturnsBrokerResponse() {
        var observedPluginId: String? = null
        var observedCancellation: CancellationSignal? = null
        val transport = SandboxHttpTransport { request, pluginId, cancellation ->
            observedPluginId = pluginId
            observedCancellation = cancellation
            SandboxHttpBroker.Response(
                finalUrl = request.url,
                statusCode = 200,
                contentType = "application/json",
                headers = mapOf("content-type" to "application/json"),
                body = "{}".toByteArray()
            )
        }
        val plugin = VerifiedSandboxPlugin(
            SignedSandboxPlugin(
                pluginId = "verified-plugin",
                pluginUrl = "https://publisher.example/plugin.js",
                version = "1.0.0",
                scriptSha256 = "0".repeat(64),
                publisherKeyId = "pinned-key",
                signatureBase64 = "signature"
            ),
            "export default {}"
        )
        val cancellation = CancellationSignal()
        val raw = JSONObject()
            .put("version", 1)
            .put("operation", "http")
            .put("requestId", "req_1")
            .put("request", JSONObject().put("url", "https://media.example/catalog.json"))
            .toString()

        val result = JSONObject(
            SandboxHttpMessageDispatcher(SandboxHttpBridge(transport))
                .dispatch(plugin, raw, cancellation)
        )

        assertEquals("verified-plugin", observedPluginId)
        assertEquals(cancellation, observedCancellation)
        assertEquals("req_1", result.getString("requestId"))
        assertEquals(200, result.getJSONObject("response").getInt("statusCode"))
    }

    @Test fun invalidMessageFailsClosedWithoutCallingTransport() {
        var called = false
        val transport = SandboxHttpTransport { _, _, _ ->
            called = true
            throw AssertionError("transport must not be called")
        }
        val plugin = VerifiedSandboxPlugin(
            SignedSandboxPlugin("plugin", "https://publisher.example/p.js", "1",
                "0".repeat(64), "key", "sig"),
            "export default {}"
        )

        val result = JSONObject(
            SandboxHttpMessageDispatcher(SandboxHttpBridge(transport))
                .dispatch(plugin, """{"version":1,"operation":"filesystem","requestId":"bad"}""")
        )

        assertFalse(called)
        assertFalse(result.getBoolean("ok"))
        assertEquals("HOST_REQUEST_FAILED", result.getJSONObject("error").getString("code"))
    }
}

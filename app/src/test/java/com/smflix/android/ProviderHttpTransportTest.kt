package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderHttpTransportTest {
    @Test
    fun providerJsonRequestsUseTheSharedHostBrokerAndParseObjects() {
        var capturedUrl = ""
        var capturedPluginId = ""
        var capturedAccept = ""
        val transport = SandboxHttpTransport { request, pluginId, cancellationSignal ->
            capturedUrl = request.url
            capturedPluginId = pluginId
            capturedAccept = request.headers["accept"].orEmpty()
            assertEquals(null, cancellationSignal)
            SandboxHttpBroker.Response(
                finalUrl = request.url,
                statusCode = 200,
                contentType = "application/json",
                headers = emptyMap(),
                body = """{"id":"sample.provider","version":"1.2.3"}""".toByteArray()
            )
        }

        ExtensionEngine.setProviderHttpTransportForTests(transport)
        try {
            val result = ExtensionEngine.fetchJson("https://providers.example/manifest.json")
            assertEquals("sample.provider", result.getString("id"))
            assertEquals("1.2.3", result.getString("version"))
            assertEquals("https://providers.example:443/manifest.json", capturedUrl)
            assertEquals("smflix-provider-engine", capturedPluginId)
            assertEquals("application/json", capturedAccept)
        } finally {
            ExtensionEngine.setProviderHttpTransportForTests(null)
        }
    }

    @Test
    fun providerJsonRequestsNormalizeTopLevelArrays() {
        val transport = SandboxHttpTransport { request, _, _ ->
            SandboxHttpBroker.Response(
                request.url,
                200,
                "application/json",
                emptyMap(),
                """[{"id":"one"},{"id":"two"}]""".toByteArray()
            )
        }
        ExtensionEngine.setProviderHttpTransportForTests(transport)
        try {
            val result = ExtensionEngine.fetchJson("https://providers.example/repo.json")
            assertEquals(2, result.getJSONArray("plugins").length())
            assertEquals("one", result.getJSONArray("plugins").getJSONObject(0).getString("id"))
        } finally {
            ExtensionEngine.setProviderHttpTransportForTests(null)
        }
    }

    @Test
    fun providerJsonRequestsRejectHttpBeforeCallingTransport() {
        var called = false
        val transport = SandboxHttpTransport { _, _, _ ->
            called = true
            error("Transport must not be called for HTTP URLs")
        }
        ExtensionEngine.setProviderHttpTransportForTests(transport)
        try {
            val result = runCatching { ExtensionEngine.fetchJson("http://providers.example/manifest.json") }
            assertTrue(result.isFailure)
            assertFalse(called)
        } finally {
            ExtensionEngine.setProviderHttpTransportForTests(null)
        }
    }

    @Test
    fun providerJsonRequestsRejectNonSuccessStatus() {
        val transport = SandboxHttpTransport { request, _, _ ->
            SandboxHttpBroker.Response(
                request.url,
                503,
                "application/json",
                emptyMap(),
                """{"error":"unavailable"}""".toByteArray()
            )
        }
        ExtensionEngine.setProviderHttpTransportForTests(transport)
        try {
            val result = runCatching {
                ExtensionEngine.fetchJson("https://providers.example/manifest.json")
            }
            assertTrue(result.isFailure)
            assertEquals("HTTP 503", result.exceptionOrNull()?.message)
        } finally {
            ExtensionEngine.setProviderHttpTransportForTests(null)
        }
    }
}

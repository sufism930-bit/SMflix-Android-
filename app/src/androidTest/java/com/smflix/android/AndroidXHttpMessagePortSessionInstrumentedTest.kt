package com.smflix.android

import android.content.Context
import androidx.javascriptengine.JavaScriptSandbox
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device-level smoke test for the real AndroidX isolate/message-port boundary.
 * Devices without the required provider features are explicitly skipped (fail closed).
 */
@RunWith(AndroidJUnit4::class)
class AndroidXHttpMessagePortSessionInstrumentedTest {

    @Test
    fun verifiedPluginHttpEnvelopeCrossesMessagePortAndUsesHostBroker() = runBlocking {
        assumeTrue("AndroidX JavaScriptEngine unavailable", JavaScriptSandbox.isSupported())

        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val sandbox = JavaScriptSandbox.createConnectedInstanceAsync(context)
            .get(30, TimeUnit.SECONDS)
        try {
            val required = AndroidXJsSandboxFeaturePolicy.requiredFeatures
            assumeTrue(
                "Runtime lacks required features: " +
                    required.filterNot(sandbox::isFeatureSupported).joinToString(),
                required.all(sandbox::isFeatureSupported)
            )

            val isolate = sandbox.createIsolate()
            try {
                val observedPluginId = AtomicReference<String?>()
                val transport = SandboxHttpTransport { request, pluginId, _ ->
                    observedPluginId.set(pluginId)
                    SandboxHttpBroker.Response(
                        finalUrl = request.url,
                        statusCode = 200,
                        contentType = "application/json",
                        headers = mapOf("content-type" to "application/json"),
                        body = """{"items":[]}""".toByteArray(Charsets.UTF_8)
                    )
                }
                val plugin = VerifiedSandboxPlugin(
                    SignedSandboxPlugin(
                        pluginId = "instrumented.publisher",
                        pluginUrl = "https://publisher.example/plugin.js",
                        version = "1.0.0",
                        scriptSha256 = "0".repeat(64),
                        publisherKeyId = "instrumented-key",
                        signatureBase64 = "test-only"
                    ),
                    "export default {}"
                )
                val dispatcher = SandboxHttpMessageDispatcher(SandboxHttpBridge(transport))

                AndroidXHttpMessagePortSession.open(
                    isolate = isolate,
                    channelName = "smflixHost",
                    plugin = plugin,
                    dispatcher = dispatcher
                ).use {
                    val rawRequest = JSONObject()
                        .put("version", 1)
                        .put("operation", "http")
                        .put("requestId", "device_req_1")
                        .put(
                            "request",
                            JSONObject().put("url", "https://catalog.example/catalog.json")
                        )
                        .toString()
                    val quotedRequest = JSONObject.quote(rawRequest)
                    val script = """
                        (async () => {
                          const port = await android.getNamedPort("smflixHost");
                          return await new Promise((resolve) => {
                            port.onmessage = (event) => resolve(event.data);
                            port.postMessage($quotedRequest);
                          });
                        })()
                    """.trimIndent()

                    val rawReply = isolate.evaluateJavaScriptAsync(script)
                        .get(20, TimeUnit.SECONDS)
                    val reply = JSONObject(rawReply)
                    assertEquals("instrumented.publisher", observedPluginId.get())
                    assertEquals("device_req_1", reply.getString("requestId"))
                    assertEquals(200, reply.getJSONObject("response").getInt("statusCode"))
                }
            } finally {
                isolate.close()
            }
        } finally {
            sandbox.close()
        }
    }
}

package com.smflix.android.addons

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.quickjs.QuickJs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/** Device-level smoke tests for the JNI pending-job bridge used by addon async providers. */
@RunWith(AndroidJUnit4::class)
class QuickJsPendingJobsInstrumentedTest {

    @Test
    fun promiseReactionRunsWhenPendingJobIsDrained() {
        val engine = QuickJs.create()
        try {
            engine.evaluate(
                """
                globalThis.__smflixPromiseValue = 0;
                Promise.resolve(17).then(function (value) {
                  globalThis.__smflixPromiseValue = value;
                });
                """.trimIndent(),
                "pending-job-promise-test.js"
            )

            assertTrue("Expected one Promise reaction job", engine.executePendingJob())
            val result = engine.evaluate("globalThis.__smflixPromiseValue", "pending-job-result.js")
            assertEquals(17, (result as Number).toInt())
        } finally {
            engine.close()
        }
    }

    @Test
    fun fetchPreservesLargeUtf8BodiesAndResponseMetadataForGetAndPost() {
        val engine = QuickJs.create()
        var expectedMethod = "GET"
        var expectedRequestBody = ""
        var responseBody = ""
        try {
            // Match production: install the Java bridge before evaluating the bootstrap.
            // QuickJS exposes each bridge as a global object, and that name cannot be rebound.
            engine.set("httpRequest", QuickJsHttpRequestBridge::class.java, object : QuickJsHttpRequestBridge {
                override fun httpRequest(url: String, requestMethod: String, requestBody: String, headersJson: String): String {
                    assertEquals(expectedMethod, requestMethod)
                    if (expectedMethod == "POST") assertEquals(expectedRequestBody, requestBody)
                    return JSONObject()
                        .put("status", 200)
                        .put("headers", JSONObject().put("Content-Type", "application/json; charset=utf-8"))
                        .put("body", responseBody)
                        .toString()
                }
            })
            engine.evaluate(IsolatedQuickJsAddonService.Companion.COMMON_JS_BOOTSTRAP, "smflix-addon-bootstrap-fetch-test.js")

            val cases = listOf(
                "GET" to ("A".repeat(300_000) + "雪🙂" + "B".repeat(20_000)),
                "POST" to ("C".repeat(500_000) + "é漢字" + "D".repeat(30_000))
            )
            cases.forEach { (method, payload) ->
                expectedMethod = method
                expectedRequestBody = if (method == "POST") "request-body" else ""
                val body = JSONObject().put("data", payload).toString()
                responseBody = body
                val expected = JSONObject.quote(body)
                val requestBodyLiteral = if (method == "POST") "\\\"request-body\\\"" else "undefined"
                engine.evaluate(
                    """
                    globalThis.__fetchExpected = $expected;
                    globalThis.__fetchCheck = null;
                    (async function () {
                      var response = await fetch("https://provider.invalid/test", {
                        method: "$method",
                        body: $requestBodyLiteral
                      });
                      var text = await response.text();
                      var parsed = await response.clone().json();
                      globalThis.__fetchCheck = JSON.stringify({
                        ok: response.ok,
                        status: response.status,
                        contentType: response.headers.get("content-type"),
                        textMatches: text === globalThis.__fetchExpected,
                        jsonMatches: parsed.data.length === ${payload.length},
                        jsonTailMatches: parsed.data.slice(-4) === ${JSONObject.quote(payload.takeLast(4))}
                      });
                    })();
                    """.trimIndent(),
                    "smflix-addon-fetch-$method.js"
                )
                var jobs = 0
                while (engine.executePendingJob() && jobs < 64) jobs++
                val check = engine.evaluate("globalThis.__fetchCheck", "smflix-addon-fetch-result.js") as? String
                val result = JSONObject(check ?: error("fetch $method did not complete"))
                assertTrue("$method response.ok", result.getBoolean("ok"))
                assertEquals(200, result.getInt("status"))
                assertEquals("application/json; charset=utf-8", result.getString("contentType"))
                assertTrue("$method text() must preserve the exact UTF-8 body", result.getBoolean("textMatches"))
                assertTrue("$method json() must parse the full large payload", result.getBoolean("jsonMatches"))
                assertTrue("$method UTF-8 tail must remain intact", result.getBoolean("jsonTailMatches"))
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun asyncAwaitContinuationDrainsToCompletion() {
        val engine = QuickJs.create()
        try {
            engine.evaluate(
                """
                globalThis.__smflixAsyncValue = 0;
                (async function () {
                  const first = await Promise.resolve(19);
                  const second = await Promise.resolve(23);
                  globalThis.__smflixAsyncValue = first + second;
                })();
                """.trimIndent(),
                "pending-job-async-test.js"
            )

            var jobs = 0
            while (engine.executePendingJob() && jobs < 32) {
                jobs++
            }
            assertTrue("Expected async Promise continuation jobs", jobs > 0)
            val result = engine.evaluate("globalThis.__smflixAsyncValue", "pending-job-async-result.js")
            assertEquals(42, (result as Number).toInt())
        } finally {
            engine.close()
        }
    }
}

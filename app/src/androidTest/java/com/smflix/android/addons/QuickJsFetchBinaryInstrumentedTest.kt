package com.smflix.android.addons

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.quickjs.QuickJs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QuickJsFetchBinaryInstrumentedTest {
    @Test
    fun fetchArrayBufferPreservesArbitraryBinaryBytes() {
        val expected = byteArrayOf(0x00, 0xff.toByte(), 0xc3.toByte(), 0x28, 0x80.toByte(), 0x7f)
        val wire = AddonHttpResponseWire.encode(
            206,
            """{"content-type":"application/octet-stream","x-smflix-test":"binary"}""",
            expected
        )
        val engine = QuickJs.create()
        try {
            engine.set("httpRequest", QuickJsHttpRequestBridge::class.java, object : QuickJsHttpRequestBridge {
                override fun httpRequest(url: String, method: String, body: String, headersJson: String): String {
                    assertEquals("https://unit.test/binary", url)
                    assertEquals("GET", method)
                    return wire
                }
            })
            engine.set("__parse_url", QuickJsUrlBridge::class.java, object : QuickJsUrlBridge {
                override fun parseUrl(url: String, base: String): String = AddonUrlParser.parse(url, base).toString()
            })
            engine.set("__plugin_sleep", QuickJsSleepBridge::class.java, object : QuickJsSleepBridge {
                override fun sleep(milliseconds: Long): String = "true"
            })
            engine.set("__random_bytes", QuickJsRandomBridge::class.java, object : QuickJsRandomBridge {
                override fun randomBytes(length: Int): String = org.json.JSONArray().toString()
            })
            engine.set("__cheerio", QuickJsCheerioBridge::class.java, AddonCheerioBridge())
            engine.evaluate(IsolatedQuickJsAddonService.COMMON_JS_BOOTSTRAP)
            engine.evaluate(
                """
                globalThis.__smflixBinaryTest = { done: false, result: null, error: null };
                fetch("https://unit.test/binary")
                  .then(function (response) {
                    if (response.status !== 206) throw new Error("unexpected status " + response.status);
                    if (response.headers.get("content-type") !== "application/octet-stream") {
                      throw new Error("content-type header was not preserved");
                    }
                    return response.arrayBuffer();
                  })
                  .then(function (buffer) {
                    var bytes = new Uint8Array(buffer);
                    var hex = Array.prototype.map.call(bytes, function (value) {
                      return (value < 16 ? "0" : "") + value.toString(16);
                    }).join("");
                    globalThis.__smflixBinaryTest.result = hex;
                    globalThis.__smflixBinaryTest.done = true;
                  })
                  .catch(function (error) {
                    globalThis.__smflixBinaryTest.error = String(error && error.message || error);
                    globalThis.__smflixBinaryTest.done = true;
                  });
                """.trimIndent()
            )
            var completed = false
            repeat(128) {
                if (!completed) {
                    engine.executePendingJob()
                    completed = engine.evaluate("globalThis.__smflixBinaryTest.done === true") as? Boolean ?: false
                }
            }
            assertEquals("QuickJS fetch promise did not complete", true, completed)
            val result = JSONObject(
                engine.evaluate("JSON.stringify(globalThis.__smflixBinaryTest)") as String
            )
            assertEquals(null, result.opt("error").takeUnless { it == JSONObject.NULL })
            assertEquals("00ffc328807f", result.getString("result"))
        } finally {
            engine.close()
        }
    }
}

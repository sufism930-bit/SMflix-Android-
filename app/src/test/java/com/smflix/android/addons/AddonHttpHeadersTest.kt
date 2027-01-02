package com.smflix.android.addons

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonHttpHeadersTest {
    @Test
    fun forwardsUsefulResponseHeadersAndFiltersHopByHopAndCookieHeaders() {
        val encoded = AddonHttpHeaders.encode(
            mapOf(
                "Content-Type" to listOf("application/json; charset=utf-8"),
                "Cache-Control" to listOf("no-store"),
                "Set-Cookie" to listOf("session=secret"),
                "Transfer-Encoding" to listOf("chunked")
            )
        )
        val headers = JSONObject(encoded)
        assertEquals("application/json; charset=utf-8", headers.getString("Content-Type"))
        assertEquals("no-store", headers.getString("Cache-Control"))
        assertFalse(headers.has("Set-Cookie"))
        assertFalse(headers.has("Transfer-Encoding"))
    }

    @Test
    fun enforcesHeaderCountAndSerializedByteLimits() {
        val many = (1..(AddonRunnerIpc.MAX_RESPONSE_HEADER_COUNT + 20))
            .associate { "X-Test-$it" to listOf("value-$it") }
        val encoded = AddonHttpHeaders.encode(many)
        val parsed = JSONObject(encoded)
        assertTrue(parsed.length() <= AddonRunnerIpc.MAX_RESPONSE_HEADER_COUNT)
        assertTrue(encoded.toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_RESPONSE_HEADERS_BYTES)
    }

    @Test
    fun rejectsNewlinesAndOversizedHeaderValues() {
        val encoded = AddonHttpHeaders.encode(
            mapOf(
                "X-Newline" to listOf("safe\r\nInjected: yes"),
                "X-Large" to listOf("x".repeat(5 * 1024)),
                "X-Keep" to listOf("ok")
            )
        )
        val parsed = JSONObject(encoded)
        assertFalse(parsed.has("X-Newline"))
        assertFalse(parsed.has("X-Large"))
        assertEquals("ok", parsed.getString("X-Keep"))
    }
}

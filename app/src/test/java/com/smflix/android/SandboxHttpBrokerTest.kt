package com.smflix.android

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxHttpBrokerTest {
    @Test fun redirectPost301And302SwitchesToGetAndDropsBody() {
        val body = byteArrayOf(1, 2, 3)
        listOf(301, 302).forEach { code ->
            val next = SandboxHttpRequestPolicy.redirectRequest(
                code, false, "POST", body, mapOf("accept" to "application/json", "content-type" to "text/plain")
            )
            assertEquals("GET", next.method)
            assertEquals(null, next.body)
            assertFalse(next.headers.containsKey("content-type"))
            assertTrue(next.headers.containsKey("accept"))
        }
    }

    @Test fun redirect303SwitchesToGetAndDropsBody() {
        val next = SandboxHttpRequestPolicy.redirectRequest(
            303, true, "POST", byteArrayOf(9), mapOf("content-type" to "text/plain")
        )
        assertEquals("GET", next.method)
        assertEquals(null, next.body)
        assertTrue(next.headers.isEmpty())
    }

    @Test fun redirect307And308PreserveBodyOnlyWithinSameOrigin() {
        val body = byteArrayOf(4, 5, 6)
        listOf(307, 308).forEach { code ->
            val next = SandboxHttpRequestPolicy.redirectRequest(
                code, true, "POST", body, mapOf("content-type" to "application/json")
            )
            assertEquals("POST", next.method)
            assertArrayEquals(body, next.body!!)
            assertFalse(next.body === body)
            assertFalse(runCatching {
                SandboxHttpRequestPolicy.redirectRequest(
                    code, false, "POST", body, mapOf("content-type" to "application/json")
                )
            }.isSuccess)
        }
    }

    @Test fun crossOriginGetRedirectRetainsOnlySafeNegotiationHeaders() {
        val original = mapOf("accept" to "application/json", "accept-language" to "en", "content-type" to "text/plain")
        val nextTarget = SandboxHttpPolicy.validateTarget("https://other.example/path")
        val safe = SandboxHttpRequestPolicy.headersForRedirect(
            "https://media.example/path", nextTarget, original
        )
        assertEquals(mapOf("accept" to "application/json", "accept-language" to "en"), safe)
    }

    @Test fun brokerRejectsInvalidRequestBeforeCallingDnsResolver() {
        var resolutions = 0
        val broker = SandboxHttpBroker(
            resolver = SandboxDnsPinning.Resolver {
                resolutions++
                emptyList()
            }
        )
        val invalid = SandboxHttpRequestPolicy.Request(
            url = "http://media.example/video",
            method = "GET"
        )
        assertFalse(runCatching { broker.execute(invalid, "test-plugin", null) }.isSuccess)
        assertEquals(0, resolutions)
    }

    @Test fun brokerValidatesDnsAnswersBeforeAttemptingTransport() {
        var resolutions = 0
        val broker = SandboxHttpBroker(
            resolver = SandboxDnsPinning.Resolver {
                resolutions++
                listOf(java.net.InetAddress.getByName("127.0.0.1"))
            }
        )
        val request = SandboxHttpRequestPolicy.Request(
            url = "https://media.example/catalog.json",
            method = "GET",
            headers = mapOf("accept" to "application/json")
        )
        assertFalse(runCatching { broker.execute(request, "test-plugin", null) }.isSuccess)
        assertEquals(1, resolutions)
    }
}

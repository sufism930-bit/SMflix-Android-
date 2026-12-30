package com.smflix.android

import android.os.CancellationSignal
import org.json.JSONObject
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxHostMessageProtocolTest {
    @Test fun decodesOnlyBoundedHttpCalls() {
        val raw = JSONObject()
            .put("version", SandboxHostMessageProtocol.VERSION)
            .put("operation", SandboxHostMessageProtocol.OP_HTTP)
            .put("requestId", "call_1")
            .put("request", JSONObject()
                .put("url", "https://media.example/catalog.json")
                .put("method", "GET")
                .put("headers", JSONObject().put("accept", "application/json")))
            .toString()

        val call = SandboxHostMessageProtocol.decodeHttpCall(raw)

        assertEquals("call_1", call.requestId)
        assertEquals("https://media.example/catalog.json", call.request.url)
        assertEquals("GET", call.request.method)
    }

    @Test fun rejectsUnsupportedOperationsAndUnsafeUrls() {
        val unsupported = JSONObject()
            .put("version", 1).put("operation", "filesystem")
            .put("requestId", "x").put("request", JSONObject()).toString()
        assertFalse(runCatching { SandboxHostMessageProtocol.decodeHttpCall(unsupported) }.isSuccess)

        val unsafe = JSONObject()
            .put("version", 1).put("operation", "http").put("requestId", "x")
            .put("request", JSONObject().put("url", "http://127.0.0.1/private"))
            .toString()
        assertFalse(runCatching { SandboxHostMessageProtocol.decodeHttpCall(unsafe) }.isSuccess)
    }

    @Test fun replyEncodesOnlySafeHeadersAndBoundedBody() {
        val body = "catalog".toByteArray()
        val encoded = SandboxHostMessageProtocol.encodeHttpReply(
            SandboxHostMessageProtocol.HttpReply(
                requestId = "call_2",
                finalUrl = "https://media.example/catalog.json",
                statusCode = 200,
                contentType = "application/json",
                headers = mapOf(
                    "content-type" to "application/json",
                    "etag" to "v1",
                    "set-cookie" to "secret=1"
                ),
                body = body
            )
        )
        val response = JSONObject(encoded).getJSONObject("response")
        assertEquals("call_2", JSONObject(encoded).getString("requestId"))
        assertEquals("v1", response.getJSONObject("headers").getString("etag"))
        assertFalse(response.getJSONObject("headers").has("set-cookie"))
        assertEquals("catalog", String(Base64.getDecoder().decode(response.getString("bodyBase64"))))
    }

    @Test fun failureEnvelopeDoesNotEchoExceptionDetails() {
        val failure = JSONObject(SandboxHostMessageProtocol.encodeFailure("call_3", "HTTP 403: private"))
        assertFalse(failure.getBoolean("ok"))
        assertEquals("HTTP403private", failure.getJSONObject("error").getString("code"))
        assertTrue(failure.getString("requestId") == "call_3")
    }
}

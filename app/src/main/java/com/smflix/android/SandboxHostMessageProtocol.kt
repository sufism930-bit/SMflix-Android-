package com.smflix.android

import android.util.Base64
import org.json.JSONObject

/**
 * Versioned JSON envelope for AndroidX JavaScriptEngine message ports.
 *
 * The JavaScript side can request only bounded HTTP operations. The host derives
 * plugin identity from VerifiedSandboxPlugin and performs all URL/DNS/redirect,
 * quota, MIME and byte-limit checks before returning a response.
 */
internal object SandboxHostMessageProtocol {
    const val VERSION = 1
    const val OP_HTTP = "http"
    const val MAX_MESSAGE_BYTES = 512 * 1024
    const val MAX_RESPONSE_BYTES = SandboxHttpPolicy.MAX_RESPONSE_BYTES
    private val safeResponseHeaders = setOf(
        "content-type", "cache-control", "etag", "last-modified"
    )

    data class HttpCall(
        val requestId: String,
        val request: SandboxHttpRequestPolicy.Request
    )

    data class HttpReply(
        val requestId: String,
        val finalUrl: String,
        val statusCode: Int,
        val contentType: String,
        val headers: Map<String, String>,
        val body: ByteArray
    )

    fun decodeHttpCall(raw: String): HttpCall {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_MESSAGE_BYTES) {
            "Sandbox host message exceeds the limit"
        }
        val json = JSONObject(raw)
        require(json.optInt("version", -1) == VERSION) { "Unsupported host message version" }
        require(json.optString("operation") == OP_HTTP) { "Unsupported host message operation" }
        val requestId = json.optString("requestId")
        require(requestId.matches(Regex("^[A-Za-z0-9_-]{1,64}$"))) { "Invalid host message ID" }
        val requestJson = json.getJSONObject("request")
        val headersJson = requestJson.optJSONObject("headers") ?: JSONObject()
        require(headersJson.length() <= SandboxHttpPolicy.MAX_HEADER_COUNT) {
            "Too many sandbox HTTP headers"
        }
        val headers = linkedMapOf<String, String>()
        val iterator = headersJson.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            headers[key] = headersJson.getString(key)
        }
        val body = if (requestJson.isNull("bodyBase64")) null else {
            val encoded = requestJson.getString("bodyBase64")
            require(encoded.length <= ((SandboxHttpPolicy.MAX_REQUEST_BODY_BYTES + 2) / 3) * 4 + 8) {
                "Sandbox HTTP request body exceeds the limit"
            }
            Base64.decode(encoded, Base64.DEFAULT).also {
                require(it.size <= SandboxHttpPolicy.MAX_REQUEST_BODY_BYTES) {
                    "Sandbox HTTP request body exceeds the limit"
                }
            }
        }
        val request = SandboxHttpRequestPolicy.Request(
            url = requestJson.getString("url"),
            method = requestJson.optString("method", "GET"),
            headers = headers,
            body = body
        )
        SandboxHttpRequestPolicy.validate(request)
        return HttpCall(requestId, request)
    }

    fun encodeHttpReply(reply: HttpReply): String {
        require(reply.requestId.matches(Regex("^[A-Za-z0-9_-]{1,64}$"))) { "Invalid host message ID" }
        SandboxHttpPolicy.validateTarget(reply.finalUrl)
        require(reply.statusCode in 100..599) { "Invalid HTTP status code" }
        SandboxHttpRequestPolicy.validateResponse(reply.contentType, reply.body.size.toLong())
        require(reply.body.size <= MAX_RESPONSE_BYTES) { "Sandbox HTTP response exceeds the limit" }
        val headers = JSONObject()
        reply.headers.forEach { (rawName, value) ->
            val name = rawName.lowercase()
            if (name in safeResponseHeaders && value.length <= 2048 &&
                value.none { it == '\\r' || it == '\\n' || it == '\\u0000' }) {
                headers.put(name, value)
            }
        }
        headers.put("content-type", reply.contentType)
        val encoded = JSONObject()
            .put("version", VERSION)
            .put("requestId", reply.requestId)
            .put("ok", true)
            .put("response", JSONObject()
                .put("finalUrl", reply.finalUrl)
                .put("statusCode", reply.statusCode)
                .put("contentType", reply.contentType)
                .put("headers", headers)
                .put("bodyBase64", Base64.encodeToString(reply.body, Base64.NO_WRAP)))
            .toString()
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_MESSAGE_BYTES) {
            "Sandbox host response exceeds the message limit"
        }
        return encoded
    }

    fun encodeFailure(requestId: String, code: String): String {
        require(requestId.matches(Regex("^[A-Za-z0-9_-]{1,64}$"))) { "Invalid host message ID" }
        val safeCode = code.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(64)
            .ifBlank { "HOST_REQUEST_FAILED" }
        return JSONObject()
            .put("version", VERSION)
            .put("requestId", requestId)
            .put("ok", false)
            .put("error", JSONObject().put("code", safeCode))
            .toString()
    }
}

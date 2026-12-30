package com.smflix.android

import java.net.URL
import java.util.Locale

/**
 * Strict, side-effect-free validation for requests made by an eventual host-owned
 * sandbox HTTP broker. This class does not resolve DNS or open sockets.
 */
object SandboxHttpRequestPolicy {
    private val allowedRequestHeaders = setOf("accept", "accept-language", "content-type")
    private val allowedRequestMediaTypes = setOf(
        "application/json",
        "application/x-www-form-urlencoded",
        "text/plain"
    )
    private val allowedResponseMediaTypes = setOf(
        "application/json",
        "application/manifest+json",
        "application/javascript",
        "text/javascript",
        "application/ecmascript",
        "text/html",
        "text/plain",
        "application/xml",
        "text/xml"
    )
    private val headerNamePattern = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,64}$")

    data class Request(
        val url: String,
        val method: String = "GET",
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray? = null
    )

    data class ValidatedRequest(
        val target: SandboxHttpPolicy.ValidatedTarget,
        val method: String,
        val headers: Map<String, String>,
        val body: ByteArray?
    )

    fun validate(request: Request): ValidatedRequest {
        val target = SandboxHttpPolicy.validateTarget(request.url)
        val method = request.method.uppercase(Locale.ROOT)
        require(method == "GET" || method == "POST") { "Sandbox HTTP method is not allowed" }

        val body = request.body
        require(body == null || body.size <= SandboxHttpPolicy.MAX_REQUEST_BODY_BYTES) {
            "Sandbox HTTP request body exceeds the limit"
        }
        require(method != "GET" || body == null || body.isEmpty()) {
            "GET requests cannot contain a body"
        }
        require(method != "POST" || body != null) { "POST requests require a bounded body" }

        require(request.headers.size <= SandboxHttpPolicy.MAX_HEADER_COUNT) {
            "Too many sandbox HTTP request headers"
        }
        val normalized = linkedMapOf<String, String>()
        request.headers.forEach { (rawName, rawValue) ->
            require(headerNamePattern.matches(rawName)) { "Invalid sandbox HTTP header name" }
            val name = rawName.lowercase(Locale.ROOT)
            require(name in allowedRequestHeaders) { "Sandbox HTTP header is not allowed: $name" }
            require(rawValue.length <= SandboxHttpPolicy.MAX_HEADER_VALUE_CHARS) {
                "Sandbox HTTP header value exceeds the limit"
            }
            require(rawValue.none { it == '\r' || it == '\n' || it == '\u0000' }) {
                "Sandbox HTTP header contains a control character"
            }
            require(!normalized.containsKey(name)) { "Duplicate sandbox HTTP header: $name" }
            if (name == "content-type") {
                val mediaType = rawValue.substringBefore(';').trim().lowercase(Locale.ROOT)
                require(mediaType in allowedRequestMediaTypes) {
                    "Sandbox HTTP request content type is not allowed"
                }
            }
            normalized[name] = rawValue.trim()
        }
        require(method != "POST" || normalized.containsKey("content-type")) {
            "POST requests require an allowed Content-Type"
        }
        return ValidatedRequest(target, method, normalized.toMap(), body?.copyOf())
    }

    /**
     * Only explicitly safe negotiation headers may cross an origin boundary.
     * Credentials and arbitrary plugin-controlled headers are never forwarded.
     */
    fun headersForRedirect(
        currentUrl: String,
        next: SandboxHttpPolicy.ValidatedTarget,
        headers: Map<String, String>
    ): Map<String, String> {
        val current = SandboxHttpPolicy.validateTarget(currentUrl)
        val sameOrigin = current.asciiHost == next.asciiHost && current.port == next.port
        return headers.filterKeys { key ->
            val normalized = key.lowercase(Locale.ROOT)
            normalized in allowedRequestHeaders && (sameOrigin || normalized != "content-type")
        }.mapKeys { it.key.lowercase(Locale.ROOT) }
    }


    data class RedirectRequest(
        val method: String,
        val body: ByteArray?,
        val headers: Map<String, String>
    )

    /** Applies browser-compatible redirect method rules without forwarding a body cross-origin. */
    fun redirectRequest(
        statusCode: Int,
        sameOrigin: Boolean,
        method: String,
        body: ByteArray?,
        headers: Map<String, String>
    ): RedirectRequest {
        require(statusCode in setOf(301, 302, 303, 307, 308)) { "Unsupported redirect status" }
        val switchToGet = statusCode == 303 || ((statusCode == 301 || statusCode == 302) && method == "POST")
        if (!switchToGet && !sameOrigin && method == "POST" && body != null) {
            throw SecurityException("Cross-origin redirect cannot forward a POST body")
        }
        val nextMethod = if (switchToGet) "GET" else method
        val nextBody = if (switchToGet) null else body?.copyOf()
        val nextHeaders = if (switchToGet) headers.filterKeys { it != "content-type" } else headers
        return RedirectRequest(nextMethod, nextBody, nextHeaders.toMap())
    }

    fun validateResponse(contentType: String?, responseBytes: Long) {
        require(responseBytes in 0..SandboxHttpPolicy.MAX_RESPONSE_BYTES.toLong()) {
            "Sandbox HTTP response exceeds the limit"
        }
        require(!contentType.isNullOrBlank()) { "Sandbox HTTP response has no Content-Type" }
        val mediaType = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        require(mediaType in allowedResponseMediaTypes) {
            "Sandbox HTTP response content type is not allowed"
        }
    }
}

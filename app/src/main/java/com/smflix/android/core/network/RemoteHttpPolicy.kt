package com.smflix.android.core.network

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * Shared outbound HTTP boundary for remote add-on/provider metadata.
 *
 * Every initial URL and redirect target is validated before a connection is opened.
 * Redirects are handled manually so a redirect cannot bypass host/IP restrictions.
 */
object RemoteHttpPolicy {
    data class ValidationMessages(
        val scheme: String = "Only HTTP(S) URLs are supported",
        val credentials: String = "URLs containing embedded credentials are not accepted",
        val missingHost: String = "URL host is missing",
        val localHost: String = "Local hosts are not allowed",
        val privateAddress: String = "Private or local network addresses are not allowed"
    )

    data class RequestOptions(
        val connectTimeoutMs: Int,
        val readTimeoutMs: Int,
        val maxBytes: Int = 2 * 1024 * 1024,
        val maxRedirects: Int = 3,
        val headers: Map<String, String> = emptyMap(),
        val readErrorBody: Boolean = false,
        val emptyBodyMessage: String = "Empty HTTP response",
        val redirectLimitMessage: String = "Too many redirects",
        val missingLocationMessage: String = "Redirect missing Location",
        val responseTooLargeMessage: String = "HTTP response exceeds size limit",
        val sameHostRedirectsOnly: Boolean = false,
        val crossHostRedirectMessage: String = "Cross-host redirects are not allowed"
    )

    data class TextResponse(val statusCode: Int, val body: String)

    fun validatePublicHttpUrl(
        address: String,
        messages: ValidationMessages = ValidationMessages()
    ): URL {
        val parsed = URL(address)
        require(parsed.protocol.equals("https", true) || parsed.protocol.equals("http", true)) {
            messages.scheme
        }
        require(parsed.userInfo == null) { messages.credentials }
        require(parsed.host.isNotBlank()) { messages.missingHost }
        val host = parsed.host.lowercase()
        require(host !in setOf("localhost", "localhost.localdomain")) { messages.localHost }
        val resolved = InetAddress.getAllByName(parsed.host)
        require(resolved.isNotEmpty() && resolved.all { ip ->
            !isDisallowedAddress(ip)
        }) { messages.privateAddress }
        return parsed
    }

    /**
     * Rejects non-public address classes beyond the JVM generic local-address flags.
     * Java's isSiteLocalAddress does not cover IPv6 unique-local (fc00::/7)
     * or IPv4 shared address space (100.64.0.0/10).
     */
    internal fun isDisallowedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return true

        val bytes = address.address.map { it.toInt() and 0xff }
        if (bytes.size == 16) {
            return (bytes[0] and 0xfe) == 0xfc
        }
        if (bytes.size == 4) {
            return bytes[0] == 100 && bytes[1] in 64..127
        }
        return true
    }

    fun getText(
        address: String,
        options: RequestOptions,
        validationMessages: ValidationMessages = ValidationMessages()
    ): TextResponse {
        var current = address
        for (hop in 0..options.maxRedirects) {
            validatePublicHttpUrl(current, validationMessages)
            val connection = (URL(current).openConnection() as HttpURLConnection)
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "GET"
                connection.connectTimeout = options.connectTimeoutMs
                connection.readTimeout = options.readTimeoutMs
                options.headers.forEach { (name, value) ->
                    connection.setRequestProperty(name, value)
                }
                val status = connection.responseCode
                if (status in 300..399) {
                    require(hop < options.maxRedirects) { options.redirectLimitMessage }
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException(options.missingLocationMessage)
                    val redirect = URL(URL(current), location)
                    if (options.sameHostRedirectsOnly) {
                        require(sameOriginRedirectAllowed(URL(current), redirect)) {
                            options.crossHostRedirectMessage
                        }
                    }
                    current = redirect.toString()
                    continue
                }
                val stream = when {
                    status in 200..299 -> connection.inputStream
                    options.readErrorBody -> connection.errorStream
                    else -> null
                }
                val body = stream?.use {
                    readLimited(it, options.maxBytes, options.responseTooLargeMessage)
                } ?: if (status in 200..299 || options.readErrorBody) {
                    throw IllegalStateException(options.emptyBodyMessage)
                } else {
                    ""
                }
                return TextResponse(status, body)
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException(options.redirectLimitMessage)
    }


    /**
     * Performs a bounded JSON POST. Only 307/308 redirects are followed so the
     * method and request body are never silently rewritten as GET.
     */
    fun postText(
        address: String,
        body: String,
        options: RequestOptions,
        contentType: String = "application/json",
        validationMessages: ValidationMessages = ValidationMessages()
    ): TextResponse {
        var current = address
        val payload = encodePostBody(body)
        for (hop in 0..options.maxRedirects) {
            validatePublicHttpUrl(current, validationMessages)
            val connection = URL(current).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "POST"
                connection.connectTimeout = options.connectTimeoutMs
                connection.readTimeout = options.readTimeoutMs
                connection.doOutput = true
                options.headers.forEach { (name, value) ->
                    connection.setRequestProperty(name, value)
                }
                connection.setRequestProperty("Content-Type", contentType)
                connection.setFixedLengthStreamingMode(payload.size)
                connection.outputStream.use { it.write(payload) }
                val status = connection.responseCode
                if (status in 300..399) {
                    require(shouldFollowPostRedirect(status)) {
                        "POST redirect must preserve the request method"
                    }
                    require(hop < options.maxRedirects) { options.redirectLimitMessage }
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException(options.missingLocationMessage)
                    val redirect = URL(URL(current), location)
                    require(sameOriginRedirectAllowed(URL(current), redirect)) {
                        options.crossHostRedirectMessage
                    }
                    current = redirect.toString()
                    continue
                }
                val stream = if (status in 200..299) connection.inputStream else null
                val response = stream?.use {
                    readLimited(it, options.maxBytes, options.responseTooLargeMessage)
                } ?: if (status in 200..299) {
                    throw IllegalStateException(options.emptyBodyMessage)
                } else ""
                return TextResponse(status, response)
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException(options.redirectLimitMessage)
    }

    /**
     * Keeps credential-bearing provider requests on the same origin across redirects.
     * A host-only comparison is insufficient: changing ports or downgrading HTTPS
     * could otherwise forward authorization/custom headers to a different endpoint.
     */
    internal fun sameOriginRedirectAllowed(current: URL, redirect: URL): Boolean =
        current.protocol.equals(redirect.protocol, ignoreCase = true) &&
            current.host.equals(redirect.host, ignoreCase = true) &&
            effectivePort(current) == effectivePort(redirect)

    private fun effectivePort(url: URL): Int = when {
        url.port >= 0 -> url.port
        url.protocol.equals("https", ignoreCase = true) -> 443
        url.protocol.equals("http", ignoreCase = true) -> 80
        else -> url.defaultPort
    }

    /** UTF-8 encoding shared by POST execution and focused JVM regression tests. */
    internal fun encodePostBody(body: String): ByteArray = body.toByteArray(Charsets.UTF_8)

    /** POST may only follow redirects that explicitly preserve method and body. */
    internal fun shouldFollowPostRedirect(statusCode: Int): Boolean =
        statusCode == 307 || statusCode == 308

    data class ProbeResponse(
        val statusCode: Int,
        val contentType: String,
        val finalUrl: String,
        val bodyPrefix: ByteArray
    )

    /**
     * Performs a bounded GET probe for media inspection. Redirects are validated
     * individually and only a small response prefix is read.
     */
    fun getBytePrefix(
        address: String,
        headers: Map<String, String>,
        rangeHeader: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        maxBytes: Int = 1024,
        maxRedirects: Int = 5
    ): ProbeResponse {
        require(maxBytes > 0) { "Probe byte limit must be positive" }
        require(maxRedirects >= 0) { "Redirect limit cannot be negative" }
        var current = address
        var requestHeaders = headers
        for (hop in 0..maxRedirects) {
            validatePublicHttpUrl(current)
            val connection = URL(current).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = connectTimeoutMs
                connection.readTimeout = readTimeoutMs
                connection.requestMethod = "GET"
                connection.setRequestProperty("Range", rangeHeader)
                connection.setRequestProperty("Accept", "*/*")
                requestHeaders.forEach { (name, value) ->
                    if (name.isNotBlank() && value.isNotBlank()) connection.setRequestProperty(name, value)
                }
                val status = connection.responseCode
                if (status in 300..399) {
                    require(hop < maxRedirects) { "Too many stream redirects" }
                    val location = connection.getHeaderField("Location")
                        ?: throw IllegalStateException("HTTP $status redirect did not include a Location header")
                    val redirect = URL(URL(current), location)
                    requestHeaders = headersAfterProbeRedirect(requestHeaders, URL(current), redirect)
                    current = redirect.toString()
                    continue
                }
                val contentType = connection.contentType.orEmpty().substringBefore(';').trim()
                val stream = if (status >= 400) connection.errorStream else connection.inputStream
                val prefix = runCatching {
                    stream?.use { readBytePrefix(it, maxBytes) } ?: byteArrayOf()
                }.getOrDefault(byteArrayOf())
                return ProbeResponse(status, contentType, current, prefix)
            } finally {
                connection.disconnect()
            }
        }
        throw IllegalStateException("Too many stream redirects")
    }

    /**
     * Cross-origin media redirects may legitimately lead to a CDN. Follow them,
     * but do not forward provider credentials or arbitrary custom headers there.
     * A conservative allowlist retains only headers commonly needed for media
     * negotiation; once removed, sensitive headers stay removed for later hops.
     */
    internal fun headersAfterProbeRedirect(
        headers: Map<String, String>,
        current: URL,
        redirect: URL
    ): Map<String, String> {
        if (sameOriginRedirectAllowed(current, redirect)) return headers
        val safeCrossOriginHeaders = setOf("accept", "accept-language", "user-agent", "referer")
        return headers.filterKeys { name -> name.lowercase() in safeCrossOriginHeaders }
    }

    internal fun readBytePrefix(input: InputStream, maxBytes: Int): ByteArray {
        require(maxBytes > 0) { "Probe byte limit must be positive" }
        val buffer = ByteArray(maxBytes)
        val count = input.read(buffer)
        return if (count <= 0) byteArrayOf() else buffer.copyOf(count)
    }

    internal fun readLimited(
        input: InputStream,
        maxBytes: Int,
        tooLargeMessage: String
    ): String {
        require(maxBytes >= 0) { "Response byte limit cannot be negative" }
        val output = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(4096)
        var count = 0
        while (true) {
            if (count == maxBytes) {
                require(input.read() == -1) { tooLargeMessage }
                break
            }
            val requested = minOf(buffer.size, maxBytes - count)
            val read = input.read(buffer, 0, requested)
            if (read < 0) break
            if (read == 0) continue
            output.write(buffer, 0, read)
            count += read
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }
}

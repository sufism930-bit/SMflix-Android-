package com.smflix.android.core.network

import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Shared outbound HTTP boundary. OkHttp's custom DNS resolver validates and returns
 * the exact InetAddress list used by its socket route planner. This closes the
 * validate-then-resolve-again gap present when URLConnection resolves a hostname
 * independently after a preliminary DNS check.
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

    data class TextResponse(
        val statusCode: Int,
        val body: String,
        val responseHeaders: Map<String, List<String>> = emptyMap()
    )

    /**
     * Streaming response for media bytes. The response stays open until close() is called;
     * callers must close it even when opening or reading fails.
     */
    class StreamingResponse internal constructor(
        val statusCode: Int,
        val finalUrl: String,
        val responseHeaders: Map<String, List<String>>,
        val contentLength: Long,
        val body: InputStream?,
        private val closeAction: () -> Unit
    ) : java.io.Closeable {
        override fun close() = closeAction()
    }

    /**
     * Opens a bounded-redirect, DNS-pinned GET without buffering media bytes in memory.
     * Range requests are preserved across redirects; provider credentials are stripped
     * whenever a redirect changes origin.
     */
    fun openStream(
        address: String,
        headers: Map<String, String>,
        rangeHeader: String?,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 30_000,
        maxRedirects: Int = 5
    ): StreamingResponse {
        require(maxRedirects >= 0) { "Redirect limit cannot be negative" }
        val options = RequestOptions(
            connectTimeoutMs = connectTimeoutMs,
            readTimeoutMs = readTimeoutMs,
            maxRedirects = maxRedirects
        )
        val client = newClient(options)
        var current = address
        val safeMediaHeaders = headers.toMutableMap().apply {
            removeHeaderCaseInsensitive("Range")
            removeHeaderCaseInsensitive("Accept-Encoding")
            put("Accept-Encoding", "identity")
            if (!rangeHeader.isNullOrBlank()) put("Range", rangeHeader)
        }
        var requestHeaders = safeMediaHeaders.toMap()
        for (hop in 0..maxRedirects) {
            validatePublicHttpUrl(current)
            val request = requestBuilder(current, requestHeaders).get().build()
            val response = client.newCall(request).execute()
            if (shouldFollowGetRedirect(response.code)) {
                val location = response.header("Location")
                response.close()
                require(hop < maxRedirects) { "Too many stream redirects" }
                val redirectLocation = location
                    ?: throw IllegalStateException("Stream redirect missing Location")
                val currentUrl = URL(current)
                val redirect = URL(currentUrl, redirectLocation)
                requestHeaders = headersAfterMediaRedirect(requestHeaders, currentUrl, redirect)
                current = redirect.toString()
                continue
            }
            val responseBody = response.body
            return StreamingResponse(
                statusCode = response.code,
                finalUrl = response.request.url.toString(),
                responseHeaders = response.headers.toMultimap(),
                contentLength = responseBody?.contentLength() ?: -1L,
                body = responseBody?.byteStream(),
                closeAction = { response.close() }
            )
        }
        throw IllegalStateException("Too many stream redirects")
    }

    private fun MutableMap<String, String>.removeHeaderCaseInsensitive(name: String) {
        keys.filter { it.equals(name, ignoreCase = true) }.forEach { remove(it) }
    }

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
        resolvePublicAddresses(parsed.host, { InetAddress.getAllByName(it) }, messages.localHost, messages.privateAddress)
        return parsed
    }

    /**
     * Resolve and validate every answer as one set. The returned addresses are
     * passed directly to OkHttp's route planner; OkHttp retains the original URL
     * hostname for HTTP Host, TLS SNI, and certificate hostname verification.
     */
    internal fun resolvePublicAddresses(
        hostname: String,
        lookup: (String) -> Array<InetAddress>,
        localHostMessage: String = "Local hosts are not allowed",
        privateAddressMessage: String = "Private or local network addresses are not allowed"
    ): List<InetAddress> {
        require(hostname.isNotBlank()) { "URL host is missing" }
        require(hostname.lowercase() !in setOf("localhost", "localhost.localdomain")) {
            localHostMessage
        }
        val resolved = lookup(hostname)
        require(resolved.isNotEmpty() && resolved.all { ip -> !isDisallowedAddress(ip) }) {
            privateAddressMessage
        }
        return resolved.toList()
    }

    /** DNS callback used by every actual OkHttp connection, not just preflight validation. */
    internal fun createPublicDns(lookup: (String) -> Array<InetAddress>): Dns =
        object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                resolvePublicAddresses(hostname, lookup)
        }

    /**
     * Rejects non-public address classes beyond JVM generic local-address flags.
     * Explicitly covers IPv6 unique-local (fc00::/7), IPv4 shared space
     * (100.64.0.0/10), and IPv4-mapped IPv6 representations.
     */
    internal fun isDisallowedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return true

        val bytes = address.address.map { it.toInt() and 0xff }
        if (bytes.size == 16) {
            if ((bytes[0] and 0xfe) == 0xfc) return true
            // IPv6 discard-only and documentation/benchmarking/ORCHID ranges are not public endpoints.
            if (bytes[0] == 0x01 && bytes.drop(1).take(7).all { it == 0 }) return true // 0100::/64
            if (bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x0d && bytes[3] == 0xb8) return true // 2001:db8::/32
            if (bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x00 && bytes[3] == 0x02 &&
                bytes[4] == 0x00 && bytes[5] == 0x00) return true // 2001:2::/48
            if (bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x00 &&
                (bytes[3] and 0xf0) == 0x10) return true // 2001:10::/28 (ORCHID)
            if (bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x00 &&
                (bytes[3] and 0xf0) == 0x20) return true // 2001:20::/28 (ORCHIDv2)
            if (bytes[0] == 0x3f && (bytes[1] and 0xf0) == 0xf0) return true // 3fff::/20 documentation
            val mappedV4 = bytes.take(10).all { it == 0 } && bytes[10] == 0xff && bytes[11] == 0xff
            if (mappedV4) return isDisallowedIpv4(bytes.takeLast(4))
            return false
        }
        if (bytes.size == 4) return isDisallowedIpv4(bytes)
        return true
    }

    private fun isDisallowedIpv4(bytes: List<Int>): Boolean {
        if (bytes.size != 4) return true
        val first = bytes[0]
        val second = bytes[1]
        val third = bytes[2]
        return when {
            first == 0 || first == 10 || first == 127 || first >= 224 -> true
            first == 100 && second in 64..127 -> true
            first == 169 && second == 254 -> true
            first == 172 && second in 16..31 -> true
            first == 192 && second == 168 -> true
            first == 192 && second == 0 && third == 0 -> true
            first == 192 && second == 0 && third == 2 -> true
            first == 192 && second == 88 && third == 99 -> true
            first == 198 && second in 18..19 -> true
            first == 198 && second == 51 && third == 100 -> true
            first == 203 && second == 0 && third == 113 -> true
            else -> false
        }
    }

    private fun newClient(options: RequestOptions): OkHttpClient =
        OkHttpClient.Builder()
            .dns(createPublicDns { InetAddress.getAllByName(it) })
            .followRedirects(false)
            .followSslRedirects(false)
            // Do not delegate target DNS resolution to an HTTP proxy; the socket must use our pinned IPs.
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(options.connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(options.readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .build()

    private fun requestBuilder(
        address: String,
        headers: Map<String, String>
    ): Request.Builder {
        return Request.Builder().url(address).apply {
            headers.forEach { (name, value) -> header(name, value) }
        }
    }

    data class ByteResponse(
        val statusCode: Int,
        val body: ByteArray,
        val responseHeaders: Map<String, List<String>> = emptyMap()
    )

    /** Bounded binary GET; preserves response bytes without UTF-8 decoding. */
    fun getBytes(
        address: String,
        options: RequestOptions,
        validationMessages: ValidationMessages = ValidationMessages()
    ): ByteResponse {
        var current = address
        var requestHeaders = options.headers
        val client = newClient(options)
        for (hop in 0..options.maxRedirects) {
            validatePublicHttpUrl(current, validationMessages)
            val response = client.newCall(requestBuilder(current, requestHeaders).get().build()).execute()
            val status = response.code
            if (shouldFollowGetRedirect(status)) {
                val location = response.header("Location")
                response.close()
                require(hop < options.maxRedirects) { options.redirectLimitMessage }
                val redirectLocation = location ?: throw IllegalStateException(options.missingLocationMessage)
                val currentUrl = URL(current)
                val redirect = URL(currentUrl, redirectLocation)
                if (options.sameHostRedirectsOnly) {
                    require(sameOriginRedirectAllowed(currentUrl, redirect)) { options.crossHostRedirectMessage }
                }
                requestHeaders = headersAfterGetRedirect(requestHeaders, currentUrl, redirect)
                current = redirect.toString()
                continue
            }
            try {
                val responseBody = response.body
                val bytes = if (responseBody != null && (status in 200..299 || options.readErrorBody)) {
                    responseBody.byteStream().use {
                        readLimitedBytes(it, options.maxBytes, options.responseTooLargeMessage)
                    }
                } else byteArrayOf()
                if (status in 200..299 && responseBody == null) {
                    throw IllegalStateException(options.emptyBodyMessage)
                }
                return ByteResponse(status, bytes, response.headers.toMultimap())
            } finally {
                response.close()
            }
        }
        throw IllegalStateException(options.redirectLimitMessage)
    }

    fun getText(
        address: String,
        options: RequestOptions,
        validationMessages: ValidationMessages = ValidationMessages()
    ): TextResponse {
        var current = address
        var requestHeaders = options.headers
        val client = newClient(options)
        for (hop in 0..options.maxRedirects) {
            validatePublicHttpUrl(current, validationMessages)
            val request = requestBuilder(current, requestHeaders).get().build()
            val response = client.newCall(request).execute()
            val status = response.code
            if (shouldFollowGetRedirect(status)) {
                val location = response.header("Location")
                response.close()
                require(hop < options.maxRedirects) { options.redirectLimitMessage }
                val redirectLocation = location
                    ?: throw IllegalStateException(options.missingLocationMessage)
                val currentUrl = URL(current)
                val redirect = URL(currentUrl, redirectLocation)
                if (options.sameHostRedirectsOnly) {
                    require(sameOriginRedirectAllowed(currentUrl, redirect)) {
                        options.crossHostRedirectMessage
                    }
                }
                // Never forward provider credentials or custom headers to a different origin.
                requestHeaders = headersAfterGetRedirect(requestHeaders, currentUrl, redirect)
                current = redirect.toString()
                continue
            }
            try {
                val responseBody = response.body
                val body = if (responseBody != null && (status in 200..299 || options.readErrorBody)) {
                    responseBody.byteStream().use {
                        readLimited(it, options.maxBytes, options.responseTooLargeMessage)
                    }
                } else {
                    ""
                }
                if (status in 200..299 && responseBody == null) {
                    throw IllegalStateException(options.emptyBodyMessage)
                }
                if (options.readErrorBody && status !in 200..299 && responseBody == null) {
                    throw IllegalStateException(options.emptyBodyMessage)
                }
                return TextResponse(status, body, response.headers.toMultimap())
            } finally {
                response.close()
            }
        }
        throw IllegalStateException(options.redirectLimitMessage)
    }

    /** Bounded POST returning exact response bytes; only 307/308 preserve method/body. */
    fun postBytes(
        address: String,
        body: ByteArray,
        options: RequestOptions,
        contentType: String = "application/json",
        validationMessages: ValidationMessages = ValidationMessages()
    ): ByteResponse {
        var current = address
        val payload = body.copyOf()
        val client = newClient(options)
        for (hop in 0..options.maxRedirects) {
            validatePublicHttpUrl(current, validationMessages)
            val request = requestBuilder(current, options.headers)
                .post(payload.toRequestBody(contentType.toMediaType()))
                .build()
            val response = client.newCall(request).execute()
            val status = response.code
            if (shouldFollowGetRedirect(status)) {
                val location = response.header("Location")
                response.close()
                require(shouldFollowPostRedirect(status)) {
                    "POST redirect must preserve the request method"
                }
                require(hop < options.maxRedirects) { options.redirectLimitMessage }
                val redirectLocation = location
                    ?: throw IllegalStateException(options.missingLocationMessage)
                val redirect = URL(URL(current), redirectLocation)
                require(sameOriginRedirectAllowed(URL(current), redirect)) {
                    options.crossHostRedirectMessage
                }
                current = redirect.toString()
                continue
            }
            try {
                val responseBody = response.body
                val responseBytes = if (responseBody != null && (status in 200..299 || options.readErrorBody)) {
                    responseBody.byteStream().use {
                        readLimitedBytes(it, options.maxBytes, options.responseTooLargeMessage)
                    }
                } else {
                    byteArrayOf()
                }
                if (status in 200..299 && responseBody == null) {
                    throw IllegalStateException(options.emptyBodyMessage)
                }
                return ByteResponse(status, responseBytes, response.headers.toMultimap())
            } finally {
                response.close()
            }
        }
        throw IllegalStateException(options.redirectLimitMessage)
    }

    /** UTF-8 text convenience wrapper over the byte-preserving POST implementation. */
    fun postText(
        address: String,
        body: String,
        options: RequestOptions,
        contentType: String = "application/json",
        validationMessages: ValidationMessages = ValidationMessages()
    ): TextResponse {
        val response = postBytes(
            address, encodePostBody(body), options, contentType, validationMessages
        )
        return TextResponse(
            response.statusCode,
            response.body.toString(Charsets.UTF_8),
            response.responseHeaders
        )
    }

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

    internal fun encodePostBody(body: String): ByteArray = body.toByteArray(Charsets.UTF_8)

    internal fun shouldFollowGetRedirect(statusCode: Int): Boolean =
        statusCode == 301 || statusCode == 302 || statusCode == 303 ||
            statusCode == 307 || statusCode == 308

    internal fun shouldFollowPostRedirect(statusCode: Int): Boolean =
        statusCode == 307 || statusCode == 308

    data class ProbeResponse(
        val statusCode: Int,
        val contentType: String,
        val finalUrl: String,
        val bodyPrefix: ByteArray
    )

    /** Bounded GET probe for media inspection with DNS checks at socket connection time. */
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
        val options = RequestOptions(connectTimeoutMs, readTimeoutMs, maxBytes, maxRedirects)
        val client = newClient(options)
        var current = address
        var requestHeaders = headers
        for (hop in 0..maxRedirects) {
            validatePublicHttpUrl(current)
            val request = Request.Builder().url(current).apply {
                header("Range", rangeHeader)
                header("Accept", "*/*")
                requestHeaders.forEach { (name, value) ->
                    if (name.isNotBlank() && value.isNotBlank()) header(name, value)
                }
            }.get().build()
            val response = client.newCall(request).execute()
            val status = response.code
            if (shouldFollowGetRedirect(status)) {
                val location = response.header("Location")
                response.close()
                require(hop < maxRedirects) { "Too many stream redirects" }
                val redirectLocation = location
                    ?: throw IllegalStateException("HTTP $status redirect did not include a Location header")
                val redirect = URL(URL(current), redirectLocation)
                requestHeaders = headersAfterProbeRedirect(requestHeaders, URL(current), redirect)
                current = redirect.toString()
                continue
            }
            try {
                val contentType = response.header("Content-Type").orEmpty().substringBefore(';').trim()
                val prefix = runCatching {
                    response.body?.byteStream()?.use { readBytePrefix(it, maxBytes) } ?: byteArrayOf()
                }.getOrDefault(byteArrayOf())
                return ProbeResponse(status, contentType, current, prefix)
            } finally {
                response.close()
            }
        }
        throw IllegalStateException("Too many stream redirects")
    }

    /** Preserve request headers only while a redirect remains on the same origin. */
    internal fun headersAfterGetRedirect(
        headers: Map<String, String>,
        current: URL,
        redirect: URL
    ): Map<String, String> = headersAfterCrossOriginRedirect(current, redirect, headers)


    /** Preserve only non-sensitive media protocol headers across cross-origin redirects. */
    internal fun headersAfterMediaRedirect(
        headers: Map<String, String>,
        current: URL,
        redirect: URL
    ): Map<String, String> {
        if (sameOriginRedirectAllowed(current, redirect)) return headers
        val safeHeaders = setOf("accept", "accept-language", "user-agent", "range", "accept-encoding")
        return headers.filterKeys { name -> name.lowercase() in safeHeaders }
    }

    internal fun headersAfterProbeRedirect(
        headers: Map<String, String>,
        current: URL,
        redirect: URL
    ): Map<String, String> = headersAfterCrossOriginRedirect(current, redirect, headers)

    private fun headersAfterCrossOriginRedirect(
        current: URL,
        redirect: URL,
        headers: Map<String, String>
    ): Map<String, String> {
        if (sameOriginRedirectAllowed(current, redirect)) return headers
        val safeCrossOriginHeaders = setOf("accept", "accept-language", "user-agent")
        return headers.filterKeys { name -> name.lowercase() in safeCrossOriginHeaders }
    }

    internal fun readLimitedBytes(input: InputStream, maxBytes: Int, tooLargeMessage: String): ByteArray {
        require(maxBytes >= 0) { "Response byte limit cannot be negative" }
        val output = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(8192)
        var count = 0
        while (true) {
            if (count == maxBytes) {
                require(input.read() == -1) { tooLargeMessage }
                break
            }
            val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - count))
            if (read < 0) break
            if (read == 0) continue
            output.write(buffer, 0, read)
            count += read
        }
        return output.toByteArray()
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

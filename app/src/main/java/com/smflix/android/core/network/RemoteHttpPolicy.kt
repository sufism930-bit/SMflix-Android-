package com.smflix.android.core.network

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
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
        val responseTooLargeMessage: String = "HTTP response exceeds size limit"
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
            !ip.isAnyLocalAddress && !ip.isLoopbackAddress && !ip.isLinkLocalAddress &&
                !ip.isSiteLocalAddress && !ip.isMulticastAddress
        }) { messages.privateAddress }
        return parsed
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
                    current = URL(URL(current), location).toString()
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

    internal fun readLimited(
        input: InputStream,
        maxBytes: Int,
        tooLargeMessage: String
    ): String = BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
        val output = StringBuilder()
        val buffer = CharArray(4096)
        var count = 0
        while (true) {
            val read = reader.read(buffer)
            if (read < 0) break
            count += read
            require(count <= maxBytes) { tooLargeMessage }
            output.append(buffer, 0, read)
        }
        output.toString()
    }
}

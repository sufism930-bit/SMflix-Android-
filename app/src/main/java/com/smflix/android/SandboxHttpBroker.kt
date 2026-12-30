package com.smflix.android

import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request as OkRequest
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * Host-owned bounded HTTPS transport. Each redirect is independently validated
 * and DNS-pinned. OkHttp retains the URL hostname for TLS SNI and certificate checks.
 */
class SandboxHttpBroker(
    private val resolver: SandboxDnsPinning.Resolver = SandboxDnsPinning.Resolver {
        InetAddress.getAllByName(it).toList()
    },
    private val maxRedirects: Int = SandboxHttpPolicy.MAX_REDIRECTS,
    private val connectTimeoutMs: Long = 8_000,
    private val readTimeoutMs: Long = 12_000,
    private val callTimeoutMs: Long = 20_000
) {
    data class Response(
        val finalUrl: String,
        val statusCode: Int,
        val contentType: String,
        val headers: Map<String, String>,
        val body: ByteArray
    )

    init {
        require(maxRedirects in 0..SandboxHttpPolicy.MAX_REDIRECTS)
        require(connectTimeoutMs in 1..30_000 && readTimeoutMs in 1..30_000)
        require(callTimeoutMs in 1..60_000)
    }

    fun execute(request: SandboxHttpRequestPolicy.Request): Response {
        val validated = SandboxHttpRequestPolicy.validate(request)
        var target = validated.target
        var method = validated.method
        var body = validated.body?.copyOf()
        var headers = validated.headers
        var redirects = 0

        while (true) {
            val pinned = SandboxDnsPinning.resolveAndPin(target.url, resolver)
            val client = OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .dns(Dns { host ->
                    if (!host.equals(pinned.target.asciiHost, ignoreCase = true)) {
                        throw java.net.UnknownHostException("Unpinned DNS lookup rejected")
                    }
                    pinned.addresses
                })
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
                .build()

            val builder = OkRequest.Builder().url(target.url)
            headers.forEach { (name, value) -> builder.header(name, value) }
            val requestBody = if (method == "POST") {
                val mediaType = headers["content-type"]!!.substringBefore(';').trim().toMediaType()
                require(body != null) { "POST body unexpectedly missing" }
                body!!.toRequestBody(mediaType)
            } else null

            client.newCall(builder.method(method, requestBody).build()).execute().use { response ->
                val code = response.code
                if (code in REDIRECT_CODES) {
                    require(redirects < maxRedirects) { "Sandbox HTTP redirect limit exceeded" }
                    val location = response.header("Location")
                        ?: throw IllegalArgumentException("Sandbox HTTP redirect has no Location")
                    val next = SandboxHttpPolicy.validateRedirect(target.url, location)
                    val sameOrigin = target.asciiHost == next.asciiHost && target.port == next.port
                    if (!sameOrigin && method == "POST" && body != null) {
                        throw SecurityException("Cross-origin redirect cannot forward POST body")
                    }
                    headers = SandboxHttpRequestPolicy.headersForRedirect(target.url, next, headers)
                    if (code == 303 || ((code == 301 || code == 302) && method == "POST")) {
                        method = "GET"
                        body = null
                        headers = headers.filterKeys { it != "content-type" }
                    }
                    target = next
                    redirects++
                    return@use
                }

                val responseBody = response.body
                    ?: throw IllegalArgumentException("Sandbox HTTP response body is missing")
                val contentType = response.header("Content-Type")
                    ?: throw IllegalArgumentException("Sandbox HTTP response has no Content-Type")
                val bytes = readBounded(responseBody.byteStream(), SandboxHttpPolicy.MAX_RESPONSE_BYTES)
                SandboxHttpRequestPolicy.validateResponse(contentType, bytes.size.toLong())
                val safeHeaders = listOf("Content-Type", "Content-Length", "Cache-Control", "ETag")
                    .mapNotNull { name -> response.header(name)?.let { name.lowercase() to it } }
                    .toMap()
                return Response(target.url, code, contentType, safeHeaders, bytes)
            }
        }
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        input.use { stream ->
            val output = ByteArrayOutputStream(minOf(maxBytes, 8 * 1024))
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "Sandbox HTTP response exceeds the limit" }
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }

    private companion object {
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

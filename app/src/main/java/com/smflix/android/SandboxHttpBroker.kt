package com.smflix.android

import android.os.CancellationSignal
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request as OkRequest
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/** Host-owned bounded HTTPS transport with per-hop DNS pinning and redirect validation. */
class SandboxHttpBroker(
    private val resolver: SandboxDnsPinning.Resolver = SandboxDnsPinning.Resolver { InetAddress.getAllByName(it).toList() },
    private val maxRedirects: Int = SandboxHttpPolicy.MAX_REDIRECTS,
    private val connectTimeoutMs: Long = 8_000,
    private val readTimeoutMs: Long = 12_000,
    private val callTimeoutMs: Long = 20_000,
    private val quotaManager: SandboxHttpQuotaManager = SandboxHttpQuotaManager()
) : SandboxHttpTransport {
    data class Response(val finalUrl: String, val statusCode: Int, val contentType: String, val headers: Map<String, String>, val body: ByteArray)

    init {
        require(maxRedirects in 0..SandboxHttpPolicy.MAX_REDIRECTS)
        require(connectTimeoutMs in 1..30_000 && readTimeoutMs in 1..30_000)
        require(callTimeoutMs in 1..60_000)
    }

    /** pluginId must be resolved by the trusted host, not accepted from plugin input. */
    override fun execute(request: SandboxHttpRequestPolicy.Request, pluginId: String, cancellationSignal: CancellationSignal?): Response {
        val validated = SandboxHttpRequestPolicy.validate(request)
        val lease = quotaManager.acquire(pluginId)
        try {
            var target = validated.target
            var method = validated.method
            var body = validated.body?.copyOf()
            var headers = validated.headers
            var redirects = 0
            while (true) {
                cancellationSignal?.throwIfCanceled()
                val pinned = SandboxDnsPinning.resolveAndPin(target.url, resolver)
                cancellationSignal?.throwIfCanceled()
                val client = OkHttpClient.Builder()
                    .proxy(Proxy.NO_PROXY)
                    .dns(object : Dns {
                        override fun lookup(hostname: String): List<InetAddress> {
                            if (!hostname.equals(pinned.target.asciiHost, ignoreCase = true)) {
                                throw java.net.UnknownHostException("Unpinned DNS lookup rejected")
                            }
                            return pinned.addresses
                        }
                    })
                    .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                    .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
                    .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                    .writeTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
                    .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS).build()

                val builder = OkRequest.Builder().url(target.url)
                headers.forEach { (name, value) -> builder.header(name, value) }
                val requestBody = if (method == "POST") {
                    val mediaType = headers["content-type"]!!.substringBefore(';').trim().toMediaType()
                    require(body != null) { "POST body unexpectedly missing" }
                    body!!.toRequestBody(mediaType)
                } else null
                val call = client.newCall(builder.method(method, requestBody).build())
                cancellationSignal?.setOnCancelListener { call.cancel() }
                try {
                    cancellationSignal?.throwIfCanceled()
                    call.execute().use { response ->
                        val code = response.code
                        if (code in REDIRECT_CODES) {
                            require(redirects < maxRedirects) { "Sandbox HTTP redirect limit exceeded" }
                            val location = response.header("Location")
                                ?: throw IllegalArgumentException("Sandbox HTTP redirect has no Location")
                            val next = SandboxHttpPolicy.validateRedirect(target.url, location)
                            val sameOrigin = target.asciiHost == next.asciiHost && target.port == next.port
                            val safeHeaders = SandboxHttpRequestPolicy.headersForRedirect(target.url, next, headers)
                            val redirect = SandboxHttpRequestPolicy.redirectRequest(code, sameOrigin, method, body, safeHeaders)
                            method = redirect.method
                            body = redirect.body
                            headers = redirect.headers
                            target = next
                            redirects++
                            return@use
                        }
                        val responseBody = response.body ?: throw IllegalArgumentException("Sandbox HTTP response body is missing")
                        val contentType = response.header("Content-Type")
                            ?: throw IllegalArgumentException("Sandbox HTTP response has no Content-Type")
                        val bytes = readBounded(responseBody.byteStream(), SandboxHttpPolicy.MAX_RESPONSE_BYTES) {
                            lease.recordResponseBytes(it.toLong())
                        }
                        SandboxHttpRequestPolicy.validateResponse(contentType, bytes.size.toLong())
                        val safeHeaders = listOf("Content-Type", "Content-Length", "Cache-Control", "ETag")
                            .mapNotNull { name -> response.header(name)?.let { name.lowercase() to it } }.toMap()
                        return Response(target.url, code, contentType, safeHeaders, bytes)
                    }
                } finally {
                    cancellationSignal?.setOnCancelListener(null)
                }
            }
        } finally {
            lease.close()
        }
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Int, onBytesRead: (Int) -> Unit): ByteArray {
        input.use { stream ->
            val output = ByteArrayOutputStream(minOf(maxBytes, 8 * 1024))
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "Sandbox HTTP response exceeds the limit" }
                onBytesRead(count)
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }

    private companion object { val REDIRECT_CODES = setOf(301, 302, 303, 307, 308) }
}

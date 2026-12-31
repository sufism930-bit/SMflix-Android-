package com.smflix.android.addons

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal data class AddonHttpResponse(val statusCode: Int, val headersJson: String, val body: String)

/** Trusted host-process network broker. The isolated QuickJS process has no INTERNET permission. */
internal class AddonHttpBroker(
    private val client: OkHttpClient = createClient()
) {
    // Preserve the original body-only API for existing repository installation callers.
    fun httpGet(rawUrl: String, headersJson: String): String {
        val response = httpGetResponse(rawUrl, headersJson)
        if (response.statusCode !in 200..299) {
            throw IOException("Addon HTTP request failed with status " + response.statusCode)
        }
        return response.body
    }

    fun httpPost(rawUrl: String, body: String, headersJson: String): String {
        val response = httpPostResponse(rawUrl, body, headersJson)
        if (response.statusCode !in 200..299) {
            throw IOException("Addon HTTP request failed with status " + response.statusCode)
        }
        return response.body
    }

    fun httpGetResponse(rawUrl: String, headersJson: String): AddonHttpResponse =
        executeRequest(rawUrl, "GET", null, headersJson)

    fun httpPostResponse(rawUrl: String, body: String, headersJson: String): AddonHttpResponse =
        executeRequest(rawUrl, "POST", body, headersJson)

    private fun executeRequest(
        rawUrl: String,
        method: String,
        requestBody: String?,
        headersJson: String
    ): AddonHttpResponse {
        require(method == "GET" || method == "POST") { "Unsupported addon HTTP method" }
        var currentUrl = validateUrl(rawUrl)
        var currentMethod = method
        var currentBody = requestBody
        var currentHeaders = parseHeaders(headersJson)
        var redirectsFollowed = 0

        while (true) {
            val requestBuilder = Request.Builder().url(currentUrl)
            currentHeaders.forEach { (name, value) -> requestBuilder.header(name, value) }
            if (currentMethod == "POST") {
                requestBuilder.post((currentBody ?: "").toRequestBody(null))
            } else {
                requestBuilder.get()
            }

            val response = client.newCall(requestBuilder.build()).execute()
            val redirectCode = response.code
            val isRedirect = redirectCode == 301 || redirectCode == 302 ||
                redirectCode == 307 || redirectCode == 308
            val location = response.header("Location")
            if (isRedirect && location != null) {
                if (redirectsFollowed >= MAX_REDIRECTS) {
                    response.close()
                    throw IOException("Addon HTTP request exceeded the redirect limit")
                }
                val resolved = response.request.url.resolve(location)
                response.close()
                val nextUrl = validateUrl(
                    resolved?.toString() ?: throw IOException("Addon redirect URL is invalid")
                )
                if (!currentUrl.scheme.equals(nextUrl.scheme, ignoreCase = true) ||
                    !currentUrl.host.equals(nextUrl.host, ignoreCase = true) ||
                    currentUrl.port != nextUrl.port
                ) {
                    currentHeaders = currentHeaders.filterKeys {
                        !it.equals("Authorization", true) &&
                            !it.equals("Cookie", true) &&
                            !it.equals("Proxy-Authorization", true)
                    }
                }
                if ((redirectCode == 301 || redirectCode == 302) && currentMethod == "POST") {
                    currentMethod = "GET"
                    currentBody = null
                    currentHeaders = currentHeaders.filterKeys { !it.equals("Content-Type", true) }
                }
                currentUrl = nextUrl
                redirectsFollowed++
                continue
            }

            response.use {
                val responseHeaders = JSONObject()
                var headerBytes = 0
                val names = it.headers.names()
                if (names.size > AddonRunnerIpc.MAX_RESPONSE_HEADER_COUNT) throw IOException("Addon HTTP response contains too many headers")
                names.sorted().forEach { name ->
                    val value = it.headers.values(name).joinToString(", ")
                    headerBytes += name.toByteArray(Charsets.UTF_8).size + value.toByteArray(Charsets.UTF_8).size
                    if (headerBytes > AddonRunnerIpc.MAX_RESPONSE_HEADERS_BYTES) throw IOException("Addon HTTP response headers exceed the size limit")
                    responseHeaders.put(name, value)
                }
                val body = it.body
                val bodyText = if (body == null) "" else {
                    if (body.contentLength() > AddonRunnerIpc.MAX_HTTP_BODY_BYTES) throw IOException("Addon HTTP response exceeds the size limit")
                    val output = ByteArrayOutputStream()
                    body.byteStream().use { input ->
                        val buffer = ByteArray(8 * 1024)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > AddonRunnerIpc.MAX_HTTP_BODY_BYTES) throw IOException("Addon HTTP response exceeds the size limit")
                            output.write(buffer, 0, count)
                        }
                    }
                    output.toByteArray().toString(Charsets.UTF_8)
                }
                return AddonHttpResponse(it.code, responseHeaders.toString(), bodyText)
            }
        }
    }

    private fun validateUrl(rawUrl: String): HttpUrl {
        require(rawUrl.length <= MAX_URL_LENGTH) { "Addon URL is too long" }
        val url = rawUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Addon URL is not valid")
        require(url.scheme == "https") { "Addon network requests must use HTTPS" }
        require(url.port == 443) { "Addon network requests must use the standard HTTPS port" }
        require(url.username.isEmpty() && url.password.isEmpty()) {
            "Addon URL must not contain embedded credentials"
        }
        val host = url.host.lowercase()
        require(!isIpLiteral(host)) { "IP-literal addon URLs are not allowed" }
        require(host != "localhost" &&
            listOf(".localhost", ".local", ".internal", ".test", ".invalid", ".example")
                .none(host::endsWith)
        ) { "Local or reserved addon hosts are not allowed" }
        return url
    }

    private fun parseHeaders(rawJson: String): Map<String, String> {
        require(rawJson.toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_HEADERS_JSON_BYTES) {
            "Addon request headers exceed the size limit"
        }
        if (rawJson.isBlank()) return emptyMap()
        val json = JSONObject(rawJson)
        require(json.length() <= MAX_HEADER_COUNT) { "Too many addon request headers" }
        val result = linkedMapOf(
            "User-Agent" to DEFAULT_USER_AGENT,
            "Accept" to DEFAULT_ACCEPT,
            "Accept-Language" to DEFAULT_ACCEPT_LANGUAGE
        )
        val namePattern = Regex("^[!#$%&'*+.^_\u0060|~0-9A-Za-z-]{1,128}$")
        val forbidden = setOf(
            "host", "connection", "content-length", "transfer-encoding",
            "upgrade", "proxy-authorization", "proxy-connection"
        )
        val keys = json.keys()
        while (keys.hasNext()) {
            val name = keys.next()
            val value = json.optString(name)
            require(namePattern.matches(name)) { "Invalid HTTP header name" }
            require(name.lowercase() !in forbidden) { "Restricted HTTP header is not allowed" }
            require(value.length <= MAX_HEADER_VALUE_LENGTH && !value.contains('\r') && !value.contains('\n')) {
                "Invalid HTTP header value"
            }
            val existing = result.keys.firstOrNull { it.equals(name, ignoreCase = true) }
            if (existing != null) result.remove(existing)
            result[name] = value
        }
        require(result.size <= MAX_HEADER_COUNT) { "Too many addon request headers including defaults" }
        return result
    }

    private fun isIpLiteral(host: String): Boolean =
        host.contains(':') || IPV4_PATTERN.matches(host)


    companion object {
    private fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress
        ) return false

        val bytes = address.address.map { it.toInt() and 0xff }
        return when (address) {
            is Inet4Address -> {
                val a = bytes[0]
                val b = bytes[1]
                val c = bytes[2]
                !(a == 0 || a == 10 || a == 127 || a >= 224 ||
                    (a == 100 && b in 64..127) ||
                    (a == 169 && b == 254) ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && (b == 0 || b == 168 || (b == 88 && c == 99))) ||
                    (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100))) ||
                    (a == 203 && b == 0 && c == 113) ||
                    a == 255)
            }
            is Inet6Address -> {
                val first = bytes[0]
                val second = bytes[1]
                !(first == 0xfc || first == 0xfd ||
                    (first == 0xfe && (second and 0xc0) == 0x80) ||
                    (first == 0x20 && second == 0x01 && bytes[2] == 0x0d && bytes[3] == 0xb8))
            }
            else -> false
        }
    }

    private fun createClient(): OkHttpClient = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val resolved = Dns.SYSTEM.lookup(hostname)
                require(resolved.isNotEmpty() && resolved.all(::isPublicAddress)) {
                    "Addon host resolves to a non-public network address"
                }
                return resolved
            }
        })
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
        private const val MAX_URL_LENGTH = 4_096
        private const val MAX_REDIRECTS = 3
        private const val MAX_HEADER_COUNT = 32
        private const val MAX_HEADER_VALUE_LENGTH = 4_096
        private const val DEFAULT_USER_AGENT = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val DEFAULT_ACCEPT = "application/json, text/plain, */*"
        private const val DEFAULT_ACCEPT_LANGUAGE = "en-US,en;q=0.9"
        private val IPV4_PATTERN = Regex("^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$")
    }
}

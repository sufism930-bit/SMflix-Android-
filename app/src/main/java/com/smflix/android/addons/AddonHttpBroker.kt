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
import org.json.JSONObject

/** Trusted host-process network broker. The isolated QuickJS process has no INTERNET permission. */
internal class AddonHttpBroker(
    private val client: OkHttpClient = createClient()
) {
    fun httpGet(rawUrl: String, headersJson: String): String {
        val url = validateUrl(rawUrl)
        val requestBuilder = Request.Builder().url(url).get()
        parseHeaders(headersJson).forEach { (name, value) -> requestBuilder.header(name, value) }

        client.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Addon HTTP request failed with status " + response.code)
            }
            val body = response.body ?: throw IOException("Addon HTTP response body is empty")
            if (body.contentLength() > AddonRunnerIpc.MAX_HTTP_BODY_BYTES) {
                throw IOException("Addon HTTP response exceeds the size limit")
            }
            val output = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > AddonRunnerIpc.MAX_HTTP_BODY_BYTES) {
                        throw IOException("Addon HTTP response exceeds the size limit")
                    }
                    output.write(buffer, 0, count)
                }
            }
            return output.toByteArray().toString(Charsets.UTF_8)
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
        val result = LinkedHashMap<String, String>()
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
            result[name] = value
        }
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
        private const val MAX_HEADER_COUNT = 32
        private const val MAX_HEADER_VALUE_LENGTH = 4_096
        private val IPV4_PATTERN = Regex("^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$")
    }
}

package com.smflix.android.core.network

import org.json.JSONObject
import java.util.Locale

/**
 * Small JSON-over-HTTP client used by catalogue providers.
 * General catalogue JSON client. Kitsu requests use the shared validated HTTP policy below.
 */
object HttpJsonClient {
    /**
     * GET-only path for fixed public catalogue APIs. Redirects, destinations and
     * response size are governed by the shared outbound HTTP policy.
     */
    fun publicGet(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): String {
        val requestHeaders = linkedMapOf("Accept" to "application/json").apply {
            putAll(headers)
        }
        val response = RemoteHttpPolicy.getText(
            address = url,
            options = RemoteHttpPolicy.RequestOptions(
                connectTimeoutMs = 12_000,
                readTimeoutMs = 15_000,
                maxBytes = 2 * 1024 * 1024,
                maxRedirects = 3,
                headers = requestHeaders,
                readErrorBody = false
            )
        )
        if (response.statusCode !in 200..299) {
            throw IllegalStateException("HTTP ${response.statusCode}")
        }
        return response.body
    }

    /** JSON POST path governed by the shared outbound HTTP policy. */
    fun publicPost(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap()
    ): String {
        val requestHeaders = linkedMapOf("Accept" to "application/json").apply {
            putAll(headers)
        }
        val response = RemoteHttpPolicy.postText(
            address = url,
            body = body,
            options = RemoteHttpPolicy.RequestOptions(
                connectTimeoutMs = 12_000,
                readTimeoutMs = 15_000,
                maxBytes = 2 * 1024 * 1024,
                maxRedirects = 3,
                headers = requestHeaders,
                readErrorBody = false
            )
        )
        if (response.statusCode !in 200..299) {
            throw IllegalStateException("HTTP ${response.statusCode}")
        }
        return response.body
    }

    /**
     * Compatibility entry point. All supported requests now pass through the
     * validated, redirect-aware and response-bounded shared HTTP policy.
     */
    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null
    ): String = when (normalizeSupportedMethod(method)) {
        "GET" -> {
            require(body == null) { "GET requests cannot include a request body" }
            publicGet(url, headers)
        }
        "POST" -> publicPost(url, body.orEmpty(), headers)
        else -> error("Unsupported HTTP method")
    }

    internal fun normalizeSupportedMethod(method: String): String {
        val normalized = method.trim().uppercase(Locale.ROOT)
        require(normalized == "GET" || normalized == "POST") {
            "Only GET and POST requests are supported by the shared HTTP client"
        }
        return normalized
    }
}

/** Kitsu JSON:API adapter with the existing primary/compatibility hosts. */
object KitsuApiClient {
    fun request(path: String): String {
        val headers = mapOf(
            "Accept" to "application/vnd.api+json",
            "Content-Type" to "application/vnd.api+json",
            "User-Agent" to "SMflix-Android"
        )
        var lastError: Exception? = null
        // Kitsu's current client uses kitsu.app; retain kitsu.io as a compatible fallback.
        for (base in listOf("https://kitsu.app/api/edge", "https://kitsu.io/api/edge")) {
            try {
                val result = RemoteHttpPolicy.getText(
                    address = "$base/$path",
                    options = RemoteHttpPolicy.RequestOptions(
                        connectTimeoutMs = 12_000,
                        readTimeoutMs = 15_000,
                        maxBytes = 2 * 1024 * 1024,
                        maxRedirects = 3,
                        headers = headers,
                        readErrorBody = false
                    )
                )
                if (result.statusCode !in 200..299) {
                    throw IllegalStateException("HTTP ${result.statusCode}")
                }
                val response = result.body
                val document = JSONObject(response)
                if (!document.has("data")) throw IllegalStateException("Unexpected JSON:API response")
                return response
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IllegalStateException(
            "Kitsu endpoints unavailable: ${lastError?.message ?: "unknown error"}"
        )
    }
}

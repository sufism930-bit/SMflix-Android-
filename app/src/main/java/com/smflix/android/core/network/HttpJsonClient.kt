package com.smflix.android.core.network

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Small JSON-over-HTTP client used by catalogue providers.
 * Request semantics match the previous implementation exactly.
 */
object HttpJsonClient {
    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null
    ): String {
        val connection = (URL(url).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = method
            connection.connectTimeout = 12000
            connection.readTimeout = 15000
            connection.setRequestProperty("Accept", "application/json")
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return response
        } finally {
            connection.disconnect()
        }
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
                val response = HttpJsonClient.request("$base/$path", headers = headers)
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

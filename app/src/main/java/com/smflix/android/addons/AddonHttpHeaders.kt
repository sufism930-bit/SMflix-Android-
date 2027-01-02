package com.smflix.android.addons

import org.json.JSONObject

/** Bounds and filters response metadata before it crosses the Messenger process boundary. */
internal object AddonHttpHeaders {
    fun encode(headers: Map<String, List<String>>): String {
        val output = JSONObject()
        var count = 0
        headers.entries
            .asSequence()
            .filter { (name, _) -> name.isNotBlank() && name.lowercase() !in BLOCKED_HEADERS }
            .sortedBy { it.key.lowercase() }
            .forEach { (rawName, values) ->
                if (count >= AddonRunnerIpc.MAX_RESPONSE_HEADER_COUNT) return@forEach
                val name = rawName.trim()
                if (name.length > 128) return@forEach
                val value = values
                    .asSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it.length <= MAX_VALUE_CHARS && !it.contains('\r') && !it.contains('\n') }
                    .joinToString(", ")
                    .takeIf { it.isNotEmpty() }
                    ?: return@forEach
                val candidate = JSONObject(output.toString()).put(name, value).toString()
                if (candidate.toByteArray(Charsets.UTF_8).size > AddonRunnerIpc.MAX_RESPONSE_HEADERS_BYTES) {
                    return@forEach
                }
                output.put(name, value)
                count++
            }
        return output.toString()
    }

    private const val MAX_VALUE_CHARS = 4 * 1024
    private val BLOCKED_HEADERS = setOf(
        "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
        "te", "trailer", "transfer-encoding", "upgrade", "set-cookie", "set-cookie2"
    )
}

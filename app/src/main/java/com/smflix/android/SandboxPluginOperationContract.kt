package com.smflix.android

import org.json.JSONArray
import org.json.JSONObject

/**
 * Versioned operation envelope between the host MediaProvider adapter and an
 * isolated JavaScript plugin. This is a data contract only; it does not execute
 * plugin code or grant capabilities.
 */
internal object SandboxPluginOperationContract {
    const val VERSION = 1
    const val MAX_REQUEST_BYTES = 64 * 1024
    const val MAX_RESULT_BYTES = 256 * 1024
    const val MAX_CATALOG_ITEMS = 100

    enum class Operation(val wireName: String) {
        CATALOG("catalog"),
        SEARCH("search"),
        META("meta"),
        STREAMS("streams");

        companion object {
            fun fromWire(value: String): Operation =
                entries.firstOrNull { it.wireName == value }
                    ?: throw IllegalArgumentException("Unsupported plugin operation")
        }
    }

    data class Call(val operation: Operation, val arguments: JSONObject)

    fun decodeCall(raw: String): Call {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_REQUEST_BYTES) {
            "Plugin operation request exceeds the limit"
        }
        val envelope = JSONObject(raw)
        require(envelope.optInt("version", -1) == VERSION) {
            "Unsupported plugin operation protocol version"
        }
        val operation = Operation.fromWire(envelope.optString("operation"))
        val args = envelope.optJSONObject("arguments")
            ?: throw IllegalArgumentException("Plugin operation arguments must be an object")
        validateArguments(operation, args)
        return Call(operation, JSONObject(args.toString()))
    }

    fun encodeCall(operation: Operation, arguments: JSONObject): String {
        validateArguments(operation, arguments)
        val encoded = JSONObject()
            .put("version", VERSION)
            .put("operation", operation.wireName)
            .put("arguments", JSONObject(arguments.toString()))
            .toString()
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_REQUEST_BYTES) {
            "Plugin operation request exceeds the limit"
        }
        return encoded
    }

    /**
     * Validate the top-level result shape before any provider model conversion.
     * Detailed field and URL validation remains the responsibility of the
     * existing MediaProvider/StreamSource boundary.
     */
    fun decodeResult(operation: Operation, raw: String): Any {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES) {
            "Plugin operation result exceeds the limit"
        }
        val envelope = JSONObject(raw)
        require(envelope.optInt("version", -1) == VERSION) {
            "Unsupported plugin operation result version"
        }
        require(envelope.optBoolean("ok", false)) {
            val code = envelope.optJSONObject("error")?.optString("code").orEmpty()
            "Plugin operation failed: " + code.take(64).ifBlank { "UNKNOWN" }
        }
        val result = envelope.opt("result")
            ?: throw IllegalArgumentException("Plugin operation returned no result")
        return when (operation) {
            Operation.CATALOG, Operation.SEARCH -> {
                require(result is JSONArray) { "Catalog/search result must be an array" }
                require(result.length() <= MAX_CATALOG_ITEMS) { "Too many catalog items" }
                JSONArray(result.toString())
            }
            Operation.META -> {
                require(result is JSONObject) { "Metadata result must be an object" }
                JSONObject(result.toString())
            }
            Operation.STREAMS -> {
                require(result is JSONArray) { "Streams result must be an array" }
                require(result.length() <= MAX_CATALOG_ITEMS) { "Too many stream entries" }
                JSONArray(result.toString())
            }
        }
    }

    private fun validateArguments(operation: Operation, args: JSONObject) {
        when (operation) {
            Operation.CATALOG -> {
                boundedString(args, "type", 1, 32)
                boundedString(args, "catalogId", 0, 256)
                val page = args.optInt("page", -1)
                require(page in 0..10_000) { "Invalid catalog page" }
            }
            Operation.SEARCH -> boundedString(args, "query", 2, 256)
            Operation.META, Operation.STREAMS -> boundedString(args, "id", 1, 512)
        }
    }

    private fun boundedString(args: JSONObject, key: String, min: Int, max: Int) {
        val value = args.opt(key)
        require(value is String && value.length in min..max) {
            "Invalid plugin operation argument: $key"
        }
        require(value.none { it == '\\r' || it == '\\n' || it == '\\u0000' }) {
            "Invalid plugin operation argument: $key"
        }
    }
}

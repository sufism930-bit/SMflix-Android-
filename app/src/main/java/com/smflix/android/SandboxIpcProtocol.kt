package com.smflix.android

import org.json.JSONObject
import java.net.URL
import java.security.MessageDigest

/**
 * Versioned, JSON-only contract crossing the app / isolated-process boundary.
 * Never pass Parcelable app models, Context, file paths, or Binder objects from plugins.
 */
data class SandboxIpcRequest(
    val requestId: Long,
    val operation: String,
    val pluginId: String,
    val pluginUrl: String,
    val script: String,
    val argumentsJson: String,
    val scriptSha256: String = SandboxIpcProtocol.sha256(script)
)

data class SandboxIpcResponse(
    val requestId: Long,
    val ok: Boolean,
    val resultJson: String? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null
)

object SandboxIpcProtocol {
    const val VERSION = 1
    const val MAX_SCRIPT_CHARS = 512 * 1024
    const val MAX_ARGUMENTS_CHARS = 64 * 1024
    const val MAX_SCRIPT_BYTES = 512 * 1024
    const val MAX_ARGUMENTS_BYTES = 64 * 1024
    const val MAX_RESULT_BYTES = 256 * 1024
    const val MAX_PLUGIN_ID_CHARS = 160
    const val MAX_RESULT_CHARS = 256 * 1024
    private val SHA256_PATTERN = Regex("^[a-f0-9]{64}$")

    const val OP_CATALOG = "catalog"
    const val OP_SEARCH = "search"
    const val OP_META = "meta"
    const val OP_STREAMS = "streams"

    private val allowedOperations = setOf(OP_CATALOG, OP_SEARCH, OP_META, OP_STREAMS)
    private const val MAX_REQUEST_BYTES = 2 * (MAX_SCRIPT_BYTES + MAX_ARGUMENTS_BYTES) + 16 * 1024
    private const val MAX_RESPONSE_BYTES = 2 * MAX_RESULT_BYTES + 8 * 1024

    fun validate(request: SandboxIpcRequest) {
        require(request.requestId > 0L) { "Invalid sandbox request ID" }
        require(request.operation in allowedOperations) { "Unsupported sandbox operation" }
        require(request.pluginId.isNotBlank() && request.pluginId.length <= MAX_PLUGIN_ID_CHARS) {
            "Invalid plugin ID"
        }
        require(request.script.isNotBlank() && request.script.length <= MAX_SCRIPT_CHARS) {
            "Plugin script is empty or exceeds the sandbox limit"
        }
        require(request.script.toByteArray(Charsets.UTF_8).size <= MAX_SCRIPT_BYTES) {
            "Plugin script exceeds the UTF-8 byte limit"
        }
        require(request.argumentsJson.length <= MAX_ARGUMENTS_CHARS) {
            "Sandbox arguments exceed the IPC limit"
        }
        require(request.argumentsJson.toByteArray(Charsets.UTF_8).size <= MAX_ARGUMENTS_BYTES) {
            "Sandbox arguments exceed the UTF-8 byte limit"
        }
        require(runCatching { JSONObject(request.argumentsJson) }.isSuccess) {
            "Sandbox arguments must be a valid JSON object"
        }
        SandboxHttpPolicy.validateTarget(request.pluginUrl)
        require(SHA256_PATTERN.matches(request.scriptSha256)) { "Invalid plugin script digest" }
        require(sha256(request.script) == request.scriptSha256) { "Plugin script digest mismatch" }
        val parsed = URL(request.pluginUrl)
        require(parsed.protocol.equals("https", true) && parsed.host.isNotBlank() && parsed.userInfo == null) {
            "Sandbox plugin URL must be HTTPS without embedded credentials"
        }
    }

    fun encode(request: SandboxIpcRequest): String {
        validate(request)
        val encoded = JSONObject()
            .put("version", VERSION)
            .put("requestId", request.requestId)
            .put("operation", request.operation)
            .put("pluginId", request.pluginId)
            .put("pluginUrl", request.pluginUrl)
            .put("script", request.script)
            .put("argumentsJson", request.argumentsJson)
            .put("scriptSha256", request.scriptSha256)
            .toString()
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_REQUEST_BYTES) {
            "Sandbox IPC request exceeds the Binder payload budget"
        }
        return encoded
    }

    fun decodeRequest(raw: String): SandboxIpcRequest {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_REQUEST_BYTES) {
            "Sandbox IPC request exceeds the Binder payload budget"
        }
        val json = JSONObject(raw)
        require(json.optInt("version", -1) == VERSION) { "Unsupported sandbox IPC version" }
        return SandboxIpcRequest(
            requestId = json.getLong("requestId"),
            operation = json.getString("operation"),
            pluginId = json.getString("pluginId"),
            pluginUrl = json.getString("pluginUrl"),
            script = json.getString("script"),
            argumentsJson = json.optString("argumentsJson", "{}"),
            scriptSha256 = json.getString("scriptSha256")
        ).also(::validate)
    }

    fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

    fun encode(response: SandboxIpcResponse): String {
        require(response.requestId > 0L) { "Invalid sandbox response ID" }
        require(response.resultJson.orEmpty().length <= MAX_RESULT_CHARS) {
            "Sandbox result exceeds the IPC limit"
        }
        require(response.resultJson.orEmpty().toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES) {
            "Sandbox result exceeds the UTF-8 byte limit"
        }
        val encoded = JSONObject()
            .put("version", VERSION)
            .put("requestId", response.requestId)
            .put("ok", response.ok)
            .put("resultJson", response.resultJson)
            .put("errorCode", response.errorCode)
            .put("errorMessage", response.errorMessage?.take(500))
            .toString()
        require(encoded.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) {
            "Sandbox IPC response exceeds the Binder payload budget"
        }
        return encoded
    }
    fun decodeResponse(raw: String, expectedRequestId: Long): SandboxIpcResponse {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) {
            "Sandbox IPC response exceeds the Binder payload budget"
        }
        val json = JSONObject(raw)
        require(json.optInt("version", -1) == VERSION) { "Unsupported sandbox IPC response version" }
        val requestId = json.getLong("requestId")
        require(requestId == expectedRequestId) { "Sandbox IPC response ID mismatch" }
        val result = if (json.isNull("resultJson")) null else json.getString("resultJson")
        require(result.orEmpty().length <= MAX_RESULT_CHARS) { "Sandbox result exceeds the IPC limit" }
        require(result.orEmpty().toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES) {
            "Sandbox result exceeds the UTF-8 byte limit"
        }
        return SandboxIpcResponse(
            requestId = requestId,
            ok = json.getBoolean("ok"),
            resultJson = result,
            errorCode = if (json.isNull("errorCode")) null else json.getString("errorCode"),
            errorMessage = if (json.isNull("errorMessage")) null else json.getString("errorMessage").take(500)
        )
    }

}

package com.smflix.android

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Application-owned source of publisher-verified scripts. Implementations must obtain
 * metadata and source independently, then call SandboxPluginTrustVerifier.verify().
 * No repository-supplied key is accepted as a trust root.
 */
fun interface VerifiedSandboxPluginSource {
    suspend fun load(pluginUrl: String): VerifiedSandboxPlugin
}

/**
 * AndroidX isolated JS runtime for the SMflix operation-v1 contract.
 *
 * This is a deliberately narrow compatibility target: a verified script must register
 * globalThis.smflixPlugin with catalog/search/meta/streams functions accepting one
 * arguments object. Its network access is limited to the host-brokered fetch shim.
 * It is not a general Node.js runtime and does not execute ESM imports.
 */
internal class AndroidXVerifiedJsOperationRunner(
    context: Context,
    private val source: VerifiedSandboxPluginSource,
    private val dispatcher: SandboxHttpMessageDispatcher,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val heapLimitBytes: Long = DEFAULT_HEAP_LIMIT_BYTES
) : SandboxedJsRuntime {
    private val appContext = context.applicationContext

    init {
        require(timeoutMs in 1L..MAX_TIMEOUT_MS)
        require(heapLimitBytes in MIN_HEAP_LIMIT_BYTES..MAX_HEAP_LIMIT_BYTES)
    }

    override suspend fun catalog(pluginUrl: String, type: String, catalogId: String, page: Int): List<CatalogItem> =
        SandboxPluginResultMapper.catalog(
            execute(pluginUrl, SandboxPluginOperationContract.Operation.CATALOG,
                JSONObject().put("type", type).put("catalogId", catalogId).put("page", page)),
            SandboxPluginOperationContract.Operation.CATALOG
        )

    override suspend fun search(pluginUrl: String, query: String): List<CatalogItem> =
        SandboxPluginResultMapper.catalog(
            execute(pluginUrl, SandboxPluginOperationContract.Operation.SEARCH,
                JSONObject().put("query", query)),
            SandboxPluginOperationContract.Operation.SEARCH
        )

    override suspend fun meta(pluginUrl: String, id: String): MediaMeta =
        SandboxPluginResultMapper.meta(
            execute(pluginUrl, SandboxPluginOperationContract.Operation.META, JSONObject().put("id", id))
        )

    override suspend fun streams(pluginUrl: String, id: String): List<StreamSource> =
        SandboxPluginResultMapper.streams(
            execute(pluginUrl, SandboxPluginOperationContract.Operation.STREAMS, JSONObject().put("id", id))
        )

    private suspend fun execute(
        pluginUrl: String,
        operation: SandboxPluginOperationContract.Operation,
        arguments: JSONObject
    ): String = withTimeout(timeoutMs) {
        val plugin = withContext(Dispatchers.IO) { source.load(pluginUrl) }
        require(plugin.metadata.pluginUrl == pluginUrl) {
            "Verified plugin URL does not match the requested provider"
        }
        val operationCall = SandboxPluginOperationContract.encodeCall(operation, arguments)
        check(JavaScriptSandbox.isSupported()) {
            "AndroidX JavaScript sandbox is not supported on this device"
        }

        val sandbox = awaitFuture(JavaScriptSandbox.createConnectedInstanceAsync(appContext)) { created ->
            runCatching { created.close() }
        }
        try {
            val missing = AndroidXJsSandboxFeaturePolicy.missingFeatures { sandbox.isFeatureSupported(it) }
            check(missing.isEmpty()) {
                "Required JavaScript sandbox features are unavailable: ${missing.joinToString()}"
            }
            val startup = IsolateStartupParameters().apply {
                setMaxHeapSizeBytes(heapLimitBytes)
                setMaxEvaluationReturnSizeBytes(MAX_RESULT_BYTES)
            }
            val isolate = sandbox.createIsolate(startup)
            try {
                AndroidXHttpMessagePortSession.open(
                    isolate = isolate,
                    channelName = CHANNEL_NAME,
                    plugin = plugin,
                    dispatcher = dispatcher
                ).use {
                    val code = SandboxJsOperationBootstrap.build(plugin.script, operationCall)
                    val result = awaitFuture(isolate.evaluateJavaScriptAsync(code))
                    require(result.isNotBlank()) { "JavaScript plugin returned an empty operation result" }
                    require(result.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES) {
                        "JavaScript plugin result exceeds the runtime output limit"
                    }
                    result
                }
            } finally {
                runCatching { isolate.close() }
            }
        } finally {
            runCatching { sandbox.close() }
        }
    }

    private suspend fun <T> awaitFuture(
        future: ListenableFuture<T>,
        onLateValue: (T) -> Unit = {}
    ): T = suspendCancellableCoroutine { continuation ->
        future.addListener({
            try {
                val value = future.get()
                if (continuation.isActive) continuation.resume(value) else onLateValue(value)
            } catch (error: ExecutionException) {
                if (continuation.isActive) continuation.resumeWithException(error.cause ?: error)
            } catch (error: Throwable) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }, DIRECT_EXECUTOR)
        continuation.invokeOnCancellation { future.cancel(true) }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 8_000L
        const val MAX_TIMEOUT_MS = 15_000L
        const val DEFAULT_HEAP_LIMIT_BYTES = 32L * 1024L * 1024L
        const val MIN_HEAP_LIMIT_BYTES = 8L * 1024L * 1024L
        const val MAX_HEAP_LIMIT_BYTES = 64L * 1024L * 1024L
        const val MAX_RESULT_BYTES = SandboxPluginOperationContract.MAX_RESULT_BYTES
        private const val CHANNEL_NAME = "smflixHost"
        private val DIRECT_EXECUTOR = Executor { command -> command.run() }
    }
}

/** Pure builder so the operation bridge can be regression-tested without a device runtime. */
internal object SandboxJsOperationBootstrap {
    fun build(verifiedScript: String, operationEnvelope: String): String {
        require(verifiedScript.isNotBlank())
        require(verifiedScript.toByteArray(Charsets.UTF_8).size <= SandboxIpcProtocol.MAX_SCRIPT_BYTES)
        val call = SandboxPluginOperationContract.decodeCall(operationEnvelope)
        val quotedOperation = JSONObject.quote(call.operation.wireName)
        val quotedArguments = JSONObject.quote(call.arguments.toString())
        return """
            (async () => {
              const __port = await android.getNamedPort("smflixHost");
              const __pending = new Map();
              let __nextId = 0;
              __port.onmessage = (event) => {
                let message;
                try { message = JSON.parse(event.data); } catch (_) { return; }
                const pending = __pending.get(message.requestId);
                if (!pending) return;
                __pending.delete(message.requestId);
                if (message.ok !== true) pending.reject(new Error("HOST_REQUEST_FAILED"));
                else pending.resolve(message.response);
              };
              const __rpc = (request) => new Promise((resolve, reject) => {
                const requestId = "js_" + (++__nextId);
                __pending.set(requestId, { resolve, reject });
                request.version = 1;
                request.operation = "http";
                request.requestId = requestId;
                __port.postMessage(JSON.stringify(request));
              });
              const __decodeText = (base64) => decodeURIComponent(
                Array.prototype.map.call(atob(base64), c =>
                  "%" + c.charCodeAt(0).toString(16).padStart(2, "0")
                ).join("")
              );
              globalThis.fetch = async (input, init = {}) => {
                const url = typeof input === "string" ? input : String(input.url);
                const method = String(init.method || "GET").toUpperCase();
                const headers = init.headers || {};
                const body = init.body == null ? null : String(init.body);
                const bodyBase64 = body == null ? null : btoa(unescape(encodeURIComponent(body)));
                const reply = await __rpc({ request: { url, method, headers, bodyBase64 } });
                const responseHeaders = Object.freeze(reply.headers || {});
                const response = {
                  ok: reply.statusCode >= 200 && reply.statusCode < 300,
                  status: reply.statusCode,
                  url: reply.finalUrl,
                  headers: { get: (name) => responseHeaders[String(name).toLowerCase()] || null },
                  text: async () => __decodeText(reply.bodyBase64 || ""),
                  json: async () => JSON.parse(__decodeText(reply.bodyBase64 || "")),
                  arrayBuffer: async () => {
                    const raw = atob(reply.bodyBase64 || "");
                    const bytes = new Uint8Array(raw.length);
                    for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i);
                    return bytes.buffer;
                  }
                };
                return Object.freeze(response);
              };
              globalThis.smflix = Object.freeze({ http: Object.freeze({ fetch: globalThis.fetch }) });
              // Run the verified entrypoint only after the restricted HTTP bridge is installed.
              {\n                $verifiedScript\n              }\n              const __operation = JSON.parse($quotedOperation);
              const __arguments = JSON.parse($quotedArguments);
              const __api = globalThis.smflixPlugin;
              if (!__api || typeof __api[__operation] !== "function") {
                throw new Error("PLUGIN_OPERATION_NOT_IMPLEMENTED");
              }
              const __result = await __api[__operation](__arguments);
              const __encoded = JSON.stringify({ version: 1, ok: true, result: __result });
              if (typeof __encoded !== "string") throw new Error("PLUGIN_RESULT_NOT_SERIALIZABLE");
              return __encoded;
            })()
        """.trimIndent()
    }
}

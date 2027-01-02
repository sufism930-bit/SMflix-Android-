package com.smflix.android.addons

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import com.smflix.android.core.network.RemoteHttpPolicy
import com.smflix.android.plugins.runtime.PluginExecutionPolicy
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Host-side bridge for the isolated QuickJS service.
 *
 * Call execute() from a worker thread. Provider JavaScript has no direct network
 * permission; HTTP requests are validated and executed by RemoteHttpPolicy here.
 */
class AddonRunner(context: Context) {
    private val appContext = context.applicationContext

    data class ExecutionResult(val ok: Boolean, val json: String? = null, val error: String? = null)

    fun execute(
        script: String,
        method: String,
        argumentsJson: String,
        pluginEnabled: Boolean,
        safeMode: Boolean
    ): ExecutionResult {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "AddonRunner.execute must be called from a background thread"
        }
        PluginExecutionPolicy.requireExecutionAllowed(pluginEnabled, safeMode)
        PluginExecutionPolicy.requireScriptWithinLimit(script)
        require(script.toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_SCRIPT_BYTES) {
            "provider.js exceeds the Messenger payload limit"
        }
        require(method in ALLOWED_METHODS) { "Unsupported addon operation" }
        require(argumentsJson.toByteArray(Charsets.UTF_8).size <= MAX_ARGUMENT_BYTES) {
            "Addon operation arguments are too large"
        }

        val thread = HandlerThread("SMflix-AddonHost").apply { start() }
        val connected = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val serviceRef = AtomicReference<Messenger?>()
        val resultRef = AtomicReference<ExecutionResult?>()
        val hostMessenger = Messenger(Handler(thread.looper) { message ->
            when (message.what) {
                AddonRunnerIpc.MSG_HTTP_REQUEST -> {
                    val data = message.data ?: Bundle()
                    val response = runCatching { brokerRequest(data) }
                    sendHttpResponse(serviceRef.get(), data.getLong(AddonRunnerIpc.KEY_REQUEST_ID), response)
                    true
                }
                AddonRunnerIpc.MSG_EXECUTE_RESULT -> {
                    val data = message.data ?: Bundle()
                    resultRef.set(
                        if (data.getBoolean(AddonRunnerIpc.KEY_OK, false)) {
                            ExecutionResult(ok = true, json = data.getString(AddonRunnerIpc.KEY_BODY))
                        } else {
                            ExecutionResult(ok = false, error = data.getString(AddonRunnerIpc.KEY_ERROR) ?: "Addon execution failed")
                        }
                    )
                    completed.countDown()
                    true
                }
                else -> false
            }
        })

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: android.os.IBinder?) {
                serviceRef.set(binder?.let(::Messenger))
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                serviceRef.set(null)
                if (resultRef.get() == null) {
                    resultRef.set(ExecutionResult(ok = false, error = "Isolated addon service disconnected"))
                    completed.countDown()
                }
            }

            override fun onBindingDied(name: ComponentName?) {
                onServiceDisconnected(name)
            }

            override fun onNullBinding(name: ComponentName?) {
                resultRef.set(ExecutionResult(ok = false, error = "Isolated addon service returned an empty binding"))
                connected.countDown()
                completed.countDown()
            }
        }

        var bound = false
        try {
            bound = appContext.bindService(
                Intent(appContext, IsolatedQuickJsAddonService::class.java),
                connection,
                Context.BIND_AUTO_CREATE
            )
            if (!bound) return ExecutionResult(false, error = "Could not bind isolated addon service")
            if (!connected.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                return ExecutionResult(false, error = "Timed out connecting to isolated addon service")
            }
            val service = serviceRef.get()
                ?: return ExecutionResult(false, error = "Isolated addon service is unavailable")
            val request = Message.obtain(null, AddonRunnerIpc.MSG_EXECUTE).apply {
                replyTo = hostMessenger
                data = Bundle().apply {
                    putLong(AddonRunnerIpc.KEY_REQUEST_ID, nextRequestId())
                    putBoolean(AddonRunnerIpc.KEY_PLUGIN_ENABLED, pluginEnabled)
                    putBoolean(AddonRunnerIpc.KEY_SAFE_MODE, safeMode)
                    putString(AddonRunnerIpc.KEY_SCRIPT, script)
                    putString(AddonRunnerIpc.KEY_METHOD, method)
                    putString(AddonRunnerIpc.KEY_ARGUMENTS_JSON, argumentsJson)
                }
            }
            service.send(request)
            if (!completed.await(EXECUTION_WAIT_MS, TimeUnit.MILLISECONDS)) {
                return ExecutionResult(false, error = "Addon execution timed out")
            }
            return resultRef.get() ?: ExecutionResult(false, error = "Addon returned no result")
        } catch (error: Exception) {
            return ExecutionResult(false, error = error.message ?: "Addon runner failed")
        } finally {
            if (bound) runCatching { appContext.unbindService(connection) }
            thread.quitSafely()
        }
    }

    private fun brokerRequest(data: Bundle): BrokerResponse {
        val url = data.getString(AddonRunnerIpc.KEY_URL).orEmpty()
        val method = data.getString(AddonRunnerIpc.KEY_METHOD).orEmpty().uppercase()
        val body = data.getString(AddonRunnerIpc.KEY_BODY).orEmpty()
        val headersJson = data.getString(AddonRunnerIpc.KEY_HEADERS_JSON).orEmpty()
        require(url.isNotBlank()) { "Addon HTTP URL is empty" }
        require(method == "GET" || method == "POST") { "Addon HTTP method is not allowed" }
        require(headersJson.toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_HEADERS_JSON_BYTES) {
            "Addon HTTP headers exceed the size limit"
        }
        require(body.toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_HTTP_REQUEST_BODY_BYTES) {
            "Addon HTTP request body exceeds the size limit"
        }

        val headers = parseHeaders(headersJson)
        val options = RemoteHttpPolicy.RequestOptions(
            connectTimeoutMs = CONNECT_TIMEOUT_MS,
            readTimeoutMs = NETWORK_TIMEOUT_MS,
            maxBytes = AddonRunnerIpc.MAX_HTTP_BODY_BYTES,
            maxRedirects = MAX_REDIRECTS,
            headers = headers,
            readErrorBody = true,
            responseTooLargeMessage = "Addon HTTP response exceeds the 2 MiB limit"
        )
        val response = when (method) {
            "GET" -> {
                val binary = RemoteHttpPolicy.getBytes(url, options)
                BrokerResponse(binary.statusCode, binary.body, AddonHttpHeaders.encode(binary.responseHeaders))
            }
            else -> {
                val text = RemoteHttpPolicy.postText(
                    url,
                    body,
                    options,
                    contentType = headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value
                        ?: "application/json"
                )
                BrokerResponse(text.statusCode, text.body.toByteArray(Charsets.UTF_8), AddonHttpHeaders.encode(text.responseHeaders))
            }
        }
        return response
    }

    private fun parseHeaders(source: String): Map<String, String> {
        if (source.isBlank()) return emptyMap()
        val json = JSONObject(source)
        require(json.length() <= MAX_HEADER_COUNT) { "Too many addon HTTP headers" }
        val result = linkedMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val name = keys.next().trim()
            val value = json.optString(name, "")
            require(name.isNotBlank() && name.length <= 128) { "Invalid addon HTTP header name" }
            require(value.length <= 8 * 1024 && !value.contains('\r') && !value.contains('\n')) {
                "Invalid addon HTTP header value"
            }
            require(name.lowercase() !in FORBIDDEN_HEADERS) { "Addon cannot set the $name header" }
            result[name] = value
        }
        return result
    }

    private fun sendHttpResponse(messenger: Messenger?, requestId: Long, result: Result<BrokerResponse>) {
        if (messenger == null) return
        val response = result.getOrNull()
        val chunks = response?.body?.let(::chunkBytes).orEmpty().ifEmpty { listOf(byteArrayOf()) }
        chunks.forEachIndexed { index, chunk ->
            val message = Message.obtain(null, AddonRunnerIpc.MSG_HTTP_RESULT).apply {
                data = Bundle().apply {
                    putLong(AddonRunnerIpc.KEY_REQUEST_ID, requestId)
                    putInt(AddonRunnerIpc.KEY_STATUS_CODE, response?.statusCode ?: 502)
                    putString(AddonRunnerIpc.KEY_RESPONSE_HEADERS_JSON, response?.headersJson ?: "{}")
                    if (result.isFailure) {
                        putString(AddonRunnerIpc.KEY_ERROR, result.exceptionOrNull()?.message ?: "Host HTTP request failed")
                    } else {
                        putByteArray(AddonRunnerIpc.KEY_BODY_BYTES, chunk)
                    }
                    putBoolean(AddonRunnerIpc.KEY_FINAL, index == chunks.lastIndex)
                }
            }
            try {
                messenger.send(message)
            } catch (_: RemoteException) {
                return
            }
        }
    }

    private fun chunkBytes(value: ByteArray): List<ByteArray> {
        if (value.isEmpty()) return emptyList()
        val chunks = ArrayList<ByteArray>((value.size + AddonRunnerIpc.HTTP_IPC_CHUNK_BYTES - 1) / AddonRunnerIpc.HTTP_IPC_CHUNK_BYTES)
        var offset = 0
        while (offset < value.size) {
            val end = minOf(offset + AddonRunnerIpc.HTTP_IPC_CHUNK_BYTES, value.size)
            chunks += value.copyOfRange(offset, end)
            offset = end
        }
        return chunks
    }

    private fun chunkUtf16Safe(value: String): List<String> {
        if (value.isEmpty()) return emptyList()
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < value.length) {
            var end = minOf(start + AddonRunnerIpc.HTTP_IPC_CHUNK_CHARS, value.length)
            if (end < value.length && end > start &&
                value[end - 1].isHighSurrogate() && value[end].isLowSurrogate()
            ) end--
            chunks += value.substring(start, end)
            start = end
        }
        return chunks
    }

    private data class BrokerResponse(val statusCode: Int, val body: ByteArray, val headersJson: String)

    companion object {
        private val REQUEST_IDS = java.util.concurrent.atomic.AtomicLong(1L)
        private fun nextRequestId(): Long = REQUEST_IDS.getAndIncrement()

        private const val BIND_TIMEOUT_MS = 5_000L
        private const val EXECUTION_WAIT_MS = 17_000L
        private const val CONNECT_TIMEOUT_MS = 1_500
        private const val NETWORK_TIMEOUT_MS = 4_000
        private const val MAX_REDIRECTS = 3
        private const val MAX_HEADER_COUNT = 64
        private const val MAX_ARGUMENT_BYTES = 32 * 1024
        private val ALLOWED_METHODS = setOf("getCatalog", "search", "getStreams")
        private val FORBIDDEN_HEADERS = setOf(
            "host", "content-length", "connection", "transfer-encoding",
            "proxy-authorization", "proxy-connection", "upgrade"
        )
    }
}

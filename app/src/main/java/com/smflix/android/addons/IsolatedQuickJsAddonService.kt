package com.smflix.android.addons

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Process
import app.cash.quickjs.QuickJs
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/** The only Java capability exposed to addon JavaScript. */
internal interface QuickJsHttpBridge {
    fun httpGet(url: String, headersJson: String): String
}

internal interface QuickJsHttpPostBridge {
    fun httpPost(url: String, body: String, headersJson: String): String
}

/**
 * Runs QuickJS in a dedicated Android isolated process. No Android Context, file path,
 * INTERNET permission, or direct network client is exposed to provider JavaScript.
 * Each operation gets a fresh engine; the host unbinds this service at completion/deadline.
 */
class IsolatedQuickJsAddonService : Service() {
    private lateinit var ipcThread: HandlerThread
    private lateinit var executionThread: HandlerThread
    private lateinit var executionHandler: Handler
    private lateinit var incomingMessenger: Messenger
    private val pendingHttp = ConcurrentHashMap<Long, PendingHttp>()
    private val nextHttpRequestId = AtomicLong(1L)

    override fun onCreate() {
        super.onCreate()
        ipcThread = HandlerThread("SMflix-Addon-IPC").apply { start() }
        executionThread = HandlerThread("SMflix-QuickJS").apply { start() }
        executionHandler = Handler(executionThread.looper)
        incomingMessenger = Messenger(Handler(ipcThread.looper) { message ->
            when (message.what) {
                AddonRunnerIpc.MSG_EXECUTE -> {
                    val client = message.replyTo
                    if (client != null) {
                        val data = Bundle(message.data ?: Bundle())
                        executionHandler.post { executeRequest(client, data) }
                    }
                    true
                }
                AddonRunnerIpc.MSG_HTTP_RESULT -> {
                    val data = message.data ?: Bundle()
                    val id = data.getLong(AddonRunnerIpc.KEY_REQUEST_ID)
                    pendingHttp[id]?.let { pending ->
                        synchronized(pending) {
                            val error = data.getString(AddonRunnerIpc.KEY_ERROR)
                            if (error != null) pending.error = error
                            data.getString(AddonRunnerIpc.KEY_BODY)?.let { chunk ->
                                pending.bodyBuilder.append(chunk)
                            }
                            if (data.getBoolean(AddonRunnerIpc.KEY_FINAL, true)) {
                                pending.body = pending.bodyBuilder.toString().takeIf { pending.error == null }
                                pendingHttp.remove(id)
                                pending.latch.countDown()
                            }
                        }
                    }
                    true
                }
                else -> false
            }
        })
    }

    override fun onBind(intent: Intent?): IBinder = incomingMessenger.binder

    override fun onDestroy() {
        pendingHttp.values.forEach {
            it.error = "Isolated addon process stopped"
            it.latch.countDown()
        }
        pendingHttp.clear()
        executionThread.quitSafely()
        ipcThread.quitSafely()
        super.onDestroy()
        // This process is dedicated to this service; killing it is the hard timeout fallback.
        Process.killProcess(Process.myPid())
    }

    private fun executeRequest(client: Messenger, data: Bundle) {
        val requestId = data.getLong(AddonRunnerIpc.KEY_REQUEST_ID)
        val script = data.getString(AddonRunnerIpc.KEY_SCRIPT).orEmpty()
        val method = data.getString(AddonRunnerIpc.KEY_METHOD).orEmpty()
        val argumentsJson = data.getString(AddonRunnerIpc.KEY_ARGUMENTS_JSON).orEmpty()

        val result = runCatching {
            require(requestId > 0L) { "Invalid addon execution request" }
            require(script.isNotBlank()) { "Cached provider.js is empty" }
            require(script.toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_SCRIPT_BYTES) {
                "provider.js exceeds the isolated execution size limit"
            }
            require(method in ALLOWED_METHODS) { "Unsupported addon operation" }
            require(argumentsJson.toByteArray(Charsets.UTF_8).size <= MAX_ARGUMENT_BYTES) {
                "Addon operation arguments are too large"
            }

            val engine = QuickJs.create()
            try {
                engine.set("httpGet", QuickJsHttpBridge::class.java, object : QuickJsHttpBridge {
                    override fun httpGet(url: String, headersJson: String): String =
                        requestHttpFromHost(client, url, "GET", null, headersJson)
                })
                engine.set("httpPost", QuickJsHttpPostBridge::class.java, object : QuickJsHttpPostBridge {
                    override fun httpPost(url: String, body: String, headersJson: String): String =
                        requestHttpFromHost(client, url, "POST", body, headersJson)
                })
                engine.evaluate(script, "provider.js")
                val output = engine.evaluate(
                    buildInvocation(method, argumentsJson),
                    "smflix-addon-call.js"
                ) as? String ?: throw IllegalStateException("Addon operation did not return JSON text")

                require(output.toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_RESULT_BYTES) {
                    "Addon result exceeds the response size limit"
                }
                val parsed = org.json.JSONTokener(output).nextValue()
                require(parsed is JSONObject || parsed is org.json.JSONArray) {
                    "Addon operation must return a JSON object or array"
                }
                output
            } finally {
                engine.close()
            }
        }

        val response = Message.obtain(null, AddonRunnerIpc.MSG_EXECUTE_RESULT).apply {
            this.data = Bundle().apply {
                putLong(AddonRunnerIpc.KEY_REQUEST_ID, requestId)
                putBoolean(AddonRunnerIpc.KEY_OK, result.isSuccess)
                if (result.isSuccess) {
                    putString(AddonRunnerIpc.KEY_BODY, result.getOrThrow())
                } else {
                    putString(
                        AddonRunnerIpc.KEY_ERROR,
                        result.exceptionOrNull()?.message?.take(MAX_ERROR_LENGTH)
                            ?: "Addon execution failed"
                    )
                }
            }
        }
        runCatching { client.send(response) }
    }

    private fun requestHttpFromHost(
        client: Messenger,
        url: String,
        method: String,
        body: String?,
        headersJson: String
    ): String {
        require(url.isNotBlank()) { "Addon HTTP URL is empty" }
        require(headersJson.toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_HEADERS_JSON_BYTES) {
            "Addon HTTP headers exceed the size limit"
        }
        require((body ?: "").toByteArray(Charsets.UTF_8).size <= AddonRunnerIpc.MAX_HTTP_REQUEST_BODY_BYTES) {
            "Addon HTTP request body exceeds the size limit"
        }
        val id = nextHttpRequestId.getAndIncrement()
        val pending = PendingHttp()
        pendingHttp[id] = pending
        try {
            val request = Message.obtain(null, AddonRunnerIpc.MSG_HTTP_REQUEST).apply {
                replyTo = incomingMessenger
                data = Bundle().apply {
                    putLong(AddonRunnerIpc.KEY_REQUEST_ID, id)
                    putString(AddonRunnerIpc.KEY_URL, url)
                    putString(AddonRunnerIpc.KEY_METHOD, method)
                    putString(AddonRunnerIpc.KEY_BODY, body)
                    putString(AddonRunnerIpc.KEY_HEADERS_JSON, headersJson)
                }
            }
            client.send(request)
            if (!pending.latch.await(AddonRunnerIpc.HTTP_BRIDGE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                throw IllegalStateException("Host HTTP broker timed out")
            }
            pending.error?.let { throw IllegalStateException(it) }
            return pending.body ?: throw IllegalStateException("Host HTTP broker returned no body")
        } finally {
            pendingHttp.remove(id)
        }
    }

    private fun buildInvocation(method: String, argumentsJson: String): String {
        val methodLiteral = JSONObject.quote(method)
        val argumentsLiteral = JSONObject.quote(argumentsJson)
        return """
            (function () {
              var fn = globalThis[$methodLiteral];
              if (typeof fn !== "function") throw new Error("ADDON_METHOD_NOT_FOUND");
              var args = JSON.parse($argumentsLiteral);
              var value = fn.apply(globalThis, args);
              if (value && typeof value.then === "function") {
                throw new Error("ASYNC_PROVIDER_UNSUPPORTED_USE_SYNC_httpGet_or_httpPost");
              }
              if (typeof value === "undefined") throw new Error("ADDON_RESULT_UNDEFINED");
              return JSON.stringify(value);
            })()
        """.trimIndent()
    }

    private class PendingHttp {
        val latch = CountDownLatch(1)
        val bodyBuilder = StringBuilder()
        @Volatile var body: String? = null
        @Volatile var error: String? = null
    }

    companion object {
        private val ALLOWED_METHODS = setOf("getCatalog", "search", "getStreams")
        private const val MAX_ARGUMENT_BYTES = 32 * 1024
        private const val MAX_ERROR_LENGTH = 512
    }
}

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
import android.os.SystemClock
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
internal interface QuickJsHttpRequestBridge {
    fun httpRequest(url: String, method: String, body: String, headersJson: String): String
}
private data class QuickJsHttpResponse(val statusCode: Int, val headersJson: String, val body: String)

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
                            pending.statusCode = data.getInt(AddonRunnerIpc.KEY_STATUS_CODE, 200)
                            pending.headersJson = data.getString(AddonRunnerIpc.KEY_RESPONSE_HEADERS_JSON) ?: "{}"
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

            val startedAt = SystemClock.elapsedRealtime()
            val engine = QuickJs.create()
            try {
                engine.set("httpGet", QuickJsHttpBridge::class.java, object : QuickJsHttpBridge {
                    override fun httpGet(url: String, headersJson: String): String {
                        val response = requestHttpFromHost(client, url, "GET", null, headersJson)
                        if (response.statusCode !in 200..299) throw IllegalStateException("Addon HTTP request failed with status " + response.statusCode)
                        return response.body
                    }
                })
                engine.set("httpPost", QuickJsHttpPostBridge::class.java, object : QuickJsHttpPostBridge {
                    override fun httpPost(url: String, body: String, headersJson: String): String {
                        val response = requestHttpFromHost(client, url, "POST", body, headersJson)
                        if (response.statusCode !in 200..299) throw IllegalStateException("Addon HTTP request failed with status " + response.statusCode)
                        return response.body
                    }
                })
                engine.set("httpRequest", QuickJsHttpRequestBridge::class.java, object : QuickJsHttpRequestBridge {
                    override fun httpRequest(url: String, method: String, body: String, headersJson: String): String {
                        val response = requestHttpFromHost(client, url, method, body, headersJson)
                        return JSONObject().put("status", response.statusCode)
                            .put("headers", org.json.JSONTokener(response.headersJson).nextValue())
                            .put("body", response.body).toString()
                    }
                })
                engine.evaluate(COMMON_JS_BOOTSTRAP, "smflix-addon-bootstrap.js")
                engine.evaluate(script, "provider.js")
                val initialOutput = engine.evaluate(buildInvocation(method, argumentsJson), "smflix-addon-call.js") as? String
                    ?: throw IllegalStateException("Addon operation did not return JSON text")
                if (SystemClock.elapsedRealtime() >= startedAt + AddonRunnerIpc.EXECUTION_TIMEOUT_MS) {
                    throw IllegalStateException("Addon execution exceeded the 15-second timeout")
                }
                val output = if (initialOutput == ASYNC_PENDING_MARKER) awaitPromiseResult(engine, startedAt) else initialOutput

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
    ): QuickJsHttpResponse {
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
            return QuickJsHttpResponse(pending.statusCode, pending.headersJson, pending.body ?: "")
        } finally {
            pendingHttp.remove(id)
        }
    }

    private fun awaitPromiseResult(engine: QuickJs, startedAt: Long): String {
        var jobs = 0
        val deadline = startedAt + AddonRunnerIpc.EXECUTION_TIMEOUT_MS
        while (true) {
            if (SystemClock.elapsedRealtime() >= deadline) throw IllegalStateException("Addon Promise exceeded the 15-second execution timeout")
            val ran = engine.executePendingJob()
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw IllegalStateException("Addon Promise exceeded the 15-second execution timeout")
            }
            val done = engine.evaluate("globalThis.__smflixAddonAsyncResult.done === true") as? Boolean ?: false
            if (done) {
                val error = engine.evaluate("globalThis.__smflixAddonAsyncResult.error") as? String
                if (!error.isNullOrBlank()) throw IllegalStateException("Addon Promise rejected: " + error.take(MAX_ERROR_LENGTH))
                return engine.evaluate("globalThis.__smflixAddonAsyncResult.value") as? String
                    ?: throw IllegalStateException("Addon Promise resolved without a JSON result")
            }
            if (!ran) throw IllegalStateException("Addon Promise is pending but no runnable QuickJS jobs remain")
            jobs++
            if (jobs >= MAX_PENDING_JOBS) throw IllegalStateException("Addon Promise exceeded the pending-job limit")
        }
    }

    private fun buildInvocation(method: String, argumentsJson: String): String {
        val methodLiteral = JSONObject.quote(method)
        val argumentsLiteral = JSONObject.quote(argumentsJson)
        return """
            (function () {
              var args = JSON.parse($argumentsLiteral);
              var roots = [];
              function addRoot(label, value) {
                if (value !== null && (typeof value === "object" || typeof value === "function")) {
                  roots.push({ label: label, value: value });
                }
              }
              function safeGet(value, key) {
                try { return value == null ? undefined : value[key]; } catch (_) { return undefined; }
              }
              function keysOf(value) {
                try { return value == null ? [] : Object.getOwnPropertyNames(Object(value)); }
                catch (error) { return ["<keys unavailable: " + String(error) + ">"]; }
              }
              var moduleValue = safeGet(globalThis, "module");
              var moduleExports = safeGet(moduleValue, "exports");
              var exported = safeGet(globalThis, "exports");
              addRoot("globalThis", globalThis);
              addRoot("module.exports", moduleExports);
              addRoot("exports", exported);

              function findFunction(names) {
                for (var r = 0; r < roots.length; r++) {
                  var root = roots[r];
                  var targets = [{ owner: root.value, label: root.label }];
                  var defaultValue = safeGet(root.value, "default");
                  if (defaultValue !== undefined && defaultValue !== root.value) {
                    targets.push({ owner: defaultValue, label: root.label + ".default" });
                    var nestedDefault = safeGet(defaultValue, "default");
                    if (nestedDefault !== undefined && nestedDefault !== defaultValue) {
                      targets.push({ owner: nestedDefault, label: root.label + ".default.default" });
                    }
                  }
                  for (var t = 0; t < targets.length; t++) {
                    for (var n = 0; n < names.length; n++) {
                      var candidate = safeGet(targets[t].owner, names[n]);
                      if (typeof candidate === "function") {
                        return { fn: candidate, owner: targets[t].owner, name: names[n], source: targets[t].label };
                      }
                    }
                  }
                }
                return null;
              }
              function callSync(found, callArgs) {
                var value = found.fn.apply(found.owner, callArgs);
                if (value && typeof value.then === "function") {
                  throw new Error("ASYNC_PROVIDER_UNSUPPORTED_USE_SYNC_httpGet_or_httpPost");
                }
                if (typeof value === "undefined") throw new Error("ADDON_RESULT_UNDEFINED");
                return value;
              }

              var names = [$methodLiteral];
              if ($methodLiteral === "getStreams") {
                names = ["getStreams", "getVideoSources", "getStream", "resolveStreams", "fetchStreams", "getStreamUrls", "streams"];
              }
              var found = findFunction(names);
              // A CommonJS module may export the provider function itself as module.exports
              // or module.exports.default rather than exporting a named method.
              function findDefaultFunction() {
                for (var r = 0; r < roots.length; r++) {
                  var root = roots[r];
                  if (root.label !== "globalThis" && typeof root.value === "function") {
                    return { fn: root.value, owner: root.value, name: "default", source: root.label };
                  }
                  var defaultValue = safeGet(root.value, "default");
                  if (typeof defaultValue === "function") {
                    return { fn: defaultValue, owner: root.value, name: "default", source: root.label + ".default" };
                  }
                }
                return null;
              }
              var value;
              if (!found && $methodLiteral === "getStreams") found = findDefaultFunction();
              if (found) {
                value = found.fn.apply(found.owner, args);
                if (typeof value === "undefined") throw new Error("ADDON_RESULT_UNDEFINED");
              } else if ($methodLiteral === "getStreams") {
                // Common provider shape: search(id, type) -> candidates, then load(candidateUrl).
                var searchFn = findFunction(["search"]);
                var loadFn = findFunction(["load"]);
                if (searchFn && loadFn) {
                  // Search and load may each be synchronous or Promise-returning.
                  value = (async function () {
                    var matches = await searchFn.fn.apply(searchFn.owner, args);
                    var entries = Array.isArray(matches) ? matches :
                      (matches && Array.isArray(matches.results) ? matches.results :
                      (matches && Array.isArray(matches.items) ? matches.items :
                      (matches && Array.isArray(matches.results?.items) ? matches.results.items : [matches])));
                    var loadedStreams = [];
                    for (var i = 0; i < entries.length && i < 20; i++) {
                      var entry = entries[i];
                      var reference = entry;
                      if (entry && typeof entry === "object") {
                        reference = entry.url || entry.href || entry.link || entry.id || entry.slug || entry;
                      }
                      var loaded = await loadFn.fn.apply(loadFn.owner, [reference]);
                      if (Array.isArray(loaded)) {
                        loaded.forEach(function (item) { loadedStreams.push(item); });
                      } else if (loaded && Array.isArray(loaded.streams)) {
                        loaded.streams.forEach(function (item) { loadedStreams.push(item); });
                      } else {
                        loadedStreams.push(loaded);
                      }
                    }
                    return { streams: loadedStreams };
                  })();
                }
              }
              if (typeof value === "undefined") {
                throw new Error("ADDON_METHOD_NOT_FOUND method=" + $methodLiteral +
                  " globalThis=" + JSON.stringify(keysOf(globalThis)) +
                  " module.exports=" + JSON.stringify(keysOf(moduleExports)) +
                  " exports=" + JSON.stringify(keysOf(exported)));
              }
              if (value && typeof value.then === "function") {
                var state = { done: false, value: null, error: null };
                globalThis.__smflixAddonAsyncResult = state;
                Promise.resolve(value).then(function (resolved) {
                  var json = JSON.stringify(resolved);
                  state.value = typeof json === "string" ? json : "null";
                  state.done = true;
                }, function (rejected) {
                  try { state.error = String(rejected && rejected.message ? rejected.message : rejected); }
                  catch (_) { state.error = "Addon Promise rejected"; }
                  state.done = true;
                });
                return "__SMFLIX_ASYNC_PENDING__";
              }
              return JSON.stringify(value);
            })()
        """.trimIndent()
    }

    private class PendingHttp {
        val latch = CountDownLatch(1)
        val bodyBuilder = StringBuilder()
        @Volatile var body: String? = null
        @Volatile var error: String? = null
        @Volatile var statusCode: Int = 200
        @Volatile var headersJson: String = "{}"
    }

    companion object {
        private const val COMMON_JS_BOOTSTRAP = """
            (function () {
              if (typeof globalThis.module === "undefined") globalThis.module = { exports: {} };
              if (typeof globalThis.exports === "undefined") globalThis.exports = globalThis.module.exports;
              globalThis.fetch = function (url, options) {
                options = options || {};
                var method = String(options.method || "GET").toUpperCase();
                if (method !== "GET" && method !== "POST") return Promise.reject(new Error("Addon fetch supports GET and POST only"));
                var headers = options.headers || {};
                if (headers && typeof headers.forEach === "function") {
                  var values = {};
                  headers.forEach(function (value, name) { values[name] = value; });
                  headers = values;
                }
                var headersJson;
                try { headersJson = JSON.stringify(headers); } catch (error) { return Promise.reject(error); }
                try {
                  var wire = JSON.parse(httpRequest(String(url), method, options.body == null ? "" : String(options.body), headersJson || "{}"));
                  var rawHeaders = wire.headers || {};
                  var response = {
                    ok: wire.status >= 200 && wire.status < 300,
                    status: wire.status,
                    headers: {
                      get: function (name) {
                        var wanted = String(name).toLowerCase();
                        var names = Object.keys(rawHeaders);
                        for (var i = 0; i < names.length; i++) if (names[i].toLowerCase() === wanted) return rawHeaders[names[i]];
                        return null;
                      },
                      has: function (name) { return this.get(name) !== null; },
                      forEach: function (fn, self) {
                        var that = this;
                        Object.keys(rawHeaders).forEach(function (name) { fn.call(self, rawHeaders[name], name, that); });
                      }
                    },
                    text: function () { return Promise.resolve(wire.body); },
                    json: function () {
                      try { return Promise.resolve(JSON.parse(wire.body)); } catch (error) { return Promise.reject(error); }
                    }
                  };
                  return Promise.resolve(response);
                } catch (error) { return Promise.reject(error); }
              };
            })();
        """
        private val ALLOWED_METHODS = setOf("getCatalog", "search", "getStreams")
        private const val MAX_ARGUMENT_BYTES = 32 * 1024
        private const val MAX_ERROR_LENGTH = 4096
        private const val MAX_PENDING_JOBS = 1024
        private const val ASYNC_PENDING_MARKER = "__SMFLIX_ASYNC_PENDING__"
    }
}

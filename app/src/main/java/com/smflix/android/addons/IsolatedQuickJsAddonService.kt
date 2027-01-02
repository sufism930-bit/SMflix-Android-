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
import android.util.Log
import app.cash.quickjs.QuickJs
import com.smflix.android.plugins.runtime.PluginExecutionPolicy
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

internal interface QuickJsUrlBridge {
    fun parseUrl(url: String, base: String): String
}

internal interface QuickJsSleepBridge {
    fun sleep(milliseconds: Long): String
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
            PluginExecutionPolicy.requireExecutionAllowed(
                enabled = data.getBoolean(AddonRunnerIpc.KEY_PLUGIN_ENABLED, false),
                safeMode = data.getBoolean(AddonRunnerIpc.KEY_SAFE_MODE, true)
            )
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
            engine.setExecutionTimeout(AddonRunnerIpc.EXECUTION_TIMEOUT_MS)
            try {
                engine.set("httpGet", QuickJsHttpBridge::class.java, object : QuickJsHttpBridge {
                    override fun httpGet(url: String, headersJson: String): String {
                        val response = requestHttpFromHost(client, url, "GET", null, headersJson, method)
                        if (response.statusCode !in 200..299) throw IllegalStateException("Addon HTTP request failed with status " + response.statusCode)
                        return response.body
                    }
                })
                engine.set("httpPost", QuickJsHttpPostBridge::class.java, object : QuickJsHttpPostBridge {
                    override fun httpPost(url: String, body: String, headersJson: String): String {
                        val response = requestHttpFromHost(client, url, "POST", body, headersJson, method)
                        if (response.statusCode !in 200..299) throw IllegalStateException("Addon HTTP request failed with status " + response.statusCode)
                        return response.body
                    }
                })
                engine.set("httpRequest", QuickJsHttpRequestBridge::class.java, object : QuickJsHttpRequestBridge {
                    override fun httpRequest(url: String, requestMethod: String, body: String, headersJson: String): String {
                        val response = requestHttpFromHost(client, url, requestMethod, body, headersJson, method)
                        return JSONObject().put("status", response.statusCode)
                            .put("headers", org.json.JSONTokener(response.headersJson).nextValue())
                            .put("body", response.body).toString()
                    }
                })
                engine.set("__parse_url", QuickJsUrlBridge::class.java, object : QuickJsUrlBridge {
                    override fun parseUrl(url: String, base: String): String =
                        AddonUrlParser.parse(url, base).toString()
                })
                engine.set("__plugin_sleep", QuickJsSleepBridge::class.java, object : QuickJsSleepBridge {
                    override fun sleep(milliseconds: Long): String {
                        val bounded = milliseconds.coerceIn(0L, MAX_TIMER_DELAY_MS)
                        if (bounded > 0L) Thread.sleep(bounded)
                        return "true"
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
        headersJson: String,
        addonOperation: String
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
            val responseBody = pending.body ?: ""
            val contentType = runCatching {
                val headers = JSONObject(pending.headersJson)
                val keys = headers.keys()
                var found = ""
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key.equals("content-type", ignoreCase = true)) {
                        found = headers.optString(key)
                        break
                    }
                }
                found
            }.getOrDefault("")
            Log.i(
                HTTP_LOG_TAG,
                "operation=" + addonOperation + " method=" + method +
                    " status=" + pending.statusCode + " contentType=" +
                    (contentType.ifBlank { "unknown" }) + " bodyBytes=" +
                    responseBody.toByteArray(Charsets.UTF_8).size
            )
            return QuickJsHttpResponse(pending.statusCode, pending.headersJson, responseBody)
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
              var metadata = args[2] && typeof args[2] === "object" ? args[2] : {};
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
              if ($methodLiteral === "getStreams") {
                var searchFn = findFunction(["search"]);
                var detailFn = findFunction(["getDetail", "getMovieDetail", "detail"]);
                var episodesFn = findFunction(["getEpisodes", "getSeasonEpisodes", "episodes"]);
                var videoFn = found;
                var loadFn = findFunction(["load"]);
                var hasPlaybackIdentity = typeof metadata.title === "string" && metadata.title.trim().length > 0;
                if (metadata.contract !== "nuvio" && searchFn && videoFn && hasPlaybackIdentity && (detailFn || episodesFn)) {
                  value = (async function () {
                    var wrapperKeys = ["results", "items", "data", "list", "movies", "shows", "entries", "content"];
                    function asList(result, depth) {
                      if (Array.isArray(result)) return result;
                      if (result == null) return [];
                      if (typeof result !== "object") return [result];
                      if ((depth || 0) < 4) {
                        for (var k = 0; k < wrapperKeys.length; k++) {
                          var nested = result[wrapperKeys[k]];
                          if (Array.isArray(nested)) return nested;
                          if (nested && typeof nested === "object") {
                            var unwrapped = asList(nested, (depth || 0) + 1);
                            if (unwrapped.length) return unwrapped;
                          }
                        }
                      }
                      return [result];
                    }
                    function searchShape(result) {
                      var type = Array.isArray(result) ? "array" : result === null ? "null" : typeof result;
                      var keys = result && typeof result === "object" ? Object.keys(result).slice(0, 40) : [];
                      var list = asList(result);
                      var first = list.length ? list[0] : null;
                      return {
                        type: type,
                        keys: keys,
                        count: list.length,
                        firstItemType: Array.isArray(first) ? "array" : first === null ? "null" : typeof first,
                        firstItemKeys: first && typeof first === "object" ? Object.keys(first).slice(0, 40) : []
                      };
                    }
                    function textOf(item, keys) {
                      if (item == null) return "";
                      if (typeof item === "string") return item;
                      for (var k = 0; k < keys.length; k++) {
                        var v = item[keys[k]];
                        if (v != null && String(v).trim()) return String(v);
                      }
                      return "";
                    }
                    function normalizeTitle(text) {
                      return String(text || "").toLowerCase().replace(/\b(the|a|an)\b/g, " ")
                        .replace(/[^a-z0-9]+/g, " ").trim().replace(/\s+/g, " ");
                    }
                    function resultScore(item) {
                      var candidateTitle = textOf(item, ["title", "name", "original_title", "originalTitle", "label"]);
                      var wanted = normalizeTitle(metadata.title);
                      var candidate = normalizeTitle(candidateTitle);
                      if (!candidate) return -100;
                      var score = candidate === wanted ? 100 : 0;
                      if (candidate && wanted && (candidate.indexOf(wanted) >= 0 || wanted.indexOf(candidate) >= 0)) score += 45;
                      var wantedWords = wanted.split(" ").filter(Boolean);
                      var candidateWords = candidate.split(" ").filter(Boolean);
                      var overlap = wantedWords.filter(function (word) { return candidateWords.indexOf(word) >= 0; }).length;
                      score += wantedWords.length ? Math.round(35 * overlap / wantedWords.length) : 0;
                      var candidateYear = textOf(item, ["year", "releaseYear", "release_year", "first_air_date", "release_date"]).match(/\b(19|20)\d{2}\b/);
                      if (metadata.year && candidateYear) score += candidateYear[0] === String(metadata.year) ? 25 : -15;
                      return score;
                    }
                    function referenceOf(item, depth) {
                      if (item == null) return null;
                      if (typeof item === "string" || typeof item === "number") {
                        var primitive = String(item).trim();
                        return primitive ? primitive : null;
                      }
                      if (typeof item !== "object" || (depth || 0) > 2) return null;
                      var referenceKeys = [
                        "id", "url", "link", "episodeId", "episode_id", "streamId",
                        "stream_id", "slug", "href", "episodeUrl", "episode_url",
                        "watchUrl", "watch_url"
                      ];
                      for (var r = 0; r < referenceKeys.length; r++) {
                        var candidate = item[referenceKeys[r]];
                        if (typeof candidate === "string" || typeof candidate === "number") {
                          var text = String(candidate).trim();
                          if (text) return text;
                        }
                      }
                      for (var n = 0; n < referenceKeys.length; n++) {
                        var nested = item[referenceKeys[n]];
                        if (nested && typeof nested === "object") {
                          var unwrapped = referenceOf(nested, (depth || 0) + 1);
                          if (unwrapped != null) return unwrapped;
                        }
                      }
                      return null;
                    }
                    function episodeList(detail) {
                      var list = Array.isArray(detail) ? detail :
                        asList(detail && (detail.episodes || detail.items || detail.results || detail.data ||
                          (detail.data && (detail.data.episodes || detail.data.items || detail.data.results))));
                      if (list.length === 1 && list[0] && typeof list[0] === "object" && Array.isArray(list[0].seasons)) {
                        list = list[0].seasons;
                      }
                      if (list.length && list.some(function (item) { return item && typeof item === "object" && Array.isArray(item.episodes); })) {
                        var flattened = [];
                        list.forEach(function (season) {
                          var seasonNumber = season.season || season.seasonNumber || season.season_number || season.number;
                          asList(season.episodes || season.items).forEach(function (ep) {
                            if (ep && typeof ep === "object" && seasonNumber != null &&
                                ep.season == null && ep.seasonNumber == null && ep.season_number == null) {
                              var copy = {};
                              Object.keys(ep).forEach(function (key) { copy[key] = ep[key]; });
                              copy.season = seasonNumber;
                              flattened.push(copy);
                            } else flattened.push(ep);
                          });
                        });
                        list = flattened;
                      }
                      return list;
                    }
                    // Add-on contract: search(query, page). Page defaults to 1.
                    // Content type is optional third-argument context, never the page argument.
                    var matches = await searchFn.fn.apply(searchFn.owner, [
                      metadata.title,
                      1,
                      metadata.type || args[1] || "movie"
                    ]);
                    var rawSearchShape = searchShape(matches);
                    var entries = asList(matches).filter(function (entry) { return entry != null; });
                    if (!entries.length) {
                      // Preserve provider compatibility: if search has no usable hits, try its resolver with the original lookup ID.
                      try {
                        var directFallback = await videoFn.fn.apply(videoFn.owner, [args[0], metadata.type || args[1], metadata]);
                        if (directFallback != null) return directFallback;
                      } catch (fallbackError) {
                        var fallbackMessage = String(fallbackError && fallbackError.message ? fallbackError.message : fallbackError);
                        throw new Error("Provider search returned no results for title=" + metadata.title +
                          "; rawShape=" + JSON.stringify(rawSearchShape) + "; direct getVideoSources fallback failed: " + fallbackMessage);
                      }
                      throw new Error("Provider search returned no results for title=" + metadata.title +
                        "; rawShape=" + JSON.stringify(rawSearchShape) + "; direct getVideoSources fallback returned empty");
                    }
                    entries.sort(function (a, b) { return resultScore(b) - resultScore(a); });
                    var selected = entries[0];
                    var selectedScore = resultScore(selected);
                    if (selectedScore < 10) {
                      try {
                        var lowConfidenceFallback = await videoFn.fn.apply(videoFn.owner, [args[0], metadata.type || args[1], metadata]);
                        if (lowConfidenceFallback != null) return lowConfidenceFallback;
                      } catch (fallbackError) {
                        var lowFallbackMessage = String(fallbackError && fallbackError.message ? fallbackError.message : fallbackError);
                        throw new Error("Provider search found no reliable title match for " + metadata.title +
                          "; rawShape=" + JSON.stringify(rawSearchShape) + "; direct getVideoSources fallback failed: " + lowFallbackMessage);
                      }
                      throw new Error("Provider search found no reliable title match for " + metadata.title +
                        "; rawShape=" + JSON.stringify(rawSearchShape) + "; direct getVideoSources fallback returned empty");
                    }
                    var detail = selected;
                    if (detailFn) {
                      try { detail = await detailFn.fn.apply(detailFn.owner, [selected]); }
                      catch (detailError) {
                        try { detail = await detailFn.fn.apply(detailFn.owner, [referenceOf(selected)]); }
                        catch (_) { detail = selected; }
                      }
                      if (detail == null) {
                        try { detail = await detailFn.fn.apply(detailFn.owner, [referenceOf(selected)]); }
                        catch (_) { detail = selected; }
                      }
                      if (detail == null) detail = selected;
                    }
                    var resolved = detail;
                    var isSeries = ["series", "tv", "show"].indexOf(String(metadata.type || args[1] || "").toLowerCase()) >= 0;
                    if (isSeries && episodesFn) {
                      var episodeResult;
                      var episodes = [];
                      try {
                        episodeResult = await episodesFn.fn.apply(episodesFn.owner, [detail, metadata.season, metadata.episode]);
                        episodes = episodeList(episodeResult);
                      } catch (episodeError) {
                        episodeResult = null;
                      }
                      if (!episodes.length) {
                        try {
                          episodeResult = await episodesFn.fn.apply(episodesFn.owner, [referenceOf(detail) || detail, metadata.season, metadata.episode]);
                          episodes = episodeList(episodeResult);
                        } catch (_) {
                          if (episodeResult == null) episodeResult = [];
                        }
                      }
                      if (episodes.length) {
                        var wantedSeason = metadata.season == null ? null : Number(metadata.season);
                        var wantedEpisode = metadata.episode == null ? null : Number(metadata.episode);
                        function numberOf(item, keys) {
                          for (var k = 0; k < keys.length; k++) {
                            var n = Number(item && item[keys[k]]);
                            if (Number.isFinite(n) && n > 0) return n;
                          }
                          return null;
                        }
                        var picked = episodes.find(function (ep) {
                          var season = numberOf(ep, ["season", "seasonNumber", "season_number", "seasonNo"]);
                          var episode = numberOf(ep, ["episode", "episodeNumber", "episode_number", "episodeNo", "number"]);
                          return (wantedSeason == null || season == null || season === wantedSeason) &&
                            (wantedEpisode == null || episode === wantedEpisode);
                        });
                        if (!picked && wantedEpisode != null) {
                          picked = episodes.find(function (ep) {
                            return numberOf(ep, ["episode", "episodeNumber", "episode_number", "episodeNo", "number"]) === wantedEpisode;
                          });
                        }
                        if (!picked && wantedEpisode == null) picked = episodes[0];
                        if (!picked) throw new Error("Provider episode list did not contain requested S" +
                          String(wantedSeason || 1) + "E" + String(wantedEpisode || 1));
                        resolved = picked;
                      } else if (wantedEpisodeRequired()) {
                        throw new Error("Provider returned no episode list for requested season/episode");
                      }
                    }
                    var resolvedRef = referenceOf(resolved);
                    if (resolvedRef == null) {
                      throw new Error("Provider result did not contain a string stream reference (id/url/link/episodeId/streamId/slug)");
                    }
                    var streams = await videoFn.fn.apply(videoFn.owner, [resolvedRef, metadata.type || args[1], metadata]);
                    return streams;
                    function wantedEpisodeRequired() { return metadata.episode != null; }
                  })();
                } else if (!found && loadFn && searchFn) {
                  value = (async function () {
                    var matches = await searchFn.fn.apply(searchFn.owner, args);
                    var entries = asList(matches);
                    var loadedStreams = [];
                    for (var i = 0; i < entries.length && i < 20; i++) {
                      var loaded = await loadFn.fn.apply(loadFn.owner, [referenceOf(entries[i])]);
                      if (Array.isArray(loaded)) loaded.forEach(function (item) { loadedStreams.push(item); });
                      else if (loaded && Array.isArray(loaded.streams)) loaded.streams.forEach(function (item) { loadedStreams.push(item); });
                      else loadedStreams.push(loaded);
                    }
                    return { streams: loadedStreams };
                  })();
                }
              }
              if (typeof value === "undefined" && found) {
                if ($methodLiteral === "getStreams") {
                  // Nuvio provider contract: getStreams(tmdbId, mediaType, season, episode, userConfig).
                  var providerMediaType = String(metadata.type || args[1] || "movie").toLowerCase();
                  if (providerMediaType === "series" || providerMediaType === "show") providerMediaType = "tv";
                  var providerSeason = metadata.season == null ? 1 : Number(metadata.season);
                  var providerEpisode = metadata.episode == null ? 1 : Number(metadata.episode);
                  if (!Number.isFinite(providerSeason) || providerSeason < 1) providerSeason = 1;
                  if (!Number.isFinite(providerEpisode) || providerEpisode < 1) providerEpisode = 1;
                  var providerConfig = metadata.userConfig && typeof metadata.userConfig === "object"
                    ? metadata.userConfig
                    : (metadata.config && typeof metadata.config === "object" ? metadata.config : {});
                  value = found.fn.apply(found.owner, [
                    args[0], providerMediaType, providerSeason, providerEpisode, providerConfig
                  ]);
                } else {
                  value = found.fn.apply(found.owner, args);
                }
              }
              if (typeof value === "undefined" && !found && $methodLiteral === "getStreams") {
                var fallbackSearch = findFunction(["search"]);
                var fallbackLoad = findFunction(["load"]);
                if (fallbackSearch && fallbackLoad) {
                  value = (async function () {
                    var matches = await fallbackSearch.fn.apply(fallbackSearch.owner, args);
                    var entries = Array.isArray(matches) ? matches :
                      (matches && Array.isArray(matches.results) ? matches.results :
                      (matches && Array.isArray(matches.items) ? matches.items : [matches]));
                    var loadedStreams = [];
                    for (var i = 0; i < entries.length && i < 20; i++) {
                      var loaded = await fallbackLoad.fn.apply(fallbackLoad.owner, [referenceOf(entries[i])]);
                      if (Array.isArray(loaded)) loaded.forEach(function (item) { loadedStreams.push(item); });
                      else if (loaded && Array.isArray(loaded.streams)) loaded.streams.forEach(function (item) { loadedStreams.push(item); });
                      else loadedStreams.push(loaded);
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
                  try {
                    var message = String(rejected && rejected.message ? rejected.message : rejected);
                    var stack = rejected && rejected.stack ? String(rejected.stack) : "";
                    state.error = message + (stack ? "\n" + stack : "");
                  } catch (_) { state.error = "Addon Promise rejected (stack unavailable)"; }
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
              if (typeof globalThis.global === "undefined") globalThis.global = globalThis;
              if (typeof globalThis.window === "undefined") globalThis.window = globalThis;
              if (typeof globalThis.self === "undefined") globalThis.self = globalThis;
              if (typeof globalThis.console === "undefined") {
                var __smflixConsole = function () {};
                globalThis.console = {
                  log: __smflixConsole, info: __smflixConsole, warn: __smflixConsole,
                  error: __smflixConsole, debug: __smflixConsole
                };
              }

              // Nuvio-compatible URL primitives backed by java.net.URI in the host.
              if (typeof globalThis.URLSearchParams === "undefined") {
                globalThis.URLSearchParams = function (initial, onChange) {
                  this._values = [];
                  this._onChange = typeof onChange === "function" ? onChange : null;
                  var self = this;
                  if (typeof initial === "string") {
                    initial.replace(/^\\?/, "").split("&").forEach(function (part) {
                      if (!part) return;
                      var pieces = part.split("=");
                      self.append(decodeURIComponent(pieces[0].replace(/\\+/g, " ")),
                        decodeURIComponent((pieces.slice(1).join("=") || "").replace(/\\+/g, " ")));
                    });
                  } else if (initial && typeof initial === "object") {
                    Object.keys(initial).forEach(function (key) { self.append(key, initial[key]); });
                  }
                };
                URLSearchParams.prototype._changed = function () { if (this._onChange) this._onChange(this.toString()); };
                URLSearchParams.prototype.append = function (key, value) {
                  this._values.push([String(key), String(value)]); this._changed();
                };
                URLSearchParams.prototype.set = function (key, value) {
                  this._values = this._values.filter(function (pair) { return pair[0] !== String(key); });
                  this._values.push([String(key), String(value)]); this._changed();
                };
                URLSearchParams.prototype.get = function (key) {
                  var item = this._values.find(function (pair) { return pair[0] === String(key); });
                  return item ? item[1] : null;
                };
                URLSearchParams.prototype.getAll = function (key) {
                  return this._values.filter(function (pair) { return pair[0] === String(key); }).map(function (pair) { return pair[1]; });
                };
                URLSearchParams.prototype.has = function (key) { return this._values.some(function (pair) { return pair[0] === String(key); }); };
                URLSearchParams.prototype.delete = function (key) {
                  this._values = this._values.filter(function (pair) { return pair[0] !== String(key); });
                  this._changed();
                };
                URLSearchParams.prototype.forEach = function (callback, self) {
                  this._values.slice().forEach(function (pair) { callback.call(self, pair[1], pair[0], this); }, this);
                };
                URLSearchParams.prototype.entries = function () { return this._values.slice(); };
                URLSearchParams.prototype.keys = function () { return this._values.map(function (pair) { return pair[0]; }); };
                URLSearchParams.prototype.values = function () { return this._values.map(function (pair) { return pair[1]; }); };
                URLSearchParams.prototype.toString = function () {
                  return this._values.map(function (pair) {
                    return encodeURIComponent(pair[0]) + "=" + encodeURIComponent(pair[1]);
                  }).join("&");
                };
              }

              if (typeof globalThis.URL === "undefined") {
                globalThis.URL = function (input, base) {
                  var parsed = JSON.parse(__parse_url(String(input), base == null ? "" : String(base.href || base)));
                  this.href = parsed.href;
                  this.protocol = parsed.protocol;
                  this.host = parsed.host;
                  this.hostname = parsed.hostname;
                  this.port = parsed.port;
                  this.pathname = parsed.pathname;
                  this.search = parsed.search;
                  this.hash = parsed.hash;
                  this.origin = parsed.origin;
                  var self = this;
                  this.searchParams = new URLSearchParams(parsed.search || "", function (query) {
                    self.search = query ? "?" + query : "";
                    self.href = self.origin + self.pathname + self.search + self.hash;
                  });
                };
                URL.prototype.toString = function () { return this.href; };
                URL.prototype.toJSON = function () { return this.href; };
              }

              if (typeof globalThis.setTimeout === "undefined") {
                var __smflixTimerId = 0;
                var __smflixTimers = Object.create(null);
                globalThis.setTimeout = function (callback, delay) {
                  if (typeof callback !== "function") throw new TypeError("Timer callback must be a function");
                  var id = ++__smflixTimerId;
                  var args = Array.prototype.slice.call(arguments, 2);
                  __smflixTimers[id] = true;
                  Promise.resolve().then(function () {
                    __plugin_sleep(Math.min(5000, Math.max(0, Number(delay) || 0)));
                    if (!__smflixTimers[id]) return;
                    delete __smflixTimers[id];
                    callback.apply(globalThis, args);
                  });
                  return id;
                };
                globalThis.clearTimeout = function (id) { delete __smflixTimers[id]; };
                globalThis.setInterval = function (callback, delay) {
                  if (typeof callback !== "function") throw new TypeError("Timer callback must be a function");
                  var id = ++__smflixTimerId;
                  var args = Array.prototype.slice.call(arguments, 2);
                  var duration = Math.max(1, Math.min(5000, Number(delay) || 0));
                  __smflixTimers[id] = true;
                  function tick() {
                    Promise.resolve().then(function () {
                      __plugin_sleep(duration);
                      if (!__smflixTimers[id]) return;
                      callback.apply(globalThis, args);
                      if (__smflixTimers[id]) tick();
                    });
                  }
                  tick();
                  return id;
                };
                globalThis.clearInterval = globalThis.clearTimeout;
              }

              if (typeof globalThis.AbortSignal === "undefined") {
                globalThis.AbortSignal = function () { this.aborted = false; this.reason = undefined; this._listeners = []; };
                AbortSignal.prototype.addEventListener = function (type, listener) {
                  if (type === "abort" && typeof listener === "function") this._listeners.push(listener);
                };
                AbortSignal.prototype.removeEventListener = function (type, listener) {
                  if (type === "abort") this._listeners = this._listeners.filter(function (item) { return item !== listener; });
                };
                AbortSignal.prototype.dispatchEvent = function (event) {
                  if (!event || event.type !== "abort") return true;
                  this._listeners.slice().forEach(function (listener) { try { listener.call(this, event); } catch (_) {} }, this);
                  return true;
                };
                AbortSignal.timeout = function (delay) {
                  var signal = new AbortSignal();
                  setTimeout(function () {
                    signal.aborted = true;
                    signal.reason = new Error("The operation timed out");
                    signal.dispatchEvent({ type: "abort" });
                  }, delay);
                  return signal;
                };
                globalThis.AbortController = function () { this.signal = new AbortSignal(); };
                AbortController.prototype.abort = function (reason) {
                  if (this.signal.aborted) return;
                  this.signal.aborted = true;
                  this.signal.reason = reason || new Error("The operation was aborted");
                  this.signal.dispatchEvent({ type: "abort" });
                };
              }

              function smflixAbsUrl(path, base) {
                var value = String(path == null ? "" : path).trim();
                if (!value) return value;
                if (/^https?:\/\//i.test(value)) return value;
                var rootBase = base || globalThis.baseUrl || globalThis.BASE_URL ||
                  globalThis.currentUrl || globalThis.providerUrl ||
                  (globalThis.location && globalThis.location.href) || "";
                rootBase = String(rootBase || "");
                if (!rootBase) return value;
                var originMatch = /^(https?:\/\/[^\/?#]+)/i.exec(rootBase);
                if (value.indexOf("//") === 0) return (originMatch ? originMatch[1].split(":")[0] : "https:") + ":" + value;
                if (value.charAt(0) === "/" && originMatch) return originMatch[1] + value;
                var cleanBase = rootBase.split("#")[0].split("?")[0];
                if (cleanBase.charAt(cleanBase.length - 1) !== "/") cleanBase = cleanBase.substring(0, cleanBase.lastIndexOf("/") + 1);
                return cleanBase + value;
              }
              globalThis.absUrl = globalThis.absUrl || smflixAbsUrl;
              globalThis.getAbsoluteUrl = globalThis.getAbsoluteUrl || smflixAbsUrl;
              globalThis.urljoin = globalThis.urljoin || smflixAbsUrl;
              if (typeof globalThis.Headers === "undefined") {
                globalThis.Headers = function (initial) {
                  var values = {};
                  if (initial && typeof initial.forEach === "function") initial.forEach(function (v, k) { values[k] = String(v); });
                  else if (Array.isArray(initial)) initial.forEach(function (pair) { if (pair && pair.length > 1) values[pair[0]] = String(pair[1]); });
                  else if (initial && typeof initial === "object") Object.keys(initial).forEach(function (k) { values[k] = String(initial[k]); });
                  this.get = function (name) {
                    var wanted = String(name).toLowerCase();
                    var key = Object.keys(values).find(function (k) { return k.toLowerCase() === wanted; });
                    return key == null ? null : values[key];
                  };
                  this.has = function (name) { return this.get(name) !== null; };
                  this.set = function (name, value) { values[String(name)] = String(value); };
                  this.append = function (name, value) { var old = this.get(name); this.set(name, old ? old + ", " + value : value); };
                  this.delete = function (name) { var wanted = String(name).toLowerCase(); Object.keys(values).forEach(function (k) { if (k.toLowerCase() === wanted) delete values[k]; }); };
                  this.forEach = function (fn, self) { Object.keys(values).forEach(function (k) { fn.call(self, values[k], k, this); }, this); };
                  this.entries = function () { return Object.keys(values).map(function (k) { return [k, values[k]]; }); };
                  this.keys = function () { return Object.keys(values); };
                  this.values = function () { return Object.keys(values).map(function (k) { return values[k]; }); };
                };
              }
              if (typeof globalThis.Response === "undefined") {
                globalThis.Response = function (body, init) {
                  init = init || {};
                  var headers = new globalThis.Headers(init.headers || {});
                  var status = Number(init.status || 200);
                  var bodyText = body == null ? "" : String(body);
                  this.ok = status >= 200 && status < 300;
                  this.status = status;
                  this.statusText = init.statusText || "";
                  this.headers = headers;
                  this.url = "";
                  this.redirected = false;
                  this.type = "default";
                  this.bodyUsed = false;
                  this.text = function () { this.bodyUsed = true; return Promise.resolve(bodyText); };
                  this.json = function () { this.bodyUsed = true; try { return Promise.resolve(JSON.parse(bodyText)); } catch (e) { return Promise.reject(e); } };
                  this.arrayBuffer = function () { this.bodyUsed = true; return Promise.resolve(bodyText); };
                  this.blob = function () { this.bodyUsed = true; return Promise.resolve({ size: bodyText.length, type: headers.get("content-type") || "", text: function () { return Promise.resolve(bodyText); } }); };
                  this.bytes = function () { this.bodyUsed = true; return Promise.resolve(bodyText); };
                  this.clone = function () { return new globalThis.Response(bodyText, init); };
                };
              }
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
                  var requestBody = options.body == null ? "" : String(options.body);
                  var wireText;
                  var broker = globalThis.httpRequest;
                  if (typeof broker === "function") {
                    wireText = broker(String(url), method, requestBody, headersJson || "{}");
                  } else if (broker && typeof broker.httpRequest === "function") {
                    wireText = broker.httpRequest(String(url), method, requestBody, headersJson || "{}");
                  } else if (method === "GET" && typeof globalThis.httpGet === "function") {
                    // Compatibility path for runtimes exposing the legacy GET bridge only.
                    wireText = JSON.stringify({ status: 200, headers: {}, body: globalThis.httpGet(String(url), headersJson || "{}") });
                  } else if (method === "POST" && typeof globalThis.httpPost === "function") {
                    wireText = JSON.stringify({ status: 200, headers: {}, body: globalThis.httpPost(String(url), requestBody, headersJson || "{}") });
                  } else {
                    throw new Error("Addon HTTP broker bridge is unavailable (httpRequest/httpGet/httpPost)");
                  }
                  var wire = typeof wireText === "string" ? JSON.parse(wireText) : wireText;
                  if (!wire || typeof wire !== "object") throw new Error("Addon HTTP broker returned an invalid response");
                  var rawHeaders = wire.headers || {};
                  var headerBag = {
                    get: function (name) {
                      var wanted = String(name).toLowerCase();
                      var names = Object.keys(rawHeaders);
                      for (var i = 0; i < names.length; i++) if (names[i].toLowerCase() === wanted) return String(rawHeaders[names[i]]);
                      return null;
                    },
                    has: function (name) { return this.get(name) !== null; },
                    forEach: function (fn, self) {
                      var that = this;
                      Object.keys(rawHeaders).forEach(function (name) { fn.call(self, rawHeaders[name], name, that); });
                    },
                    entries: function () { return Object.keys(rawHeaders).map(function (name) { return [name, String(rawHeaders[name])]; }); },
                    keys: function () { return Object.keys(rawHeaders); },
                    values: function () { return Object.keys(rawHeaders).map(function (name) { return String(rawHeaders[name]); }); },
                    append: function (name, value) { rawHeaders[name] = headerBag.get(name) ? headerBag.get(name) + ", " + value : String(value); },
                    set: function (name, value) { rawHeaders[name] = String(value); },
                    delete: function (name) {
                      var wanted = String(name).toLowerCase();
                      Object.keys(rawHeaders).forEach(function (key) { if (key.toLowerCase() === wanted) delete rawHeaders[key]; });
                    }
                  };
                  function makeResponse(bodyText, status, headers, responseUrl) {
                    var used = false;
                    var response = {
                      ok: status >= 200 && status < 300,
                      status: status,
                      statusText: status === 200 ? "OK" : status === 201 ? "Created" : status === 204 ? "No Content" :
                        status === 301 ? "Moved Permanently" : status === 302 ? "Found" : status === 304 ? "Not Modified" :
                        status === 400 ? "Bad Request" : status === 401 ? "Unauthorized" : status === 403 ? "Forbidden" :
                        status === 404 ? "Not Found" : status === 429 ? "Too Many Requests" : status >= 500 ? "Server Error" : "",
                      headers: headers,
                      url: responseUrl || String(url),
                      redirected: false,
                      type: "basic",
                      bodyUsed: false,
                      body: null,
                      text: function () { used = true; response.bodyUsed = true; return Promise.resolve(String(bodyText)); },
                      json: function () {
                        used = true; response.bodyUsed = true;
                        try { return Promise.resolve(JSON.parse(String(bodyText))); } catch (error) { return Promise.reject(error); }
                      },
                      arrayBuffer: function () { used = true; response.bodyUsed = true; return Promise.resolve(String(bodyText)); },
                      blob: function () { used = true; response.bodyUsed = true; return Promise.resolve({ size: String(bodyText).length, type: headers.get("content-type") || "", text: function () { return Promise.resolve(String(bodyText)); } }); },
                      bytes: function () { used = true; response.bodyUsed = true; return Promise.resolve(String(bodyText)); },
                      formData: function () { used = true; response.bodyUsed = true; return Promise.reject(new Error("fetch Response.formData is not supported in this runtime")); },
                      clone: function () { return makeResponse(bodyText, status, headers, responseUrl); }
                    };
                    return response;
                  }
                  var response = makeResponse(wire.body, wire.status, headerBag, String(url));
                  return Promise.resolve(response);
                } catch (error) { return Promise.reject(error); }
              };
            })();
        """
        private val ALLOWED_METHODS = setOf("getCatalog", "search", "getStreams")
        private const val MAX_ARGUMENT_BYTES = 32 * 1024
        private const val MAX_ERROR_LENGTH = 4096
        private const val MAX_TIMER_DELAY_MS = 5_000L
        private const val HTTP_LOG_TAG = "SMflixAddonHTTP"
        private const val MAX_PENDING_JOBS = 1024
        private const val ASYNC_PENDING_MARKER = "__SMFLIX_ASYNC_PENDING__"
    }
}

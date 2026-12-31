package com.smflix.android.addons

import com.smflix.android.UniversalProviderEngine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Runs installed addons in a fresh OS-isolated QuickJS process. The trusted app process
 * reads provider.js and brokers bounded HTTPS GET requests; the isolated process never
 * receives a filesystem path or INTERNET permission.
 */
class JsAddonRunner(
    context: Context,
    private val addon: AddonEntity
) {
    private val appContext = context.applicationContext
    private val httpBroker = AddonHttpBroker()

    suspend fun getCatalog(catalogId: String, page: Int): AddonCatalogResponse =
        withContext(Dispatchers.IO) {
            require(catalogId.isNotBlank()) { "Catalog id is required" }
            require(page >= 1) { "Page number must be at least 1" }
            val args = JSONArray().put(catalogId).put(page)
            parseCatalogResponse(execute("getCatalog", args.toString()), catalogId)
        }

    suspend fun search(query: String, page: Int): AddonCatalogResponse =
        withContext(Dispatchers.IO) {
            require(page >= 1) { "Page number must be at least 1" }
            val args = JSONArray().put(query).put(page)
            parseCatalogResponse(execute("search", args.toString()), "search")
        }

    suspend fun getStreams(id: String, type: String): AddonStreamResponse =
        getStreams(id, type, AddonPlaybackContext(title = id, year = "", type = type))

    suspend fun getStreams(id: String, type: String, context: AddonPlaybackContext): AddonStreamResponse =
        withContext(Dispatchers.IO) {
            require(id.isNotBlank()) { "Content id is required" }
            require(type.isNotBlank()) { "Content type is required" }
            val playbackContext = context.copy(type = type, season = if (type.equals("series", true)) context.season ?: 1 else context.season, episode = if (type.equals("series", true)) context.episode ?: 1 else context.episode)
            UniversalProviderEngine.recordPlaybackDiagnostic(
                "QuickJS:" + addon.id, "INFO",
                "getStreams START type=" + type + " title=" + playbackContext.title + " year=" + playbackContext.year +
                    " season=" + playbackContext.season + " episode=" + playbackContext.episode
            )
            val contextJson = JSONObject()
                .put("title", playbackContext.title)
                .put("year", playbackContext.year)
                .put("type", playbackContext.type)
                .put("season", playbackContext.season ?: JSONObject.NULL)
                .put("episode", playbackContext.episode ?: JSONObject.NULL)
            val args = JSONArray().put(id).put(type).put(contextJson)
            UniversalProviderEngine.recordPlaybackDiagnostic("QuickJS:" + addon.id, "INFO", "getVideoSources input shape indexes=[0:String,1:String,2:PlaybackContext] values=[REDACTED]")
            try {
                val raw = execute("getStreams", args.toString())
                val rawValue = JSONTokenerCompat.parse(raw)
                val rawArray = when (rawValue) { is JSONArray -> rawValue; is JSONObject -> rawValue.optJSONArray("streams") ?: rawValue.optJSONArray("sources") ?: rawValue.optJSONArray("results"); else -> null }
                val rawKeys = if (rawValue is JSONObject) rawValue.keys().asSequence().toList().sorted() else emptyList()
                val first = rawArray?.optJSONObject(0)
                val firstKeys = first?.keys()?.asSequence()?.toList()?.sorted().orEmpty()
                val headerNames = first?.optJSONObject("headers")?.keys()?.asSequence()?.toList()?.sorted().orEmpty()
                UniversalProviderEngine.recordPlaybackDiagnostic("QuickJS:" + addon.id, "INFO", "getVideoSources raw shape type=" + rawValue.javaClass.simpleName + " keys=" + rawKeys + " count=" + (rawArray?.length() ?: -1) + " firstItemKeys=" + firstKeys + " headerNames=" + headerNames)
                val response = parseStreamResponse(raw)
                UniversalProviderEngine.recordPlaybackDiagnostic(
                    "QuickJS:" + addon.id, "SUCCESS", "getStreams RESULT streamCount=" + response.streams.size
                )
                response
            } catch (failure: Exception) {
                UniversalProviderEngine.recordPlaybackDiagnostic(
                    "QuickJS:" + addon.id, "ERROR",
                    "getStreams EXCEPTION " + failure.javaClass.simpleName + ": " + failure.message
                )
                throw failure
            }
        }

    private fun execute(method: String, argumentsJson: String): String {
        check(addon.isEnabled) { "Addon is disabled" }
        val script = readCachedScript()
        val requestId = REQUEST_IDS.incrementAndGet()
        val callbackThread = HandlerThread("SMflix-Addon-Host-IPC").apply { start() }
        val resultLatch = CountDownLatch(1)
        val connectedLatch = CountDownLatch(1)
        val result = AtomicReference<String?>()
        val failure = AtomicReference<String?>()

        val hostMessenger = Messenger(Handler(callbackThread.looper) { message ->
            when (message.what) {
                AddonRunnerIpc.MSG_HTTP_REQUEST, AddonRunnerIpc.MSG_HTTP_GET -> {
                    val requestData = message.data ?: Bundle()
                    val responseData = Bundle().apply {
                        putLong(
                            AddonRunnerIpc.KEY_REQUEST_ID,
                            requestData.getLong(AddonRunnerIpc.KEY_REQUEST_ID)
                        )
                        try {
                            val url = requestData.getString(AddonRunnerIpc.KEY_URL).orEmpty()
                            val headers = requestData.getString(AddonRunnerIpc.KEY_HEADERS_JSON).orEmpty()
                            val brokerResponse = when (requestData.getString(AddonRunnerIpc.KEY_METHOD).orEmpty()) {
                                "POST" -> httpBroker.httpPostResponse(url, requestData.getString(AddonRunnerIpc.KEY_BODY).orEmpty(), headers)
                                "GET", "" -> httpBroker.httpGetResponse(url, headers)
                                else -> throw IOException("Unsupported addon HTTP method")
                            }
                            putString(AddonRunnerIpc.KEY_BODY, brokerResponse.body)
                            putInt(AddonRunnerIpc.KEY_STATUS_CODE, brokerResponse.statusCode)
                            putString(AddonRunnerIpc.KEY_RESPONSE_HEADERS_JSON, brokerResponse.headersJson)
                        } catch (error: Exception) {
                            putString(
                                AddonRunnerIpc.KEY_ERROR,
                                error.message?.take(MAX_ERROR_LENGTH) ?: "HTTP request rejected"
                            )
                        }
                    }
                    val replyTo = message.replyTo
                    val responseError = responseData.getString(AddonRunnerIpc.KEY_ERROR)
                    val responseBody = responseData.getString(AddonRunnerIpc.KEY_BODY)
                    if (responseError != null) {
                        val response = Message.obtain(null, AddonRunnerIpc.MSG_HTTP_RESULT).apply {
                            data = Bundle(responseData).apply {
                                putBoolean(AddonRunnerIpc.KEY_FINAL, true)
                            }
                        }
                        runCatching { replyTo?.send(response) }
                    } else {
                        val chunks = (responseBody ?: "").chunked(AddonRunnerIpc.HTTP_IPC_CHUNK_CHARS)
                        val safeChunks = chunks.ifEmpty { listOf("") }
                        var sendFailed = false
                        safeChunks.forEachIndexed { index, chunk ->
                            if (!sendFailed) {
                                val response = Message.obtain(null, AddonRunnerIpc.MSG_HTTP_RESULT).apply {
                                    data = Bundle().apply {
                                        putLong(
                                            AddonRunnerIpc.KEY_REQUEST_ID,
                                            responseData.getLong(AddonRunnerIpc.KEY_REQUEST_ID)
                                        )
                                        putString(AddonRunnerIpc.KEY_BODY, chunk)
                                        putInt(AddonRunnerIpc.KEY_STATUS_CODE, responseData.getInt(AddonRunnerIpc.KEY_STATUS_CODE, 200))
                                        putString(AddonRunnerIpc.KEY_RESPONSE_HEADERS_JSON, responseData.getString(AddonRunnerIpc.KEY_RESPONSE_HEADERS_JSON) ?: "{}")
                                        putBoolean(AddonRunnerIpc.KEY_FINAL, index == safeChunks.lastIndex)
                                    }
                                }
                                runCatching { replyTo?.send(response) }
                                    .onFailure { sendFailed = true }
                            }
                        }
                    }
                    true
                }
                AddonRunnerIpc.MSG_HTTP_DIAGNOSTIC -> {
                    val diagnosticData = message.data ?: Bundle()
                    UniversalProviderEngine.recordAddonHttpDiagnostic(
                        diagnosticData.getString(AddonRunnerIpc.KEY_DIAGNOSTIC_HTTP_METHOD).orEmpty(),
                        diagnosticData.getInt(AddonRunnerIpc.KEY_DIAGNOSTIC_HTTP_STATUS, 0),
                        diagnosticData.getString(AddonRunnerIpc.KEY_DIAGNOSTIC_CONTENT_TYPE).orEmpty(),
                        diagnosticData.getInt(AddonRunnerIpc.KEY_DIAGNOSTIC_BODY_BYTES, 0),
                        diagnosticData.getString(AddonRunnerIpc.KEY_DIAGNOSTIC_HTTP_NOTE).orEmpty()
                    )
                    true
                }
                AddonRunnerIpc.MSG_EXECUTE_RESULT -> {
                    val responseData = message.data ?: Bundle()
                    if (responseData.getLong(AddonRunnerIpc.KEY_REQUEST_ID) == requestId) {
                        if (responseData.getBoolean(AddonRunnerIpc.KEY_OK)) {
                            result.set(responseData.getString(AddonRunnerIpc.KEY_BODY))
                        } else {
                            failure.set(
                                responseData.getString(AddonRunnerIpc.KEY_ERROR)
                                    ?: "Addon execution failed"
                            )
                        }
                        resultLatch.countDown()
                    }
                    true
                }
                else -> false
            }
        })

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder == null) {
                    failure.set("Isolated addon service returned no Binder")
                    connectedLatch.countDown()
                    resultLatch.countDown()
                    return
                }
                try {
                    val remote = Messenger(binder)
                    val request = Message.obtain(null, AddonRunnerIpc.MSG_EXECUTE).apply {
                        replyTo = hostMessenger
                        data = Bundle().apply {
                            putLong(AddonRunnerIpc.KEY_REQUEST_ID, requestId)
                            putString(AddonRunnerIpc.KEY_SCRIPT, script)
                            putString(AddonRunnerIpc.KEY_METHOD, method)
                            putString(AddonRunnerIpc.KEY_ARGUMENTS_JSON, argumentsJson)
                        }
                    }
                    remote.send(request)
                } catch (error: RemoteException) {
                    failure.set(error.message ?: "Unable to start isolated addon execution")
                    resultLatch.countDown()
                } finally {
                    connectedLatch.countDown()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                failure.compareAndSet(null, "Isolated addon process disconnected")
                connectedLatch.countDown()
                resultLatch.countDown()
            }

            override fun onBindingDied(name: ComponentName?) {
                failure.compareAndSet(null, "Isolated addon process binding died")
                connectedLatch.countDown()
                resultLatch.countDown()
            }

            override fun onNullBinding(name: ComponentName?) {
                failure.compareAndSet(null, "Isolated addon service returned a null binding")
                connectedLatch.countDown()
                resultLatch.countDown()
            }
        }

        var bound = false
        try {
            bound = appContext.bindService(
                Intent(appContext, IsolatedQuickJsAddonService::class.java),
                connection,
                Context.BIND_AUTO_CREATE
            )
            check(bound) { "Unable to bind isolated addon service" }
            if (!connectedLatch.await(AddonRunnerIpc.CONNECTION_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                throw IOException("Timed out connecting to isolated addon process")
            }
            failure.get()?.let { throw IOException(it) }

            val completed = resultLatch.await(
                AddonRunnerIpc.EXECUTION_TIMEOUT_MS + AddonRunnerIpc.HOST_RESULT_GRACE_MS,
                TimeUnit.MILLISECONDS
            )
            if (!completed) {
                throw IOException("Addon execution exceeded the hard timeout; isolated process will be terminated")
            }
            failure.get()?.let { throw IOException(it) }
            return result.get() ?: throw IOException("Isolated addon process returned an empty result")
        } finally {
            if (bound) {
                runCatching { appContext.unbindService(connection) }
            }
            callbackThread.quitSafely()
        }
    }

    private fun readCachedScript(): String {
        require(ADDON_ID_PATTERN.matches(addon.id)) { "Invalid addon id" }
        val root = File(appContext.filesDir, ADDON_DIRECTORY).canonicalFile
        val expected = File(File(root, addon.id), PROVIDER_FILE_NAME).canonicalFile
        val actual = File(addon.localScriptPath).canonicalFile
        require(actual == expected && actual.toPath().startsWith(root.toPath())) {
            "Addon script path is outside its expected private cache location"
        }
        if (!actual.isFile) throw IOException("Cached provider.js is missing")
        val bytes = actual.readBytes()
        require(bytes.isNotEmpty()) { "Cached provider.js is empty" }
        require(bytes.size <= AddonRunnerIpc.MAX_SCRIPT_BYTES) {
            "Cached provider.js exceeds the isolated execution size limit"
        }
        return bytes.toString(Charsets.UTF_8)
    }

    private fun parseCatalogResponse(raw: String, fallbackCatalogId: String): AddonCatalogResponse {
        val value = JSONTokenerCompat.parse(raw)
        val root: JSONObject
        val items: JSONArray
        if (value is JSONArray) {
            val matchingCatalog = if (fallbackCatalogId != "search") {
                (0 until value.length())
                    .mapNotNull { value.optJSONObject(it) }
                    .firstOrNull { it.optString("catalogId") == fallbackCatalogId }
            } else null
            if (matchingCatalog != null) {
                root = matchingCatalog
                items = root.optJSONArray("items") ?: JSONArray()
            } else {
                root = JSONObject().put("catalogId", fallbackCatalogId)
                items = value
            }
        } else {
            root = value as? JSONObject
                ?: throw IOException("Addon catalog result must be a JSON object or array")
            items = root.optJSONArray("items")
                ?: throw IOException("Addon catalog result is missing its items array")
        }

        val catalogId = root.optString("catalogId").takeIf { it.isNotBlank() && it != "null" }
            ?: fallbackCatalogId
        val parsedItems = List(items.length()) { index -> parseCatalogItem(items.getJSONObject(index)) }
        return AddonCatalogResponse(
            catalogId = catalogId,
            items = parsedItems,
            hasMore = root.optBoolean("hasMore", false),
            nextPage = root.optString("nextPage").takeUnless { it.isBlank() || it == "null" }
        )
    }

    private fun parseCatalogItem(item: JSONObject): AddonCatalogItem {
        val genresJson = item.optJSONArray("genres") ?: JSONArray()
        return AddonCatalogItem(
            id = item.requiredString("id"),
            type = item.requiredString("type"),
            title = item.requiredString("title"),
            poster = item.optionalString("poster"),
            description = item.optionalString("description"),
            releaseYear = if (item.has("releaseYear") && !item.isNull("releaseYear")) {
                item.optInt("releaseYear")
            } else null,
            genres = List(genresJson.length()) { index -> genresJson.getString(index) },
            rating = item.optionalString("rating")
        )
    }

    private fun parseStreamResponse(raw: String): AddonStreamResponse {
        val value = JSONTokenerCompat.parse(raw)
        val streams = when (value) {
            is JSONArray -> value
            is JSONObject -> value.optJSONArray("streams")
                ?: throw IOException("Addon stream result is missing its streams array")
            else -> throw IOException("Addon stream result must be a JSON object or array")
        }
        val parsed = List(streams.length()) { index ->
            val stream = streams.getJSONObject(index)
            val headers = LinkedHashMap<String, String>()
            // Preserve explicit stream headers and Stremio proxy request headers.
            listOf(
                stream.optJSONObject("headers"),
                stream.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")
            ).filterNotNull().forEach { headersJson ->
                val keys = headersJson.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    headers[key] = headersJson.get(key).toString()
                }
            }
            AddonStream(
                url = stream.requiredString("url"),
                quality = stream.optionalString("quality"),
                title = stream.optionalString("title") ?: stream.optionalString("name"),
                headers = headers,
                type = stream.optionalString("type") ?: stream.optionalString("mimeType"),
                container = stream.optionalString("container"),
                kind = stream.optionalString("kind")
            )
        }
        return AddonStreamResponse(streams = parsed)
    }

    private fun JSONObject.requiredString(key: String): String {
        val value = optString(key).trim()
        require(value.isNotEmpty() && value != "null") { "Addon result field '$key' is required" }
        return value
    }

    private fun JSONObject.optionalString(key: String): String? =
        optString(key).takeUnless { it.isBlank() || it == "null" }

    companion object {
        private const val ADDON_DIRECTORY = "smflix_addons"
        private const val PROVIDER_FILE_NAME = "provider.js"
        private const val MAX_ERROR_LENGTH = 512
        private val REQUEST_IDS = AtomicLong(1L)
        private val ADDON_ID_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
    }
}

private object JSONTokenerCompat {
    fun parse(raw: String): Any {
        val value = org.json.JSONTokener(raw).nextValue()
        require(value is JSONObject || value is JSONArray) { "Addon returned invalid JSON" }
        return value
    }
}

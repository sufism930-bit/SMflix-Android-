package com.smflix.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.concurrent.ConcurrentHashMap

/**
 * Declarative REST provider runtime. No remote code is evaluated.
 * Config metadata is stored in preferences; API secrets are encrypted with Android Keystore.
 */
object ExtensionRestRuntime {
    data class Config(
        val id: String,
        val name: String,
        val baseUrl: String,
        val healthPath: String = "",
        val catalogPath: String = "",
        val searchPath: String = "",
        val metaPath: String = "",
        val streamsPath: String = "",
        val authMode: String = "NONE", // NONE, BEARER, API_KEY_QUERY, API_KEY_HEADER
        val authName: String = "Authorization",
        val itemsPath: String = "items",
        val idField: String = "id",
        val titleField: String = "title",
        val posterField: String = "poster",
        val typeField: String = "type",
        val yearField: String = "year",
        val ratingField: String = "rating",
        val genreField: String = "genre",
        val streamUrlField: String = "url",
        val streamNameField: String = "name",
        val qualityField: String = "quality",
        val headersJson: String = "{}",
        val enabled: Boolean = true
    )

    private const val PREFS = "smflix_rest_providers"
    private const val KEY_ALIAS = "smflix_rest_provider_secret_v1"
    private const val MAX_BYTES = 2 * 1024 * 1024
    private const val TIMEOUT = 8000
    private val consecutiveFailures = ConcurrentHashMap<String,Int>()

    fun save(context: Context, config: Config, secret: String, profile: String = "Main Profile") {
        require(config.id.isNotBlank()) { "Provider ID is required" }
        val parsed=URL(config.baseUrl)
        require(parsed.protocol.equals("https",true)||parsed.protocol.equals("http",true)) { "Only HTTP(S) base URLs are supported" }
        require(parsed.userInfo==null&&parsed.host.isNotBlank()) { "Invalid REST base URL" }
        require(parsed.query.isNullOrBlank()) { "Keep query parameters in endpoint paths, not the base URL" }
        val customHeaders=runCatching { JSONObject(config.headersJson) }.getOrElse { throw IllegalArgumentException("Custom headers must be a valid JSON object") }
        customHeaders.keys().forEach { header ->
            require(!header.lowercase().matches(Regex(".*(authorization|cookie|api[_-]?key|token|secret|password).*"))) {
                "Sensitive headers must use the encrypted authentication field, not Custom headers JSON"
            }
        }
        listOf(config.healthPath,config.catalogPath,config.searchPath,config.metaPath,config.streamsPath).forEach { endpoint ->
            val query=endpoint.substringAfter("?", "")
            require(query.split("&").none { it.substringBefore("=").lowercase().matches(Regex(".*(api[_-]?key|token|auth|secret|password).*")) }) {
                "Do not place credentials in endpoint paths; use the encrypted authentication field"
            }
        }
        val prefs = preferences(context, profile)
        val list = JSONArray(prefs.getString("configs", "[]"))
        val next = JSONArray()
        for (i in 0 until list.length()) {
            val old = list.optJSONObject(i) ?: continue
            if (old.optString("id") != config.id) next.put(old)
        }
        next.put(toJson(config))
        prefs.edit().putString("configs", next.toString()).apply()
        if (secret.isNotBlank()) saveSecret(context, config.id, secret, profile)
    }

    fun configs(context: Context, profile: String = "Main Profile"): List<Config> = runCatching {
        val a = JSONArray(preferences(context, profile).getString("configs", "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::fromJson) }
    }.getOrDefault(emptyList())

    /** Exports configuration only; secrets are intentionally excluded. */
    fun exportConfigs(context: Context, profile: String = "Main Profile"): JSONArray = JSONArray().apply {
        configs(context, profile).forEach { config ->
            val safe=toJson(config)
            val headers=runCatching{JSONObject(config.headersJson)}.getOrDefault(JSONObject("{}"))
            val sanitized=JSONObject("{}")
            headers.keys().forEach { key ->
                if(!key.lowercase().matches(Regex(".*(authorization|cookie|api[_-]?key|token|secret|password).*"))) sanitized.put(key,headers.optString(key))
            }
            safe.put("headersJson",sanitized.toString())
            put(safe)
        }
    }

    /** Restores non-secret configuration while preserving any locally stored secrets. */
    fun importConfigs(context: Context, array: JSONArray, profile: String = "Main Profile") {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            runCatching { save(context, fromJson(item), "", profile) }
        }
    }

    fun remove(context: Context, id: String, profile: String = "Main Profile") {
        val prefs = preferences(context, profile)
        val old = JSONArray(prefs.getString("configs", "[]"))
        val next = JSONArray()
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("id") != id) next.put(item)
        }
        prefs.edit().putString("configs", next.toString()).remove("secret_$id").apply()
    }

    fun test(context: Context, config: Config, profile: String = "Main Profile"): String {
        val path = config.healthPath.ifBlank { config.catalogPath }
        require(path.isNotBlank()) { "Set a health or catalog endpoint before testing" }
        val json = request(context, config, path, emptyMap(), profile)
        val count = rows(json, config.itemsPath).length()
        return "Connected • HTTP 2xx • $count sample item(s)"
    }

    fun getCatalog(context: Context, config: Config, query: String = "", profile: String = "Main Profile"): List<UniversalProviderEngine.NormalizedItem> {
        val path = if (query.isBlank()) config.catalogPath else config.searchPath.ifBlank { config.catalogPath }
        require(path.isNotBlank()) { "Catalog/search endpoint is not configured" }
        val json = request(context, config, path, if (query.isBlank()) emptyMap() else mapOf("q" to query), profile)
        return mapItems(rows(json, config.itemsPath), config)
    }

    fun search(context: Context, config: Config, query: String, profile: String = "Main Profile"): List<UniversalProviderEngine.NormalizedItem> =
        getCatalog(context, config, query, profile)

    fun getMeta(context: Context, config: Config, id: String, profile: String = "Main Profile"): UniversalProviderEngine.NormalizedItem? {
        require(config.metaPath.isNotBlank()) { "Metadata endpoint is not configured" }
        val json = request(context, config, config.metaPath, mapOf("id" to id), profile)
        val direct = valueAt(json, config.itemsPath)
        val item = when (direct) {
            is JSONObject -> direct
            is JSONArray -> direct.optJSONObject(0)
            else -> json.optJSONObject("meta") ?: json.optJSONObject("data") ?: json
        }
        return item?.let { mapItem(it, config) }
    }

    fun getStreams(context: Context, config: Config, id: String, profile: String = "Main Profile"): List<UniversalProviderEngine.NormalizedStream> {
        require(config.streamsPath.isNotBlank()) { "Streams endpoint is not configured" }
        val json = request(context, config, config.streamsPath, mapOf("id" to id), profile)
        val array = rows(json, config.itemsPath)
        return (0 until array.length()).mapNotNull { index ->
            val obj = array.optJSONObject(index) ?: return@mapNotNull null
            val url = textAt(obj, config.streamUrlField)
            if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return@mapNotNull null
            if (url.equals("kotlin.Unit", true) || runCatching { UniversalProviderEngine.validateRemoteUrl(url) }.isFailure) return@mapNotNull null
            val headers = runCatching { JSONObject(config.headersJson) }.getOrNull()
            val map = mutableMapOf<String, String>()
            headers?.keys()?.forEach { map[it] = headers.optString(it) }
            obj.optJSONObject("headers")?.let { sourceHeaders -> sourceHeaders.keys().forEach { map[it] = sourceHeaders.optString(it) } }
            val subtitlesArray=obj.optJSONArray("subtitles")?:JSONArray()
            val subtitles=(0 until subtitlesArray.length()).mapNotNull { subIndex ->
                val sub=subtitlesArray.optJSONObject(subIndex)?:return@mapNotNull null
                val subUrl=sub.optString("url")
                if(subUrl.isBlank()||runCatching{UniversalProviderEngine.validateRemoteUrl(subUrl)}.isFailure) null
                else com.smflix.android.domain.addons.AddonSubtitle(sub.optString("id").ifBlank{null},subUrl,
                    sub.optString("lang").ifBlank{null},sub.optString("label").ifBlank{null})
            }
            UniversalProviderEngine.NormalizedStream(
                textAt(obj, config.streamNameField).ifBlank { config.name },
                textAt(obj, config.titleField).ifBlank { config.name },
                url,
                textAt(obj, config.qualityField).ifBlank { null },
                when {
                    url.substringBefore('?').endsWith(".mpd", true) -> "DASH"
                    url.substringBefore('?').endsWith(".m3u8", true) -> "HLS"
                    else -> "HTTP"
                },
                map,subtitles
            )
        }
    }

    private fun mapItems(array: JSONArray, config: Config) =
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let { obj -> mapItem(obj, config) } }

    private fun mapItem(obj: JSONObject, c: Config): UniversalProviderEngine.NormalizedItem? {
        val title = textAt(obj, c.titleField)
        if (title.isBlank()) return null
        val genres = when (val value = valueAt(obj, c.genreField)) {
            is JSONArray -> (0 until value.length()).map { value.optString(it) }
            is String -> value.split(",").map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }
        return UniversalProviderEngine.NormalizedItem(
            textAt(obj, c.idField).ifBlank { title }, title,
            textAt(obj, c.posterField).ifBlank { null },
            textAt(obj, c.typeField).ifBlank { null },
            textAt(obj, c.yearField).take(4).toIntOrNull(),
            textAt(obj, c.ratingField).toDoubleOrNull(), genres
        )
    }

    private fun request(context: Context, config: Config, path: String, query: Map<String, String>, profile: String): JSONObject {
        check(config.enabled) { "REST provider is disabled" }
        check(!ExtensionEngine.state().safeMode) { "Safe Mode is enabled" }
        val secret = readSecret(context, config.id, profile).orEmpty()
        val base = config.baseUrl.trimEnd('/') + "/" + path.trimStart('/')
        val params = query.toMutableMap()
        val headers = mutableMapOf("Accept" to "application/json", "User-Agent" to "SMflix-REST-Provider/1.0")
        runCatching { JSONObject(config.headersJson) }.getOrNull()?.let { obj ->
            obj.keys().forEach { headers[it] = obj.optString(it) }
        }
        when (config.authMode) {
            "BEARER" -> if (secret.isNotBlank()) headers["Authorization"] = "Bearer $secret"
            "API_KEY_HEADER" -> if (secret.isNotBlank()) headers[config.authName.ifBlank { "X-API-Key" }] = secret
            "API_KEY_QUERY" -> if (secret.isNotBlank()) params[config.authName.ifBlank { "api_key" }] = secret
        }
        val separator=if(base.contains("?")) "&" else "?"
        val full = base + if (params.isEmpty()) "" else params.entries.joinToString("&", separator) {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        val scopeKey=profile+"::"+config.id
        val started=System.nanoTime()
        return try {
            val result=fetch(full, headers).let { body ->
                if (body.trimStart().startsWith("[")) JSONObject("{}").put("items", JSONArray(body)) else JSONObject(body)
            }
            consecutiveFailures[scopeKey]=0
            UniversalProviderEngine.record("rest:"+config.id,true,(System.nanoTime()-started)/1_000_000)
            result
        } catch(error:Exception) {
            val count=(consecutiveFailures[scopeKey]?:0)+1
            consecutiveFailures[scopeKey]=count
            UniversalProviderEngine.record("rest:"+config.id,false,null,error.message?:"REST request failed")
            if(count>=5) {
                runCatching { save(context,config.copy(enabled=false),"",profile) }
            }
            throw error
        }
    }

    private fun fetch(address: String, headers: Map<String, String>): String {
        var current = address
        repeat(4) { hop ->
            val parsed = URL(current)
            require(parsed.protocol == "https" || parsed.protocol == "http") { "Only HTTP(S) endpoints are allowed" }
            require(parsed.userInfo == null && parsed.host.isNotBlank()) { "Invalid endpoint URL" }
            val host = parsed.host.lowercase()
            require(host !in setOf("localhost", "localhost.localdomain")) { "Local host blocked" }
            val ips = InetAddress.getAllByName(parsed.host)
            require(ips.isNotEmpty() && ips.all { !it.isAnyLocalAddress && !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isSiteLocalAddress && !it.isMulticastAddress }) {
                "Private network endpoint blocked"
            }
            val connection = parsed.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = TIMEOUT
                connection.readTimeout = TIMEOUT
                headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                val code = connection.responseCode
                if (code in 300..399) {
                    require(hop < 3) { "Too many redirects" }
                    val redirect = URL(parsed, connection.getHeaderField("Location") ?: error("Redirect has no Location"))
                    require(redirect.host.equals(parsed.host,true)) { "Cross-host redirects are blocked for credential safety" }
                    current = redirect.toString()
                    return@repeat
                }
                require(code in 200..299) { "HTTP $code" }
                val input = connection.inputStream
                return input.bufferedReader().use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(4096)
                    var total = 0
                    while (true) {
                        val size = reader.read(buffer)
                        if (size < 0) break
                        total += size
                        require(total <= MAX_BYTES) { "Response exceeds 2MB" }
                        out.append(buffer, 0, size)
                    }
                    out.toString()
                }
            } finally { connection.disconnect() }
        }
        error("Endpoint redirect did not resolve")
    }

    private fun rows(json: JSONObject, path: String): JSONArray = when (val value = valueAt(json, path)) {
        is JSONArray -> value
        is JSONObject -> JSONArray().put(value)
        else -> json.optJSONArray("items") ?: json.optJSONArray("results") ?: json.optJSONArray("data") ?: JSONArray()
    }

    private fun valueAt(root: JSONObject, path: String): Any? {
        if (path.isBlank()) return root
        var current: Any? = root
        for (part in path.split('.')) {
            current = when (val node = current) {
                is JSONObject -> node.opt(part)
                is JSONArray -> part.toIntOrNull()?.let { node.opt(it) }
                else -> return null
            }
        }
        return current
    }

    private fun textAt(obj: JSONObject, path: String): String = when (val value = valueAt(obj, path)) {
        null, JSONObject.NULL -> ""
        is String -> value
        is Number, is Boolean -> value.toString()
        else -> value.toString()
    }

    private fun toJson(c: Config) = JSONObject("{}").apply {
        put("id", c.id); put("name", c.name); put("baseUrl", c.baseUrl)
        put("healthPath", c.healthPath); put("catalogPath", c.catalogPath); put("searchPath", c.searchPath)
        put("metaPath", c.metaPath); put("streamsPath", c.streamsPath); put("authMode", c.authMode)
        put("authName", c.authName); put("itemsPath", c.itemsPath); put("idField", c.idField)
        put("titleField", c.titleField); put("posterField", c.posterField); put("typeField", c.typeField)
        put("yearField", c.yearField); put("ratingField", c.ratingField); put("genreField", c.genreField)
        put("streamUrlField", c.streamUrlField); put("streamNameField", c.streamNameField)
        put("qualityField", c.qualityField); put("headersJson", c.headersJson); put("enabled", c.enabled)
    }

    private fun fromJson(o: JSONObject) = Config(
        o.optString("id"), o.optString("name"), o.optString("baseUrl"), o.optString("healthPath"),
        o.optString("catalogPath"), o.optString("searchPath"), o.optString("metaPath"), o.optString("streamsPath"),
        o.optString("authMode", "NONE"), o.optString("authName", "Authorization"), o.optString("itemsPath", "items"),
        o.optString("idField", "id"), o.optString("titleField", "title"), o.optString("posterField", "poster"),
        o.optString("typeField", "type"), o.optString("yearField", "year"), o.optString("ratingField", "rating"),
        o.optString("genreField", "genre"), o.optString("streamUrlField", "url"), o.optString("streamNameField", "name"),
        o.optString("qualityField", "quality"), o.optString("headersJson", "{}"), o.optBoolean("enabled", true)
    )

    private fun preferences(context: Context, profile: String) =
        context.getSharedPreferences(
            if (profile == "Main Profile") PREFS else PREFS + "_" + profile.lowercase().replace(Regex("[^a-z0-9]+"), "_"),
            Context.MODE_PRIVATE
        )

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun saveSecret(context: Context, id: String, secret: String, profile: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val blob = cipher.iv + cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        preferences(context, profile).edit()
            .putString("secret_$id", Base64.encodeToString(blob, Base64.NO_WRAP)).apply()
    }

    private fun readSecret(context: Context, id: String, profile: String): String? {
        val encoded = preferences(context, profile).getString("secret_$id", null) ?: return null
        return runCatching {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
        }.getOrNull()
    }
}

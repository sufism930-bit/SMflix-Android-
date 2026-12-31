package com.smflix.android.addons

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.UUID
import com.smflix.android.ExtensionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Installs and manages client-side addons; provider JS remains isolated from this process. */
class AddonRepository(
    context: Context,
    private val dao: AddonDao = AddonDatabase.getInstance(context).addonDao(),
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val appContext = context.applicationContext
    private val addonRoot = File(appContext.filesDir, ADDON_DIRECTORY)

    fun observeInstalledAddons(): Flow<List<AddonEntity>> = dao.observeAll()
    suspend fun getInstalledAddons(): List<AddonEntity> = dao.getAll()

    suspend fun install(manifestUrl: String): AddonEntity = withContext(Dispatchers.IO) {
        val manifestHttpUrl = manifestUrl.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Manifest URL must be a valid HTTP(S) URL")
        require(manifestHttpUrl.scheme == "https" || manifestHttpUrl.scheme == "http") {
            "Manifest URL must use HTTP or HTTPS"
        }
        require(manifestHttpUrl.encodedPath.endsWith("/manifest.json", ignoreCase = true)) {
            "Manifest URL path must end with manifest.json"
        }
        val manifestJson = fetchText(manifestHttpUrl, MAX_MANIFEST_BYTES)
        val manifest = parseManifest(manifestJson, manifestHttpUrl.toString())
        validateAddonId(manifest.id)

        // Native Stremio manifests expose HTTP resources directly and must not require provider.js.
        val nativeManifest = manifest.resources.isNotEmpty() || manifest.resourceDefinitions.isNotEmpty() || manifest.catalogs.isNotEmpty()
        val providerScript = if (nativeManifest) "" else {
            val providerUrl = manifestHttpUrl.resolve("provider.js")
                ?: throw IllegalArgumentException("Unable to resolve sibling provider.js URL")
            fetchText(providerUrl, MAX_SCRIPT_BYTES).also {
                require(it.isNotBlank()) { "provider.js is empty" }
            }
        }

        val addonDirectory = File(addonRoot, manifest.id).canonicalFile
        val canonicalRoot = addonRoot.canonicalFile
        require(addonDirectory.toPath().startsWith(canonicalRoot.toPath())) {
            "Addon id resolves outside the addon cache directory"
        }
        if (!addonDirectory.exists() && !addonDirectory.mkdirs()) {
            throw IOException("Unable to create addon cache directory")
        }

        val scriptFile = File(addonDirectory, PROVIDER_FILE_NAME)
        val temporaryFile = File(addonDirectory, ".$PROVIDER_FILE_NAME.${UUID.randomUUID()}.tmp")
        val previous = dao.getById(manifest.id)
        val previousScriptBytes = if (scriptFile.isFile) scriptFile.readBytes() else null
        try {
            if (providerScript.isNotBlank()) {
                temporaryFile.writeText(providerScript, Charsets.UTF_8)
                try {
                    java.nio.file.Files.move(
                        temporaryFile.toPath(), scriptFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(
                        temporaryFile.toPath(), scriptFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                }
            } else {
                scriptFile.delete()
            }

            val installed = AddonEntity(
                id = manifest.id, name = manifest.name, version = manifest.version,
                manifestUrl = manifestHttpUrl.toString(),
                localScriptPath = if (providerScript.isBlank()) "" else scriptFile.absolutePath,
                types = manifest.types, logo = manifest.logo,
                installedAt = System.currentTimeMillis(), isEnabled = previous?.isEnabled ?: true
            )
            try {
                dao.upsert(installed)
            } catch (error: Throwable) {
                if (previousScriptBytes != null) scriptFile.writeBytes(previousScriptBytes) else scriptFile.delete()
                throw error
            }
            previous?.localScriptPath?.takeIf { it.isNotBlank() && it != installed.localScriptPath }?.let(::deleteCachedFileSafely)
            installed
        } finally {
            temporaryFile.delete()
        }
    }

    suspend fun installQuarantinedScript(provider: ExtensionEngine.Provider): AddonEntity =
        withContext(Dispatchers.IO) {
            require(provider.format == ExtensionEngine.Format.JS_QUARANTINED) {
                "Only quarantined JavaScript providers can use this installation path"
            }
            require(provider.enabled) { "JavaScript provider is not enabled by its repository permission" }
            val addonId = provider.id.takeIf { ADDON_ID_PATTERN.matches(it) }
                ?: "repo_" + Integer.toUnsignedString(provider.id.hashCode(), 16)
            val script = AddonHttpBroker().httpGet(provider.url, "{}")
            val bytes = script.toByteArray(Charsets.UTF_8)
            require(bytes.isNotEmpty()) { "Repository provider script is empty" }
            require(bytes.size <= 512 * 1024) { "Repository provider script exceeds the isolated runner size limit" }

            val directory = File(addonRoot, addonId).canonicalFile
            val canonicalRoot = addonRoot.canonicalFile
            require(directory.toPath().startsWith(canonicalRoot.toPath())) {
                "Repository addon id resolves outside the private cache directory"
            }
            if (!directory.exists() && !directory.mkdirs()) throw IOException("Unable to create repository addon cache directory")
            val scriptFile = File(directory, PROVIDER_FILE_NAME)
            val temporary = File(directory, ".$PROVIDER_FILE_NAME.${UUID.randomUUID()}.tmp")
            try {
                temporary.writeBytes(bytes)
                try {
                    java.nio.file.Files.move(
                        temporary.toPath(), scriptFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(
                        temporary.toPath(), scriptFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                }
            } finally { temporary.delete() }

            val metadata = provider.repoEntry ?: provider.manifest ?: JSONObject()
            val typesArray = metadata.optJSONArray("types") ?: metadata.optJSONArray("mediaTypes")
            val types = if (typesArray != null && typesArray.length() > 0) {
                List(typesArray.length()) { typesArray.optString(it) }.filter { it.isNotBlank() }
            } else listOf("movie", "series", "anime")
            val logo = metadata.optString("logo").takeUnless { it.isBlank() || it == "null" }
            val installed = AddonEntity(
                id = addonId, name = provider.name, version = provider.version,
                manifestUrl = provider.url, localScriptPath = scriptFile.absolutePath,
                types = types, logo = logo, installedAt = System.currentTimeMillis(), isEnabled = true
            )
            dao.upsert(installed)
            installed
        }

    /** Catalog declarations are fetched on demand, avoiding a Room schema migration. */
    suspend fun getCatalogDefinitions(addonId: String): List<AddonCatalogDefinition> =
        withContext(Dispatchers.IO) {
            validateAddonId(addonId)
            val installed = dao.getById(addonId) ?: throw IllegalArgumentException("Addon is not installed")
            val manifestUrl = installed.manifestUrl.toHttpUrlOrNull()
                ?: throw IllegalStateException("Installed addon manifest URL is invalid")
            parseManifest(fetchText(manifestUrl, MAX_MANIFEST_BYTES), manifestUrl.toString()).catalogs
        }

    /** Executes a declared Stremio catalog using its manifest resource/type and extra schema. */
    suspend fun getManifestCatalog(
        addonId:String, catalogId:String, page:Int=1, extra:Map<String,String> = emptyMap()
    ):List<AddonCatalogItem> = withContext(Dispatchers.IO) {
        require(page>=1) { "Page number must be at least 1" }
        val installed=dao.getById(addonId) ?: throw IllegalArgumentException("Addon is not installed")
        val url=installed.manifestUrl.toHttpUrlOrNull() ?: throw IllegalStateException("Installed manifest URL is invalid")
        val manifest=parseManifest(fetchText(url,MAX_MANIFEST_BYTES),url.toString())
        val catalog=manifest.catalogs.firstOrNull { it.id==catalogId }
            ?: throw IllegalArgumentException("Catalog is not declared by this addon")
        require(manifest.supportsResource("catalog",catalog.type,"")) { "Addon does not support catalog resources" }
        val allowed= catalog.extra.associateBy { it.name }
        val safeExtra=linkedMapOf<String,String>()
        for((key,value) in extra) {
            val property=allowed[key] ?: throw IllegalArgumentException("Undeclared catalog filter: $key")
            if(property.options.isNotEmpty()) require(value in property.options) { "Unsupported value for catalog filter: $key" }
            safeExtra[key]=value
        }
        val endpoint=ManifestAddonParser.catalogEndpoint(url.toString(),catalog.type,catalog.id,page,safeExtra)
        ManifestAddonParser.parseCatalogItems(JSONObject(ExtensionEngine.fetchText(endpoint,"application/json, text/plain, */*")))
    }

    /** Native manifest stream execution; series requests always carry a concrete S/E pair. */
    suspend fun getManifestStreams(
        addonId:String, type:String, id:String, season:Int?=null, episode:Int?=null
    ):List<AddonStream> = withContext(Dispatchers.IO) {
        require(id.isNotBlank()) { "Content id is required" }
        val installed=dao.getById(addonId) ?: throw IllegalArgumentException("Addon is not installed")
        val url=installed.manifestUrl.toHttpUrlOrNull() ?: throw IllegalStateException("Installed manifest URL is invalid")
        val manifest=parseManifest(fetchText(url,MAX_MANIFEST_BYTES),url.toString())
        require(manifest.supportsResource("stream",type,id)) { "Addon does not support stream resource for this content" }
        ManifestAddonParser.fetchStreams(
            url.toString(),type,id,
            if(type.equals("series",true)) season ?: 1 else season,
            if(type.equals("series",true)) episode ?: 1 else episode
        ).map { it.toAddonStream() }
    }

    suspend fun setEnabled(addonId: String, enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        validateAddonId(addonId)
        dao.setEnabled(addonId, enabled) > 0
    }

    suspend fun uninstall(addonId: String): Boolean = withContext(Dispatchers.IO) {
        validateAddonId(addonId)
        val installed = dao.getById(addonId) ?: return@withContext false
        val deleted = dao.deleteById(addonId) > 0
        if (deleted) deleteCachedFileSafely(installed.localScriptPath)
        deleted
    }

    private fun fetchText(url: HttpUrl, maxBytes: Long): String {
        val request = Request.Builder().url(url)
            .header("Accept", "application/json, text/javascript, */*").get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Addon request failed with HTTP ${response.code}: ${url.redact()}")
            val body = response.body ?: throw IOException("Addon response body is empty")
            if (body.contentLength() > maxBytes) throw IOException("Addon resource exceeds the allowed size limit")
            val bytes = body.byteStream().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw IOException("Addon resource exceeds the allowed size limit")
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        }
    }

    private fun parseManifest(json: String, manifestUrl: String? = null): AddonManifest =
        ManifestAddonParser.parseManifest(JSONObject(json), manifestUrl)

    private fun validateAddonId(addonId: String) {
        require(ADDON_ID_PATTERN.matches(addonId)) {
            "Addon id may contain only letters, digits, dot, underscore, and hyphen"
        }
    }

    private fun deleteCachedFileSafely(path: String) {
        val cachedFile = File(path).canonicalFile
        val canonicalRoot = addonRoot.canonicalFile
        if (cachedFile.toPath().startsWith(canonicalRoot.toPath())) {
            cachedFile.delete()
            cachedFile.parentFile?.takeIf { it.isDirectory }?.delete()
        }
    }

    companion object {
        private const val ADDON_DIRECTORY = "smflix_addons"
        private const val PROVIDER_FILE_NAME = "provider.js"
        private const val MAX_MANIFEST_BYTES = 1024L * 1024L
        private const val MAX_SCRIPT_BYTES = 2L * 1024L * 1024L
        private val ADDON_ID_PATTERN = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")

        private fun defaultHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(java.time.Duration.ofSeconds(15))
                .readTimeout(java.time.Duration.ofSeconds(30))
                .callTimeout(java.time.Duration.ofSeconds(45))
                .followRedirects(true)
                .followSslRedirects(false)
                .build()
    }
}

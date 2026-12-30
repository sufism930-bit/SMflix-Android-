package com.smflix.android.addons

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.UUID
import com.smflix.android.ExtensionEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Installs and manages client-side addons.
 *
 * Installation downloads manifest.json and the sibling provider.js, stores the script
 * inside the app-private files directory, then persists the installation in Room.
 * This class does not execute addon JavaScript.
 */
class AddonRepository(
    context: Context,
    private val dao: AddonDao = AddonDatabase.getInstance(context).addonDao(),
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    private val appContext = context.applicationContext
    private val addonRoot = File(appContext.filesDir, ADDON_DIRECTORY)

    fun observeInstalledAddons(): Flow<List<AddonEntity>> = dao.observeAll()

    suspend fun getInstalledAddons(): List<AddonEntity> = dao.getAll()

    /**
     * Downloads a manifest and its sibling provider.js, caches the script, and installs
     * the addon. The manifest URL must point to a manifest.json resource.
     */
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
        val manifest = parseManifest(manifestJson)
        validateAddonId(manifest.id)

        val providerUrl = manifestHttpUrl.resolve("provider.js")
            ?: throw IllegalArgumentException("Unable to resolve sibling provider.js URL")
        val providerScript = fetchText(providerUrl, MAX_SCRIPT_BYTES)
        require(providerScript.isNotBlank()) { "provider.js is empty" }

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
        try {
            temporaryFile.writeText(providerScript, Charsets.UTF_8)
            val previousScriptBytes = if (scriptFile.isFile) scriptFile.readBytes() else null
            try {
                try {
                    java.nio.file.Files.move(
                        temporaryFile.toPath(),
                        scriptFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(
                        temporaryFile.toPath(),
                        scriptFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                }
            } catch (error: Throwable) {
                throw IOException("Unable to move provider.js into the addon cache", error)
            }

            val previous = dao.getById(manifest.id)
            val installed = AddonEntity(
                id = manifest.id,
                name = manifest.name,
                version = manifest.version,
                manifestUrl = manifestHttpUrl.toString(),
                localScriptPath = scriptFile.absolutePath,
                types = manifest.types,
                logo = manifest.logo,
                installedAt = System.currentTimeMillis(),
                isEnabled = previous?.isEnabled ?: true
            )

            try {
                dao.upsert(installed)
            } catch (error: Throwable) {
                if (previousScriptBytes != null) {
                    scriptFile.writeBytes(previousScriptBytes)
                } else {
                    scriptFile.delete()
                }
                throw error
            }

            previous?.localScriptPath
                ?.takeIf { it != scriptFile.absolutePath }
                ?.let(::deleteCachedFileSafely)

            installed
        } finally {
            temporaryFile.delete()
        }
    }

    /**
     * Caches a repository JS provider for the isolated QuickJS runner.
     * The source is fetched only through AddonHttpBroker (HTTPS, public-DNS validation,
     * bounded redirects and response size); the script is never evaluated in this process.
     */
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
            if (!directory.exists() && !directory.mkdirs()) {
                throw IOException("Unable to create repository addon cache directory")
            }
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
            } finally {
                temporary.delete()
            }

            val metadata = provider.repoEntry ?: provider.manifest ?: JSONObject()
            val typesArray = metadata.optJSONArray("types") ?: metadata.optJSONArray("mediaTypes")
            val types = if (typesArray != null && typesArray.length() > 0) {
                List(typesArray.length()) { typesArray.optString(it) }.filter { it.isNotBlank() }
            } else listOf("movie", "series", "anime")
            val logo = metadata.optString("logo").takeUnless { it.isBlank() || it == "null" }
            val installed = AddonEntity(
                id = addonId,
                name = provider.name,
                version = provider.version,
                manifestUrl = provider.url,
                localScriptPath = scriptFile.absolutePath,
                types = types,
                logo = logo,
                installedAt = System.currentTimeMillis(),
                isEnabled = true
            )
            dao.upsert(installed)
            installed
        }

    /**
     * Reloads the installed addon's catalog declarations from its manifest.
     * Catalog metadata is fetched on demand rather than duplicated in the Room schema.
     */
    suspend fun getCatalogDefinitions(addonId: String): List<AddonCatalogDefinition> =
        withContext(Dispatchers.IO) {
            validateAddonId(addonId)
            val installed = dao.getById(addonId)
                ?: throw IllegalArgumentException("Addon is not installed")
            val manifestUrl = installed.manifestUrl.toHttpUrlOrNull()
                ?: throw IllegalStateException("Installed addon manifest URL is invalid")
            parseManifest(fetchText(manifestUrl, MAX_MANIFEST_BYTES)).catalogs
        }

    suspend fun setEnabled(addonId: String, enabled: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            validateAddonId(addonId)
            dao.setEnabled(addonId, enabled) > 0
        }

    /** Removes the Room record and its cached provider.js file. */
    suspend fun uninstall(addonId: String): Boolean = withContext(Dispatchers.IO) {
        validateAddonId(addonId)
        val installed = dao.getById(addonId) ?: return@withContext false
        val deleted = dao.deleteById(addonId) > 0
        if (deleted) deleteCachedFileSafely(installed.localScriptPath)
        deleted
    }

    private fun fetchText(url: HttpUrl, maxBytes: Long): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json, text/javascript, */*")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Addon request failed with HTTP ${response.code}: ${url.redact()}")
            }
            val body = response.body ?: throw IOException("Addon response body is empty")
            val declaredLength = body.contentLength()
            if (declaredLength > maxBytes) {
                throw IOException("Addon resource exceeds the allowed size limit")
            }
            val bytes = body.byteStream().use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) {
                        throw IOException("Addon resource exceeds the allowed size limit")
                    }
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        }
    }

    private fun parseManifest(json: String): AddonManifest {
        val root = JSONObject(json)
        val types = root.requiredStringArray("types")
        val catalogsJson = root.optJSONArray("catalogs") ?: JSONArray()
        val catalogs = List(catalogsJson.length()) { index ->
            val item = catalogsJson.getJSONObject(index)
            AddonCatalogDefinition(
                id = item.requiredString("id"),
                type = item.requiredString("type"),
                name = item.requiredString("name")
            )
        }

        return AddonManifest(
            id = root.requiredString("id"),
            name = root.requiredString("name"),
            version = root.requiredString("version"),
            types = types,
            logo = root.optString("logo").takeUnless { it.isBlank() || it == "null" },
            catalogs = catalogs
        )
    }

    private fun JSONObject.requiredString(key: String): String {
        val value = optString(key).trim()
        require(value.isNotEmpty() && value != "null") {
            "Manifest field '$key' is required"
        }
        return value
    }

    private fun JSONObject.requiredStringArray(key: String): List<String> {
        val array = optJSONArray(key)
            ?: throw IllegalArgumentException("Manifest field '$key' must be an array")
        val values = List(array.length()) { index -> array.getString(index).trim() }
        require(values.isNotEmpty() && values.all(String::isNotEmpty)) {
            "Manifest field '$key' must contain at least one non-empty value"
        }
        return values
    }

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

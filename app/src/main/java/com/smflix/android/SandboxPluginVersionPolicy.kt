package com.smflix.android

import android.content.Context
import java.security.MessageDigest

/** Last accepted publisher-signed version for a plugin identity. */
data class AcceptedSandboxPluginVersion(
    val version: String,
    val scriptSha256: String
)

/** Storage boundary keeps version policy independently testable. */
interface SandboxPluginVersionStore {
    fun read(pluginId: String): AcceptedSandboxPluginVersion?
    fun write(pluginId: String, accepted: AcceptedSandboxPluginVersion): Boolean
}

/**
 * Monotonic version gate. Downgrades and same-version content replacement are rejected.
 * A byte-identical reinstall at the currently accepted version remains valid.
 */
class MonotonicSandboxPluginVersionPolicy(
    private val store: SandboxPluginVersionStore
) : SandboxPluginVersionPolicy {
    @Synchronized
    override fun accept(metadata: SignedSandboxPlugin): Boolean {
        val candidate = parseVersion(metadata.version) ?: return false
        val previous = store.read(metadata.pluginId)
        if (previous != null) {
            val accepted = parseVersion(previous.version) ?: return false
            val comparison = compareVersions(candidate, accepted)
            if (comparison < 0) return false
            if (comparison == 0) return previous.scriptSha256 == metadata.scriptSha256
        }
        return store.write(
            metadata.pluginId,
            AcceptedSandboxPluginVersion(metadata.version, metadata.scriptSha256)
        )
    }

    private fun parseVersion(value: String): List<Long>? {
        if (!VERSION.matches(value)) return null
        return value.split('.').map { it.toLongOrNull() ?: return null }
    }

    private fun compareVersions(left: List<Long>, right: List<Long>): Int {
        val count = maxOf(left.size, right.size)
        for (index in 0 until count) {
            val a = left.getOrElse(index) { 0L }
            val b = right.getOrElse(index) { 0L }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    private companion object {
        val VERSION = Regex("^(0|[1-9][0-9]*)(\\.(0|[1-9][0-9]*)){0,3}$")
    }
}

/** App-private durable storage. The plugin ID is hashed before becoming a preference key. */
class SharedPreferencesSandboxPluginVersionStore(context: Context) : SandboxPluginVersionStore {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    override fun read(pluginId: String): AcceptedSandboxPluginVersion? {
        val key = key(pluginId)
        val version = preferences.getString("version_$key", null) ?: return null
        val digest = preferences.getString("digest_$key", null) ?: return null
        return AcceptedSandboxPluginVersion(version, digest)
    }

    override fun write(pluginId: String, accepted: AcceptedSandboxPluginVersion): Boolean {
        val key = key(pluginId)
        return preferences.edit()
            .putString("version_$key", accepted.version)
            .putString("digest_$key", accepted.scriptSha256)
            .commit()
    }

    private fun key(pluginId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(pluginId.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val PREFERENCES = "smflix_sandbox_plugin_versions_v1"
    }
}

package com.smflix.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxPluginVersionPolicyTest {
    @Test
    fun acceptsFirstVersionAndMonotonicUpgrade() {
        val store = InMemoryStore()
        val policy = MonotonicSandboxPluginVersionPolicy(store)
        assertTrue(policy.accept(metadata("1.2.0", "a")))
        assertTrue(policy.accept(metadata("1.2.1", "b")))
        assertTrue(policy.accept(metadata("1.10.0", "c")))
        assertTrue(policy.accept(metadata("2.0", "d")))
    }

    @Test
    fun rejectsDowngradeAndSameVersionContentReplacement() {
        val store = InMemoryStore()
        val policy = MonotonicSandboxPluginVersionPolicy(store)
        assertTrue(policy.accept(metadata("2.0.0", "digest-a")))
        assertFalse(policy.accept(metadata("1.99.99", "digest-b")))
        assertFalse(policy.accept(metadata("2.0", "digest-b")))
        assertTrue(policy.accept(metadata("2.0.0", "digest-a")))
    }

    @Test
    fun rejectsMalformedOrOverflowingVersions() {
        val policy = MonotonicSandboxPluginVersionPolicy(InMemoryStore())
        assertFalse(policy.accept(metadata("v2.0", "digest")))
        assertFalse(policy.accept(metadata("2..1", "digest")))
        assertFalse(policy.accept(metadata("999999999999999999999999.0", "digest")))
    }

    @Test
    fun failsClosedWhenDurableWriteFails() {
        val store = InMemoryStore(writeSucceeds = false)
        val policy = MonotonicSandboxPluginVersionPolicy(store)
        assertFalse(policy.accept(metadata("1.0.0", "digest")))
        assertTrue(store.values.isEmpty())
    }

    private fun metadata(version: String, digest: String) = SignedSandboxPlugin(
        pluginId = "provider.sample",
        pluginUrl = "https://plugins.example/provider.js",
        version = version,
        scriptSha256 = digest,
        publisherKeyId = "publisher-v1",
        signatureBase64 = "signature"
    )

    private class InMemoryStore(private val writeSucceeds: Boolean = true) : SandboxPluginVersionStore {
        val values = mutableMapOf<String, AcceptedSandboxPluginVersion>()
        override fun read(pluginId: String) = values[pluginId]
        override fun write(pluginId: String, accepted: AcceptedSandboxPluginVersion): Boolean {
            if (!writeSucceeds) return false
            values[pluginId] = accepted
            return true
        }
    }
}

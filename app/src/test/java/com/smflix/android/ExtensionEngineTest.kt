package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ExtensionEngineTest {
    @Test
    fun safeModeBlocksProviderFallback() {
        ExtensionEngine.setSafeMode(true)
        try {
            val result = ExtensionEngine.withFallback<String>(
                ExtensionEngine.Category.STREAMS
            ) { "must-not-run" }
            assertNull(result)
            assertTrue(ExtensionEngine.state().safeMode)
        } finally {
            ExtensionEngine.setSafeMode(false)
        }
    }

    @Test
    fun javascriptProviderIsQuarantinedAndNeverEnabled() {
        val imported = ExtensionEngine.install("https://example.invalid/provider.js")
        assertEquals(1, imported.size)
        val provider = imported.single()
        assertEquals(ExtensionEngine.Format.JS_QUARANTINED, provider.format)
        assertEquals(ExtensionEngine.Health.QUARANTINED, provider.health)
        assertFalse(provider.enabled)
    }

    @Test
    fun packageProviderIsQuarantinedAndNeverEnabled() {
        val imported = ExtensionEngine.install("https://example.invalid/provider.cs3")
        assertEquals(1, imported.size)
        val provider = imported.single()
        assertEquals(ExtensionEngine.Format.PACKAGE_QUARANTINED, provider.format)
        assertEquals(ExtensionEngine.Health.QUARANTINED, provider.health)
        assertFalse(provider.enabled)
    }

    @Test
    fun fallbackReturnsNullWhenNoMatchingProviderExists() {
        ExtensionEngine.setSafeMode(false)
        val result = ExtensionEngine.withFallback<String>(
            ExtensionEngine.Category.SUBTITLES
        ) { "unexpected" }
        assertNull(result)
    }

    @Test
    fun safeModeCanBeTurnedOffAgain() {
        ExtensionEngine.setSafeMode(true)
        ExtensionEngine.setSafeMode(false)
        assertFalse(ExtensionEngine.state().safeMode)
    }
    @Test
    fun privateNetworkManifestUrlsAreRejected() {
        val loopback = assertThrows(IllegalStateException::class.java) {
            ExtensionEngine.install("http://127.0.0.1/manifest.json")
        }
        assertTrue(loopback.cause is IllegalArgumentException)
        val privateLan = assertThrows(IllegalStateException::class.java) {
            ExtensionEngine.install("http://192.168.1.10/manifest.json")
        }
        assertTrue(privateLan.cause is IllegalArgumentException)
    }
}

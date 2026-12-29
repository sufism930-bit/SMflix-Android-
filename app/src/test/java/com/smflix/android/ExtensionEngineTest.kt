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
    fun backupExcludesApiCredentialsByDefault() {
        ExtensionEngine.setApiKey("tmdb", "test-secret")
        val backup = ExtensionEngine.exportBackup()
        val api = backup.getJSONArray("apis")
        val tmdb = (0 until api.length()).map { api.getJSONObject(it) }
            .first { it.optString("id") == "tmdb" }
        assertFalse(tmdb.has("key"))
        assertEquals("test-secret", ExtensionEngine.state().apis.first { it.id == "tmdb" }.key)
    }

    @Test
    fun backupCanRestoreConfigurationWithoutErasingExistingSecrets() {
        ExtensionEngine.setApiKey("omdb", "keep-secret")
        val backup = ExtensionEngine.exportBackup()
        ExtensionEngine.importBackup(backup)
        assertEquals("keep-secret", ExtensionEngine.state().apis.first { it.id == "omdb" }.key)
    }

}    @Test
    fun backupExcludesApiCredentialFieldsByDefault() {
        val backup = ExtensionEngine.exportBackup()
        val api = backup.getJSONArray("apis")
        assertTrue(api.length() > 0)
        for (i in 0 until api.length()) {
            assertFalse(api.getJSONObject(i).has("key"))
        }
    }

    @Test
    fun backupImportKeepsProviderEntriesQuarantined() {
        val backup = ExtensionEngine.exportBackup()
        ExtensionEngine.importBackup(backup)
        assertTrue(ExtensionEngine.state().providers.all {
            it.format == ExtensionEngine.Format.MANIFEST ||
                it.health == ExtensionEngine.Health.QUARANTINED
        })
    }
}

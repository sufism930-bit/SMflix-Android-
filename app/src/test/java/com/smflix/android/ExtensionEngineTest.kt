package com.smflix.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.json.JSONObject

class ExtensionEngineTest {
    @Test
    fun manifestJsonUrlIsAlwaysDetectedAsManifest() {
        assertTrue(ExtensionEngine.isManifestPayload(
            "https://example.com/addon/manifest.json",
            JSONObject()
        ))
    }

    @Test
    fun idAndCatalogsPayloadIsDetectedAsManifest() {
        assertTrue(ExtensionEngine.isManifestPayload(
            "https://example.com/addon",
            JSONObject("""{"id":"catalog-addon","catalogs":[{"type":"movie","id":"popular"}]}""")
        ))
    }

    @Test
    fun idAndResourcesPayloadIsDetectedAsManifestWithoutVersionOrTypes() {
        assertTrue(ExtensionEngine.isManifestPayload(
            "https://example.com/addon",
            JSONObject("""{"id":"stream-addon","resources":["stream"]}""")
        ))
    }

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
    @Test
    fun apertureManifestMapsDeclaredCapabilitiesButKeepsScriptUrlAsMetadata() {
        val entry = JSONObject(
            """{"id":"aperture.anime","name":"Aperture Anime","version":"1.4","ecosystem":"aperture","type":"PROVIDER_REPO","providerUrl":"https://cdn.example.org/provider.js","types":["anime"],"languages":["en"],"capabilities":["catalog","meta","stream","subtitles"]}"""
        )
        val manifest = JSONObject(
            """{"id":"aperture.anime","ecosystem":"aperture","providers":[{"url":"https://cdn.example.org/provider.js"}]}"""
        )

        val descriptor = ApertureAddonAdapter.parse(entry, manifest)

        assertEquals("aperture.anime", descriptor?.id)
        assertEquals("https://cdn.example.org/provider.js", descriptor?.providerUrl)
        assertEquals(setOf("anime"), descriptor?.mediaTypes)
        assertEquals(setOf("en"), descriptor?.languages)
        assertEquals(
            setOf(
                ExtensionEngine.Category.CATALOGS,
                ExtensionEngine.Category.METADATA,
                ExtensionEngine.Category.STREAMS,
                ExtensionEngine.Category.SUBTITLES
            ),
            descriptor?.categories
        )
    }

    @Test
    fun apertureAdapterRejectsNonApertureMetadata() {
        val entry = JSONObject("""{"id":"other","type":"stremio","providerUrl":"https://example.org/provider.js"}""")
        val manifest = JSONObject("""{"id":"other","resources":["catalog"]}""")
        assertNull(ApertureAddonAdapter.parse(entry, manifest))
    }

    @Test
    fun apertureAdapterRequiresADeclaredProviderScriptUrl() {
        val entry = JSONObject("""{"id":"aperture.missing","ecosystem":"aperture","type":"PROVIDER_REPO"}""")
        val manifest = JSONObject("""{"id":"aperture.missing","ecosystem":"aperture","providers":[]}""")
        assertNull(ApertureAddonAdapter.parse(entry, manifest))
    }

    @Test
    fun streamResourceAliasesAndObjectDescriptorsAreClassifiedAsStreams() {
        val categories = ExtensionEngine.inferCategories(
            JSONObject("""{"id":"stream-addon","resources":[{"name":"streams","types":["movie","series"]}]}""")
        )
        assertTrue(ExtensionEngine.Category.STREAMS in categories)
    }

    @Test
    fun staticCodeRepositoryManifestUrlsAreNotTreatedAsLiveStremioBackends() {
        assertTrue(ExtensionEngine.isStaticManifestUrl(
            "https://raw.githubusercontent.com/example/providers/main/anime/manifest.json"
        ))
        assertTrue(ExtensionEngine.isStaticManifestUrl(
            "https://cdn.jsdelivr.net/gh/example/providers@main/anime/manifest.json"
        ))
        assertFalse(ExtensionEngine.isStaticManifestUrl(
            "https://stream.example.org/manifest.json"
        ))
        assertFalse(ExtensionEngine.isStaticManifestUrl(
            "https://api.example.org/stremio/manifest.json"
        ))
    }

    @Test
    fun explicitStreamEndpointIsClassifiedAndRecognizedAsManifest() {
        val manifest = JSONObject(
            """{"id":"endpoint-addon","endpoints":{"stream":"/stream/{type}/{id}.json"}}"""
        )
        assertTrue(ExtensionEngine.Category.STREAMS in ExtensionEngine.inferCategories(manifest))
        assertTrue(ExtensionEngine.isManifestPayload("https://example.org/addon", manifest))
    }

    @Test
    fun explicitlyEnabledQuarantinedJavaScriptProviderCanBeEnabledForQuickJs() {
        val provider = ExtensionEngine.install("https://example.invalid/provider.js").single()
        assertEquals(ExtensionEngine.Format.JS_QUARANTINED, provider.format)
        ExtensionEngine.setProviderEnabled(provider.id, true)
        val enabled = ExtensionEngine.state().providers.first { it.id == provider.id }
        assertTrue(enabled.enabled)
        assertTrue(ExtensionEngine.Category.STREAMS in enabled.categories)
        ExtensionEngine.setProviderEnabled(provider.id, false)
    }

}

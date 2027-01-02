package com.smflix.android

import com.smflix.android.data.addons.ApertureAddonAdapter
import com.smflix.android.domain.addons.AddonCategory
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
                AddonCategory.CATALOGS,
                AddonCategory.METADATA,
                AddonCategory.STREAMS,
                AddonCategory.SUBTITLES
            ),
            descriptor?.categories
        )
    }

    @Test
    fun repositoryEntriesIncludesProvidersAndScrapersWithoutDroppingEitherSection() {
        val repository = JSONObject(
            """{
                "providers":[{"id":"provider.one","url":"https://cdn.example.org/provider.js"}],
                "scrapers":[{"id":"scraper.one","file":"https://cdn.example.org/scraper.js"}],
                "data":{"scrapers":[{"id":"scraper.two","script":"https://cdn.example.org/two.js"}]}
            }"""
        )

        val entries = ExtensionEngine.repositoryEntries(repository)
        val ids = (0 until entries.length()).map { entries.getJSONObject(it).getString("id") }

        assertEquals(listOf("provider.one", "scraper.one", "scraper.two"), ids)
        assertEquals("providers", entries.getJSONObject(0).getString("_smflixRepositorySection"))
        assertEquals("scrapers", entries.getJSONObject(1).getString("_smflixRepositorySection"))
        assertEquals("scrapers", entries.getJSONObject(2).getString("_smflixRepositorySection"))
    }

    @Test
    fun nuvioStyleProviderManifestPreservesFilenameAndMapsProvidersToStreams() {
        val repository = JSONObject(
            """{
                "manifestVersion":1,
                "name":"Example Provider Repository",
                "providers":[{
                    "id":"example-provider",
                    "name":"Example Provider",
                    "supportedTypes":["movie","tv"],
                    "filename":"providers/example-provider.js",
                    "enabled":true
                }]
            }"""
        )
        val entries = ExtensionEngine.repositoryEntries(repository)
        assertEquals(1, entries.length())
        val entry = entries.getJSONObject(0)
        assertEquals("providers/example-provider.js", ExtensionEngine.repositoryEntryReference(entry))
        assertEquals(
            setOf(ExtensionEngine.Category.STREAMS),
            ExtensionEngine.repositoryEntryCategories(entry)
        )
    }

    @Test
    fun repositoryEntryReferenceSupportsRelativeFilenameFields() {
        val entry = JSONObject(
            """{"id":"provider.example","filename":"providers/example.js","supportedTypes":["movie","tv"]}"""
        )
        assertEquals("providers/example.js", ExtensionEngine.repositoryEntryReference(entry))
    }

    @Test
    fun repositoryEntryReferencePrefersExplicitUrlOverFilename() {
        val entry = JSONObject(
            """{"url":"https://cdn.example.org/provider.js","filename":"providers/fallback.js"}"""
        )
        assertEquals("https://cdn.example.org/provider.js", ExtensionEngine.repositoryEntryReference(entry))
    }

    @Test
    fun repositoryEntriesAcceptsTopLevelStringEntries() {
        val entries = ExtensionEngine.repositoryEntries(
            JSONObject("""{"scrapers":["https://cdn.example.org/scraper.js"]}""")
        )

        assertEquals(1, entries.length())
        assertEquals(
            "https://cdn.example.org/scraper.js",
            entries.getJSONObject(0).getString("url")
        )
        assertEquals("scrapers", entries.getJSONObject(0).getString("_smflixRepositorySection"))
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
    fun extensionDiagnosticsExposeNeutralSanitizedRecords() {
        val source = "diagnostic-contract-test"
        val secret = "super-secret-token"
        ExtensionEngine.recordFailure(
            source,
            IllegalStateException("Authorization: Bearer $secret; api_key=$secret")
        )

        val diagnostic = ExtensionEngine.providerDiagnosticsContracts()
            .last { it.provider == source }

        assertEquals(source, diagnostic.provider)
        assertEquals("ERROR", diagnostic.level)
        assertTrue(diagnostic.timestamp > 0L)
        assertTrue(diagnostic.reason.contains("[REDACTED]"))
        assertFalse(diagnostic.reason.contains(secret))
    }
}

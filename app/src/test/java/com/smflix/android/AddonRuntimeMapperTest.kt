package com.smflix.android

import com.smflix.android.data.addons.AddonRuntimeMappers
import com.smflix.android.data.addons.AddonRuntimeMappers.toContract
import com.smflix.android.data.addons.AddonRuntimeMappers.toExtensionModel
import com.smflix.android.data.addons.AddonRuntimeMappers.toUniversalModel
import com.smflix.android.domain.addons.AddonHealthStatus
import com.smflix.android.domain.addons.AddonStream
import com.smflix.android.domain.addons.AddonSubtitle
import org.junit.Assert.assertEquals
import org.junit.Test

class AddonRuntimeMapperTest {
    @Test
    fun extensionStreamRoundTripsThroughNeutralContract() {
        val original = ExtensionEngine.StreamSource(
            name = "Provider",
            title = "Episode 1",
            url = "https://media.example/episode.m3u8",
            quality = "1080p",
            type = "HLS",
            headers = mapOf("Referer" to "https://media.example/"),
            subtitles = listOf(ExtensionEngine.Subtitle("en", "https://media.example/en.srt?token=signed", "en", "English", "application/x-subrip", mapOf("Authorization" to "Bearer subtitle-token", "Referer" to "https://media.example/")))
        )

        val contract = AddonRuntimeMappers.run { original.toContract() }

        assertEquals("Provider", contract.name)
        assertEquals("Episode 1", contract.title)
        assertEquals(original.url, contract.url)
        assertEquals(original.headers, contract.headers)
        assertEquals(AddonSubtitle("en", "https://media.example/en.srt?token=signed", "en", "English", "application/x-subrip", mapOf("Authorization" to "Bearer subtitle-token", "Referer" to "https://media.example/")), contract.subtitles.single())
        assertEquals(original, AddonRuntimeMappers.run { contract.toExtensionModel() })
    }

    @Test
    fun universalStreamMapsToAndFromNeutralContract() {
        val original = UniversalProviderEngine.NormalizedStream(
            name = "REST",
            title = "Movie",
            url = "https://media.example/movie.mp4",
            quality = "720p",
            type = "MP4",
            headers = mapOf("User-Agent" to "SMflix"),
            subtitles = listOf(AddonSubtitle(url = "https://media.example/sub.vtt", language = "fr", headers = mapOf("Cookie" to "subtitle-session=abc")))
        )

        val contract = AddonRuntimeMappers.run { original.toContract() }

        assertEquals(original.name, contract.name)
        assertEquals(original.title, contract.title)
        assertEquals(original.url, contract.url)
        assertEquals(original.quality, contract.quality)
        assertEquals(original.type, contract.type)
        assertEquals(original.headers, contract.headers)
        assertEquals(original.subtitles.single().url, contract.subtitles.single().url)
        assertEquals(original, AddonRuntimeMappers.run { contract.toUniversalModel() })
    }

    @Test
    fun providerHealthAndDiagnosticsMapWithoutLosingCounters() {
        val health = UniversalProviderEngine.Health(
            status = UniversalProviderEngine.Status.SLOW,
            latencyMs = 2800,
            checkedAt = 1234,
            ok = 3,
            total = 5,
            failures = 2
        )
        val diagnostic = UniversalProviderEngine.Diagnostic(1200, "provider-id", "WARN", "Slow response")

        val mappedHealth = AddonRuntimeMappers.run { health.toContract() }
        val mappedDiagnostic = AddonRuntimeMappers.run { diagnostic.toContract() }

        assertEquals(AddonHealthStatus.SLOW, mappedHealth.status)
        assertEquals(2800L, mappedHealth.latencyMs)
        assertEquals(3, mappedHealth.successCount)
        assertEquals(5, mappedHealth.totalChecks)
        assertEquals(2, mappedHealth.consecutiveFailures)
        assertEquals(1234L, mappedHealth.checkedAt)
        assertEquals("provider-id", mappedDiagnostic.provider)
        assertEquals("Slow response", mappedDiagnostic.reason)
        assertEquals(1200L, mappedDiagnostic.timestamp)
    }

    @Test
    fun extensionProviderHealthMapsAllRuntimeCountersToNeutralContract() {
        val provider = ExtensionEngine.Provider(
            id = "manifest-provider",
            name = "Manifest provider",
            version = "1.2.0",
            url = "https://provider.example/manifest.json",
            format = ExtensionEngine.Format.MANIFEST,
            categories = setOf(ExtensionEngine.Category.STREAMS),
            health = ExtensionEngine.Health.OFFLINE,
            latencyMs = 950
        )

        val contract = AddonRuntimeMappers.run {
            provider.toContract(
                checkedAt = 4567L,
                successCount = 4,
                totalChecks = 7,
                consecutiveFailures = 3
            )
        }

        assertEquals(AddonHealthStatus.OFFLINE, contract.status)
        assertEquals(950L, contract.latencyMs)
        assertEquals(4567L, contract.checkedAt)
        assertEquals(4, contract.successCount)
        assertEquals(7, contract.totalChecks)
        assertEquals(3, contract.consecutiveFailures)
    }

    @Test
    fun neutralStreamCanBeConstructedWithoutEngineDependencies() {
        val stream = AddonStream("Test", "Title", "https://media.example/a.mp4", type = "MP4")
        assertEquals("https://media.example/a.mp4", stream.url)
        assertEquals(emptyList<AddonSubtitle>(), stream.subtitles)
    }
}

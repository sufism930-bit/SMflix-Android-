package com.smflix.android.data.addons

import com.smflix.android.ExtensionEngine
import com.smflix.android.UniversalProviderEngine
import com.smflix.android.domain.addons.AddonHealthStatus
import com.smflix.android.domain.addons.AddonProviderDiagnostic
import com.smflix.android.domain.addons.AddonProviderHealth
import com.smflix.android.domain.addons.AddonStream
import com.smflix.android.domain.addons.AddonSubtitle

/**
 * Compatibility mappers at the data boundary. Existing engine-facing APIs stay intact while
 * consumers can migrate incrementally to the neutral domain contracts.
 */
internal object AddonRuntimeMappers {
    fun ExtensionEngine.Provider.toContract(
        checkedAt: Long,
        successCount: Int,
        totalChecks: Int,
        consecutiveFailures: Int
    ) = AddonProviderHealth(
        status = when (health) {
            ExtensionEngine.Health.UNKNOWN -> AddonHealthStatus.UNKNOWN
            ExtensionEngine.Health.ONLINE -> AddonHealthStatus.ONLINE
            ExtensionEngine.Health.OFFLINE -> AddonHealthStatus.OFFLINE
            ExtensionEngine.Health.PAUSED -> AddonHealthStatus.PAUSED
            ExtensionEngine.Health.QUARANTINED -> AddonHealthStatus.QUARANTINED
        },
        latencyMs = latencyMs,
        checkedAt = checkedAt,
        successCount = successCount,
        totalChecks = totalChecks,
        consecutiveFailures = consecutiveFailures
    )

    fun ExtensionEngine.Subtitle.toContract() = AddonSubtitle(
        id = id,
        url = url,
        language = lang,
        label = label,
        mimeType = mimeType,
        headers = headers.toMap()
    )

    fun ExtensionEngine.StreamSource.toContract() = AddonStream(
        name = name,
        title = title,
        url = url,
        quality = quality,
        type = type,
        headers = headers.toMap(),
        subtitles = subtitles.map { it.toContract() }
    )

    fun UniversalProviderEngine.NormalizedStream.toContract() = AddonStream(
        name = name,
        title = title,
        url = url,
        quality = quality,
        type = type,
        headers = headers.toMap(),
        subtitles = subtitles.map { it.copy() }
    )

    fun UniversalProviderEngine.Diagnostic.toContract() = AddonProviderDiagnostic(
        timestamp = at,
        provider = sanitizeDiagnosticText(provider),
        level = level,
        reason = sanitizeDiagnosticText(reason)
    )

    fun ExtensionEngine.Log.toContract() = AddonProviderDiagnostic(
        timestamp = at,
        provider = sanitizeDiagnosticText(source),
        level = level,
        reason = sanitizeDiagnosticText(message)
    )

    private fun sanitizeDiagnosticText(value: String): String = value
        .replace(Regex("(?i)(authorization\\s*[:=]\\s*(?:bearer\\s+)?)[^\\s,;]+"), "$1[REDACTED]")
        .replace(Regex("(?i)(api[_-]?key|access[_-]?token|refresh[_-]?token|token|password|secret)(=|%3D)[^&\\s,;]+"), "$1$2[REDACTED]")
        .replace(Regex("(?i)(https?://)[^/@\\s]+:[^/@\\s]+@"), "$1[REDACTED]@")
        .take(500)

    fun UniversalProviderEngine.Health.toContract() = AddonProviderHealth(
        status = when (status) {
            UniversalProviderEngine.Status.ONLINE -> AddonHealthStatus.ONLINE
            UniversalProviderEngine.Status.SLOW -> AddonHealthStatus.SLOW
            UniversalProviderEngine.Status.ERROR -> AddonHealthStatus.ERROR
            UniversalProviderEngine.Status.PAUSED -> AddonHealthStatus.PAUSED
            UniversalProviderEngine.Status.UNKNOWN -> AddonHealthStatus.UNKNOWN
        },
        latencyMs = latencyMs,
        checkedAt = checkedAt,
        successCount = ok,
        totalChecks = total,
        consecutiveFailures = failures
    )

    fun AddonSubtitle.toExtensionModel() = ExtensionEngine.Subtitle(
        id = id,
        url = url,
        lang = language,
        label = label,
        mimeType = mimeType,
        headers = headers.toMap()
    )

    fun AddonStream.toExtensionModel() = ExtensionEngine.StreamSource(
        name = name,
        title = title,
        url = url,
        quality = quality,
        type = type,
        headers = headers.toMap(),
        subtitles = subtitles.map { it.toExtensionModel() }
    )

    fun AddonStream.toUniversalModel() = UniversalProviderEngine.NormalizedStream(
        name = name,
        title = title,
        url = url,
        quality = quality,
        type = type,
        headers = headers.toMap(),
        subtitles = subtitles.map { it.copy() }
    )
}

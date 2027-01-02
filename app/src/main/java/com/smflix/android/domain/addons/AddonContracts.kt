package com.smflix.android.domain.addons

/**
 * Engine-neutral capability categories shared by add-on metadata adapters and runtime boundaries.
 * Keep this contract independent of Android UI and concrete provider engines.
 */
enum class AddonCategory {
    STREAMS,
    CATALOGS,
    SUBTITLES,
    METADATA,
    OTHER
}

/** Subtitle metadata shared by provider engines and playback-facing adapters. */
data class AddonSubtitle(
    val id: String? = null,
    val url: String,
    val language: String? = null,
    val label: String? = null,
    val mimeType: String? = null,
    val headers: Map<String, String> = emptyMap()
)

/** Normalized stream descriptor; headers and subtitle metadata remain data, never executable code. */
data class AddonStream(
    val name: String,
    val title: String,
    val url: String,
    val quality: String? = null,
    val type: String,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<AddonSubtitle> = emptyList()
)

enum class AddonHealthStatus {
    UNKNOWN,
    ONLINE,
    SLOW,
    ERROR,
    OFFLINE,
    PAUSED,
    QUARANTINED
}

/** Sanitized, local-only provider diagnostic record. */
data class AddonProviderDiagnostic(
    val timestamp: Long,
    val provider: String,
    val level: String,
    val reason: String
)

/** Provider health counters shared without depending on a concrete engine's status enum. */
data class AddonProviderHealth(
    val status: AddonHealthStatus,
    val latencyMs: Long?,
    val checkedAt: Long,
    val successCount: Int,
    val totalChecks: Int,
    val consecutiveFailures: Int
)

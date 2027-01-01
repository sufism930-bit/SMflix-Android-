package com.smflix.android.domain.addons

/**
 * Engine-neutral runtime events used to coordinate provider health without engine-to-engine calls.
 */
sealed interface AddonRuntimeEvent {
    data class ProviderCheckRecorded(
        val providerId: String,
        val succeeded: Boolean,
        val latencyMs: Long?,
        val reason: String = ""
    ) : AddonRuntimeEvent

    data class PauseProvidersRequested(
        val providerId: String
    ) : AddonRuntimeEvent
}

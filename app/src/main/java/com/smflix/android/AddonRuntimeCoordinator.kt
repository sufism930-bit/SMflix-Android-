package com.smflix.android

import com.smflix.android.data.addons.AddonRuntimeEventBus
import com.smflix.android.domain.addons.AddonRuntimeEvent

/**
 * Application composition root for add-on runtime coordination.
 *
 * Engines communicate only through neutral events; this owner wires the current implementations
 * together once, without making either engine depend on the other.
 */
object AddonRuntimeCoordinator {
    @Volatile private var initialized = false

    @Synchronized
    fun initialize() {
        if (initialized) return
        AddonRuntimeEventBus.subscribe { event ->
            when (event) {
                is AddonRuntimeEvent.ProviderCheckRecorded -> UniversalProviderEngine.record(
                    id = event.providerId,
                    ok = event.succeeded,
                    latency = event.latencyMs,
                    reason = event.reason
                )
                is AddonRuntimeEvent.PauseProvidersRequested ->
                    ExtensionEngine.setProvidersEnabledByUrl(event.providerId, false)
            }
        }
        initialized = true
    }
}

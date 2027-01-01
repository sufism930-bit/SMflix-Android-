package com.smflix.android

import com.smflix.android.data.addons.AddonRuntimeEventBus
import com.smflix.android.domain.addons.AddonRuntimeEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonRuntimeCoordinationTest {
    @Test
    fun eventBusIsolatesListenersAndSupportsUnsubscription() {
        val received = mutableListOf<AddonRuntimeEvent>()
        val failing = AddonRuntimeEventBus.subscribe { error("observer failure") }
        val observer = AddonRuntimeEventBus.subscribe { received.add(it) }
        val event = AddonRuntimeEvent.ProviderCheckRecorded("event-bus-test", true, 42L)

        try {
            AddonRuntimeEventBus.publish(event)
            assertEquals(listOf(event), received)
            observer.close()
            AddonRuntimeEventBus.publish(event)
            assertEquals(1, received.size)
        } finally {
            failing.close()
            observer.close()
        }
    }

    @Test
    fun extensionFailuresReachUniversalHealthThroughCoordinator() {
        AddonRuntimeCoordinator.initialize()
        val providerId = "coordinator-test-${System.nanoTime()}"

        ExtensionEngine.recordFailure(providerId, IllegalStateException("test failure"))

        val health = UniversalProviderEngine.health(providerId)
        assertEquals(1, health.total)
        assertEquals(0, health.ok)
        assertEquals(1, health.failures)
        assertEquals(UniversalProviderEngine.Status.ERROR, health.status)
    }

    @Test
    fun universalEngineRequestsPauseAfterFiveConsecutiveFailures() {
        val providerId = "pause-event-test-${System.nanoTime()}"
        val events = mutableListOf<AddonRuntimeEvent>()
        val subscription = AddonRuntimeEventBus.subscribe { events.add(it) }

        try {
            repeat(5) { UniversalProviderEngine.record(providerId, false, null, "failure") }
            assertTrue(events.any {
                it == AddonRuntimeEvent.PauseProvidersRequested(providerId)
            })
        } finally {
            subscription.close()
        }
    }
}

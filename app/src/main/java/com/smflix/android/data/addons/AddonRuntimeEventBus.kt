package com.smflix.android.data.addons

import com.smflix.android.domain.addons.AddonRuntimeEvent
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Small in-process event boundary between add-on engines.
 *
 * Listeners are isolated from one another: a failing observer must not interrupt provider work.
 * Subscriptions are closeable so tests and future runtime owners can release listeners explicitly.
 */
object AddonRuntimeEventBus {
    private val listeners = CopyOnWriteArrayList<(AddonRuntimeEvent) -> Unit>()

    fun subscribe(listener: (AddonRuntimeEvent) -> Unit): AutoCloseable {
        listeners.add(listener)
        return AutoCloseable { listeners.remove(listener) }
    }

    fun publish(event: AddonRuntimeEvent) {
        listeners.forEach { listener ->
            runCatching { listener(event) }
        }
    }
}

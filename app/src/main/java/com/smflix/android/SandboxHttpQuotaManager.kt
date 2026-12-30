package com.smflix.android

/** Thread-safe per-plugin HTTP request and response budget using a monotonic clock. */
class SandboxHttpQuotaManager(
    private val windowNanos: Long = DEFAULT_WINDOW_NANOS,
    private val maxRequestsPerWindow: Int = DEFAULT_MAX_REQUESTS,
    private val maxResponseBytesPerWindow: Long = DEFAULT_MAX_RESPONSE_BYTES,
    private val maxConcurrentRequests: Int = DEFAULT_MAX_CONCURRENT,
    private val maxTrackedPlugins: Int = DEFAULT_MAX_TRACKED_PLUGINS,
    private val clockNanos: () -> Long = System::nanoTime
) {
    private data class Usage(var windowStartedAt: Long, var requests: Int = 0, var responseBytes: Long = 0, var active: Int = 0)

    inner class Lease internal constructor(private val pluginId: String) : AutoCloseable {
        private var closed = false
        fun recordResponseBytes(count: Long) {
            require(count >= 0) { "Response byte count cannot be negative" }
            synchronized(this@SandboxHttpQuotaManager) {
                check(!closed) { "Sandbox HTTP quota lease is closed" }
                val usage = usageFor(pluginId, clockNanos())
                require(count <= maxResponseBytesPerWindow - usage.responseBytes) {
                    "Sandbox plugin response-byte quota exceeded"
                }
                usage.responseBytes += count
            }
        }
        override fun close() {
            synchronized(this@SandboxHttpQuotaManager) {
                if (closed) return
                closed = true
                val usage = usages[pluginId] ?: return
                usage.active = (usage.active - 1).coerceAtLeast(0)
            }
        }
    }

    private val usages = linkedMapOf<String, Usage>()
    init {
        require(windowNanos > 0 && maxRequestsPerWindow > 0)
        require(maxResponseBytesPerWindow > 0 && maxConcurrentRequests > 0 && maxTrackedPlugins > 0)
    }

    @Synchronized fun acquire(pluginId: String): Lease {
        require(pluginId.isNotBlank() && pluginId.length <= 160) { "Invalid sandbox plugin ID" }
        val now = clockNanos()
        var usage = usages[pluginId]
        if (usage == null) {
            if (usages.size >= maxTrackedPlugins) {
                val evictable = usages.entries.firstOrNull { it.value.active == 0 }?.key
                    ?: throw IllegalStateException("Sandbox HTTP quota capacity is full")
                usages.remove(evictable)
            }
            usage = Usage(now)
            usages[pluginId] = usage
        } else resetWindowIfElapsed(usage, now)
        require(usage.requests < maxRequestsPerWindow) { "Sandbox plugin request quota exceeded" }
        require(usage.active < maxConcurrentRequests) { "Sandbox plugin concurrent-request limit exceeded" }
        usage.requests++
        usage.active++
        return Lease(pluginId)
    }

    @Synchronized private fun usageFor(pluginId: String, now: Long): Usage {
        val usage = usages[pluginId] ?: throw IllegalStateException("Sandbox HTTP quota lease expired")
        resetWindowIfElapsed(usage, now)
        return usage
    }

    private fun resetWindowIfElapsed(usage: Usage, now: Long) {
        if (now - usage.windowStartedAt >= windowNanos) {
            usage.windowStartedAt = now
            usage.requests = 0
            usage.responseBytes = 0
        }
    }

    companion object {
        const val DEFAULT_WINDOW_NANOS = 60_000_000_000L
        const val DEFAULT_MAX_REQUESTS = 60
        const val DEFAULT_MAX_RESPONSE_BYTES = 10L * 1024 * 1024
        const val DEFAULT_MAX_CONCURRENT = 4
        const val DEFAULT_MAX_TRACKED_PLUGINS = 256
    }
}

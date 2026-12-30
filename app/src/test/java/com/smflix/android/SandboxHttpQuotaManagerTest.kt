package com.smflix.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxHttpQuotaManagerTest {
    @Test fun limitsRequestsPerPluginAndResetsAfterWindow() {
        var now = 10L
        val quotas = SandboxHttpQuotaManager(windowNanos = 100, maxRequestsPerWindow = 2, clockNanos = { now })
        quotas.acquire("plugin-a").close()
        quotas.acquire("plugin-a").close()
        assertFalse(runCatching { quotas.acquire("plugin-a") }.isSuccess)
        now += 100
        assertTrue(runCatching { quotas.acquire("plugin-a").close() }.isSuccess)
    }
    @Test fun limitsConcurrentRequestsPerPlugin() {
        val quotas = SandboxHttpQuotaManager(maxConcurrentRequests = 1)
        val first = quotas.acquire("plugin-a")
        assertFalse(runCatching { quotas.acquire("plugin-a") }.isSuccess)
        first.close()
        assertTrue(runCatching { quotas.acquire("plugin-a").close() }.isSuccess)
    }
    @Test fun enforcesCumulativeResponseByteBudget() {
        val quotas = SandboxHttpQuotaManager(maxResponseBytesPerWindow = 10)
        val lease = quotas.acquire("plugin-a")
        lease.recordResponseBytes(6)
        assertFalse(runCatching { lease.recordResponseBytes(5) }.isSuccess)
        lease.recordResponseBytes(4)
        lease.close()
        assertFalse(runCatching { lease.recordResponseBytes(1) }.isSuccess)
    }
    @Test fun pluginBudgetsAreIndependent() {
        val quotas = SandboxHttpQuotaManager(maxRequestsPerWindow = 1)
        quotas.acquire("plugin-a").close()
        assertTrue(runCatching { quotas.acquire("plugin-b").close() }.isSuccess)
        assertFalse(runCatching { quotas.acquire("plugin-a") }.isSuccess)
    }
    @Test fun closingLeaseIsIdempotent() {
        val lease = SandboxHttpQuotaManager().acquire("plugin-a")
        lease.close()
        lease.close()
        assertFalse(runCatching { lease.recordResponseBytes(1) }.isSuccess)
    }
}

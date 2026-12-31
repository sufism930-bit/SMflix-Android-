package com.smflix.android

import com.smflix.android.core.storage.CatalogCacheStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogCacheStoreTest {
    private val now = 1_800_000_000_000L
    private val sevenDays = 7L * 24L * 60L * 60L * 1000L

    @Test
    fun cacheRemainsFreshAtSevenDayBoundary() {
        assertTrue(CatalogCacheStore.isFresh(now - sevenDays, now))
    }

    @Test
    fun cacheExpiresAfterSevenDays() {
        assertFalse(CatalogCacheStore.isFresh(now - sevenDays - 1L, now))
    }

    @Test
    fun invalidOrMissingTimestampIsExpired() {
        assertFalse(CatalogCacheStore.isFresh(0L, now))
        assertFalse(CatalogCacheStore.isFresh(-1L, now))
    }

    @Test
    fun futureTimestampRetainsLegacyFreshnessBehavior() {
        assertTrue(CatalogCacheStore.isFresh(now + 60_000L, now))
    }
}

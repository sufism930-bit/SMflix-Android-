package com.smflix.android

import com.smflix.android.core.storage.RecentSearchStore
import org.junit.Assert.assertEquals
import org.junit.Test

class RecentSearchStoreTest {
    @Test
    fun trimsQueryAndMovesDuplicateToFrontCaseInsensitively() {
        assertEquals(
            listOf("Dune", "Arrival", "Interstellar"),
            RecentSearchStore.recordInMemory(
                listOf("Arrival", "dune", "Interstellar"),
                "  Dune  "
            )
        )
    }

    @Test
    fun keepsAtMostEightRecentQueries() {
        val existing = (1..8).map { "Query $it" }
        assertEquals(
            listOf("New query") + existing.take(7),
            RecentSearchStore.recordInMemory(existing, "New query")
        )
    }

    @Test
    fun ignoresBlankQueriesWithoutChangingHistory() {
        val existing = listOf("Dune", "Arrival")
        assertEquals(existing, RecentSearchStore.recordInMemory(existing, "  \n "))
    }

    @Test
    fun capsLoadedHistoryAtEightEntries() {
        val existing = (1..12).map { "Query $it" }
        assertEquals(existing.take(8), RecentSearchStore.recordInMemory(existing, " "))
    }
}

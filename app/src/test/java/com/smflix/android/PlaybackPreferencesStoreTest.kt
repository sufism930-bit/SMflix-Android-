package com.smflix.android

import com.smflix.android.core.storage.PlaybackPreferencesStore
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPreferencesStoreTest {
    @Test
    fun subtitleSizeLabelsRemainCompatibleWithLegacyValues() {
        assertEquals(14f, PlaybackPreferencesStore.subtitleSizeForLabel("Small"))
        assertEquals(18f, PlaybackPreferencesStore.subtitleSizeForLabel("Medium"))
        assertEquals(22f, PlaybackPreferencesStore.subtitleSizeForLabel("Large"))
        assertEquals(26f, PlaybackPreferencesStore.subtitleSizeForLabel("Extra large"))
    }

    @Test
    fun unknownSubtitleSizeUsesMediumDefault() {
        assertEquals(18f, PlaybackPreferencesStore.subtitleSizeForLabel(null))
        assertEquals(18f, PlaybackPreferencesStore.subtitleSizeForLabel("unknown"))
    }

    @Test
    fun subtitleSizeWritesKeepLegacyLabels() {
        assertEquals("Small", PlaybackPreferencesStore.subtitleSizeLabel(14f))
        assertEquals("Medium", PlaybackPreferencesStore.subtitleSizeLabel(18f))
        assertEquals("Large", PlaybackPreferencesStore.subtitleSizeLabel(22f))
        assertEquals("Extra large", PlaybackPreferencesStore.subtitleSizeLabel(26f))
    }
}

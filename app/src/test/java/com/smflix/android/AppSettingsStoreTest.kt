package com.smflix.android

import com.smflix.android.core.storage.AppSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Test

class AppSettingsStoreTest {
    @Test
    fun fontScalePreservesSupportedLegacyValues() {
        assertEquals(0.9f, AppSettingsStore.fontScaleFor("0.9×"))
        assertEquals(1.05f, AppSettingsStore.fontScaleFor("1.05×"))
        assertEquals(1.1f, AppSettingsStore.fontScaleFor("1.1×"))
        assertEquals(1.15f, AppSettingsStore.fontScaleFor("1.15×"))
    }

    @Test
    fun fontScaleUsesDefaultForMissingOrUnknownValues() {
        assertEquals(1.0f, AppSettingsStore.fontScaleFor(null))
        assertEquals(1.0f, AppSettingsStore.fontScaleFor("unknown"))
    }
}

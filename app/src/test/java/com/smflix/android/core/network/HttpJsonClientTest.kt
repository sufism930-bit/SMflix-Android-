package com.smflix.android.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HttpJsonClientTest {
    @Test
    fun normalizesSupportedMethodsWithoutLocaleSensitiveCaseRules() {
        assertEquals("GET", HttpJsonClient.normalizeSupportedMethod(" get "))
        assertEquals("POST", HttpJsonClient.normalizeSupportedMethod("Post"))
    }

    @Test
    fun rejectsMethodsOutsideValidatedGetAndPostBoundary() {
        assertThrows(IllegalArgumentException::class.java) {
            HttpJsonClient.normalizeSupportedMethod("PUT")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HttpJsonClient.normalizeSupportedMethod("DELETE")
        }
    }
}

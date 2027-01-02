package com.smflix.android.core.network

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaRequestPolicyTest {
    @Test
    fun subtitleSpecificHeadersReplaceStreamCredentials() {
        val result = MediaRequestPolicy.headersForRequest(
            defaultHeaders = mapOf("Authorization" to "Bearer stream-token", "Referer" to "https://stream.example/"),
            resourceHeaders = mapOf("Authorization" to "Bearer subtitle-token", "Cookie" to "subtitle-session=abc"),
            dataSpecHeaders = mapOf("Accept" to "text/vtt")
        )
        assertEquals(
            mapOf(
                "Authorization" to "Bearer subtitle-token",
                "Cookie" to "subtitle-session=abc",
                "Accept" to "text/vtt"
            ),
            result
        )
    }

    @Test
    fun requestsWithoutSubtitleHeadersKeepExistingStreamHeaderBehavior() {
        val defaults = mapOf("Authorization" to "Bearer stream-token", "User-Agent" to "SMflix")
        assertEquals(
            defaults + ("Range" to "bytes=0-99"),
            MediaRequestPolicy.headersForRequest(defaults, null, mapOf("Range" to "bytes=0-99"))
        )
    }

    @Test
    fun explicitlyConfiguredButRejectedSubtitleHeadersDoNotFallBackToStreamCredentials() {
        val result = MediaRequestPolicy.headersForRequest(
            defaultHeaders = mapOf("Authorization" to "Bearer stream-token"),
            resourceHeaders = emptyMap(),
            dataSpecHeaders = emptyMap()
        )
        assertEquals(emptyMap<String,String>(), result)
    }
}

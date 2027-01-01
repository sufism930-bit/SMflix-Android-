package com.smflix.android.core.network

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteHttpPolicyTest {
    @Test
    fun rejectsNonHttpSchemesBeforeOpeningAConnection() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("file:///tmp/provider.json")
        }
    }

    @Test
    fun rejectsEmbeddedUrlCredentials() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("https://user:secret@8.8.8.8/provider.json")
        }
    }

    @Test
    fun rejectsLoopbackTargets() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://127.0.0.1/provider.json")
        }
    }

    @Test
    fun boundedReaderAcceptsPayloadAtLimitAndPreservesUtf8() {
        val value = RemoteHttpPolicy.readLimited(
            ByteArrayInputStream("café".toByteArray(Charsets.UTF_8)),
            maxBytes = 5,
            tooLargeMessage = "too large"
        )
        assertEquals("café", value)
    }

    @Test
    fun boundedReaderRejectsPayloadOverLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.readLimited(
                ByteArrayInputStream("12345".toByteArray(Charsets.UTF_8)),
                maxBytes = 4,
                tooLargeMessage = "payload cap exceeded"
            )
        }
    }
    @Test
    fun boundedReaderRejectsMultibytePayloadByActualUtf8ByteCount() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.readLimited(
                ByteArrayInputStream("éé".toByteArray(Charsets.UTF_8)),
                maxBytes = 3,
                tooLargeMessage = "payload cap exceeded"
            )
        }
    }

    @Test
    fun bytePrefixReaderReturnsOnlyRequestedPrefix() {
        val value = RemoteHttpPolicy.readBytePrefix(
            ByteArrayInputStream("0123456789".toByteArray(Charsets.UTF_8)),
            maxBytes = 4
        )
        assertEquals("0123", value.toString(Charsets.UTF_8))
    }

    @Test
    fun bytePrefixReaderReturnsEmptyForEmptyStream() {
        val value = RemoteHttpPolicy.readBytePrefix(ByteArrayInputStream(byteArrayOf()), maxBytes = 8)
        assertEquals(0, value.size)
    }

    @Test
    fun postBodyIsEncodedAsExactUtf8Bytes() {
        val body = """{"query":"café 東京"}"""
        assertEquals(body, RemoteHttpPolicy.encodePostBody(body).toString(Charsets.UTF_8))
    }

    @Test
    fun postFollowsOnlyMethodPreservingRedirects() {
        assertEquals(true, RemoteHttpPolicy.shouldFollowPostRedirect(307))
        assertEquals(true, RemoteHttpPolicy.shouldFollowPostRedirect(308))
        assertEquals(false, RemoteHttpPolicy.shouldFollowPostRedirect(301))
        assertEquals(false, RemoteHttpPolicy.shouldFollowPostRedirect(302))
        assertEquals(false, RemoteHttpPolicy.shouldFollowPostRedirect(303))
    }

    @Test
    fun sameHostRedirectPolicyAllowsCaseInsensitiveHostMatch() {
        assertEquals(true, RemoteHttpPolicy.sameHostRedirectAllowed("Example.com", "example.COM"))
    }

    @Test
    fun sameHostRedirectPolicyRejectsDifferentHost() {
        assertEquals(false, RemoteHttpPolicy.sameHostRedirectAllowed("provider.example", "cdn.example"))
    }

}

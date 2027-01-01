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
    fun rejectsIpv6UniqueLocalAddresses() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://[fc00::1]/provider.json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://[fd12:3456::1]/provider.json")
        }
    }

    @Test
    fun rejectsIpv4SharedAddressSpace() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://100.64.0.1/provider.json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://100.127.255.254/provider.json")
        }
    }

    @Test
    fun allowsPublicIpv4Address() {
        assertEquals(
            false,
            RemoteHttpPolicy.isDisallowedAddress(java.net.InetAddress.getByName("8.8.8.8"))
        )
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
    fun postRedirectPolicyRejectsCrossOriginCredentialForwarding() {
        assertEquals(
            false,
            RemoteHttpPolicy.sameOriginRedirectAllowed(
                java.net.URL("https://api.example/graphql"),
                java.net.URL("https://cdn.example/graphql")
            )
        )
    }

    @Test
    fun sameOriginRedirectPolicyAllowsCaseInsensitiveHostAndDefaultPortMatch() {
        assertEquals(
            true,
            RemoteHttpPolicy.sameOriginRedirectAllowed(
                java.net.URL("https://Example.com/path"),
                java.net.URL("https://example.COM:443/next")
            )
        )
    }

    @Test
    fun sameOriginRedirectPolicyRejectsDifferentHost() {
        assertEquals(
            false,
            RemoteHttpPolicy.sameOriginRedirectAllowed(
                java.net.URL("https://provider.example/path"),
                java.net.URL("https://cdn.example/next")
            )
        )
    }

    @Test
    fun sameOriginRedirectPolicyRejectsPortChanges() {
        assertEquals(
            false,
            RemoteHttpPolicy.sameOriginRedirectAllowed(
                java.net.URL("https://provider.example/path"),
                java.net.URL("https://provider.example:8443/next")
            )
        )
    }

    @Test
    fun sameOriginRedirectPolicyRejectsHttpsDowngrade() {
        assertEquals(
            false,
            RemoteHttpPolicy.sameOriginRedirectAllowed(
                java.net.URL("https://provider.example/path"),
                java.net.URL("http://provider.example/next")
            )
        )
    }


    @Test
    fun mediaProbeCrossOriginRedirectDropsCredentialsAndUnknownCustomHeaders() {
        val headers = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "X-Api-Key" to "secret-key",
            "X-Provider-Token" to "secret-token",
            "User-Agent" to "SMflix",
            "Referer" to "https://provider.example/",
            "Accept-Language" to "en"
        )
        val result = RemoteHttpPolicy.headersAfterProbeRedirect(
            headers,
            java.net.URL("https://provider.example/stream"),
            java.net.URL("https://cdn.example/stream")
        )
        assertEquals(
            mapOf(
                "User-Agent" to "SMflix",
                "Referer" to "https://provider.example/",
                "Accept-Language" to "en"
            ),
            result
        )
    }

    @Test
    fun mediaProbeSameOriginRedirectPreservesAllHeaders() {
        val headers = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "X-Provider-Token" to "secret-token"
        )
        val result = RemoteHttpPolicy.headersAfterProbeRedirect(
            headers,
            java.net.URL("https://provider.example/stream"),
            java.net.URL("https://provider.example/redirected")
        )
        assertEquals(headers, result)
    }

    @Test
    fun mediaProbeDoesNotRestoreCredentialsAfterCrossOriginRedirectChain() {
        val original = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "User-Agent" to "SMflix"
        )
        val firstHop = RemoteHttpPolicy.headersAfterProbeRedirect(
            original,
            java.net.URL("https://provider.example/stream"),
            java.net.URL("https://cdn.example/stream")
        )
        val secondHop = RemoteHttpPolicy.headersAfterProbeRedirect(
            firstHop,
            java.net.URL("https://cdn.example/stream"),
            java.net.URL("https://edge.example/stream")
        )
        assertEquals(mapOf("User-Agent" to "SMflix"), secondHop)
    }

}

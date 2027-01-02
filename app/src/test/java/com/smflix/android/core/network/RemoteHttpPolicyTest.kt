package com.smflix.android.core.network

import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteHttpPolicyTest {
    @Test fun rejectsNonHttpSchemesBeforeOpeningAConnection() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("file:///tmp/provider.json")
        }
    }

    @Test fun rejectsEmbeddedUrlCredentials() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("https://user:secret@8.8.8.8/provider.json")
        }
    }

    @Test fun rejectsLoopbackTargets() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://127.0.0.1/provider.json")
        }
    }

    @Test fun rejectsIpv6UniqueLocalAddresses() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://[fc00::1]/provider.json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://[fd12:3456::1]/provider.json")
        }
    }

    @Test fun rejectsIpv4SharedAddressSpace() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://100.64.0.1/provider.json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.validatePublicHttpUrl("http://100.127.255.254/provider.json")
        }
    }


    @Test fun rejectsIpv6DocumentationAndSpecialPurposeRanges() {
        listOf(
            "2001:db8::1",       // Documentation
            "2001:2::1",         // Benchmarking
            "2001:10::1",        // ORCHID
            "2001:20::1",        // ORCHIDv2
            "3fff::1",           // Documentation
            "100::1"             // Discard-only
        ).forEach { address ->
            assertEquals("Expected $address to be rejected", true,
                RemoteHttpPolicy.isDisallowedAddress(InetAddress.getByName(address)))
        }
    }

    @Test fun allowsOrdinaryPublicIpv6Address() {
        assertEquals(false,
            RemoteHttpPolicy.isDisallowedAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }

    @Test fun allowsPublicIpv4Address() {
        assertEquals(false, RemoteHttpPolicy.isDisallowedAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test fun connectionTimeDnsResolutionRejectsChangedPrivateAnswer() {
        var lookupCount = 0
        val lookup: (String) -> Array<InetAddress> = {
            lookupCount++
            if (lookupCount == 1) {
                arrayOf(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)))
            } else {
                arrayOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
            }
        }
        RemoteHttpPolicy.resolvePublicAddresses("provider.example", lookup)
        val dns = RemoteHttpPolicy.createPublicDns(lookup)
        assertThrows(IllegalArgumentException::class.java) { dns.lookup("provider.example") }
        assertEquals(2, lookupCount)
    }

    @Test fun connectionTimeDnsRejectsMixedPublicAndPrivateAnswers() {
        val dns = RemoteHttpPolicy.createPublicDns {
            arrayOf(
                InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)),
                InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5))
            )
        }
        assertThrows(IllegalArgumentException::class.java) { dns.lookup("provider.example") }
    }

    @Test fun boundedReaderAcceptsPayloadAtLimitAndPreservesUtf8() {
        val value = RemoteHttpPolicy.readLimited(
            ByteArrayInputStream("café".toByteArray(Charsets.UTF_8)), 5, "too large"
        )
        assertEquals("café", value)
    }

    @Test fun boundedReaderRejectsPayloadOverLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.readLimited(ByteArrayInputStream("12345".toByteArray()), 4, "payload cap exceeded")
        }
    }

    @Test fun boundedReaderRejectsMultibytePayloadByActualUtf8ByteCount() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.readLimited(ByteArrayInputStream("éé".toByteArray(Charsets.UTF_8)), 3, "payload cap exceeded")
        }
    }

    @Test fun boundedByteReaderPreservesArbitraryBinaryPayloadExactly() {
        val payload = byteArrayOf(0, 0xff.toByte(), 0xc3.toByte(), 0x28, 0x80.toByte(), 0x7f)
        val actual = RemoteHttpPolicy.readLimitedBytes(ByteArrayInputStream(payload), payload.size, "too large")
        assertEquals(payload.toList(), actual.toList())
    }

    @Test fun boundedByteReaderRejectsPayloadOverLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            RemoteHttpPolicy.readLimitedBytes(ByteArrayInputStream(byteArrayOf(1, 2, 3)), 2, "binary cap exceeded")
        }
    }

    @Test fun bytePrefixReaderReturnsOnlyRequestedPrefix() {
        val value = RemoteHttpPolicy.readBytePrefix(ByteArrayInputStream("0123456789".toByteArray()), 4)
        assertEquals("0123", value.toString(Charsets.UTF_8))
    }

    @Test fun bytePrefixReaderReturnsEmptyForEmptyStream() {
        val value = RemoteHttpPolicy.readBytePrefix(ByteArrayInputStream(byteArrayOf()), 8)
        assertEquals(0, value.size)
    }

    @Test fun postBodyIsEncodedAsExactUtf8Bytes() {
        val body = """{"query":"café 東京"}"""
        assertEquals(body, RemoteHttpPolicy.encodePostBody(body).toString(Charsets.UTF_8))
    }

    @Test fun binaryPostResponseCanPreserveArbitraryBytes() {
        val payload = byteArrayOf(0, 0xff.toByte(), 0xc3.toByte(), 0x28, 0x80.toByte(), 0x7f)
        val response = RemoteHttpPolicy.ByteResponse(200, payload)
        assertEquals(payload.toList(), response.body.toList())
    }

    @Test fun getFollowsOnlyStandardRedirectStatusesAndNotNotModified() {
        listOf(301, 302, 303, 307, 308).forEach { status ->
            assertEquals("HTTP $status should redirect", true,
                RemoteHttpPolicy.shouldFollowGetRedirect(status))
        }
        listOf(300, 304, 305, 306, 400, 404, 500).forEach { status ->
            assertEquals("HTTP $status should not redirect", false,
                RemoteHttpPolicy.shouldFollowGetRedirect(status))
        }
    }

    @Test fun postFollowsOnlyMethodPreservingRedirects() {
        assertEquals(true, RemoteHttpPolicy.shouldFollowPostRedirect(307))
        assertEquals(true, RemoteHttpPolicy.shouldFollowPostRedirect(308))
        assertEquals(false, RemoteHttpPolicy.shouldFollowPostRedirect(301))
        assertEquals(false, RemoteHttpPolicy.shouldFollowPostRedirect(302))
        assertEquals(false, RemoteHttpPolicy.shouldFollowPostRedirect(303))
    }

    @Test fun postRedirectPolicyRejectsCrossOriginCredentialForwarding() {
        assertEquals(false, RemoteHttpPolicy.sameOriginRedirectAllowed(
            URL("https://api.example/graphql"), URL("https://cdn.example/graphql")
        ))
    }

    @Test fun sameOriginRedirectPolicyAllowsCaseInsensitiveHostAndDefaultPortMatch() {
        assertEquals(true, RemoteHttpPolicy.sameOriginRedirectAllowed(
            URL("https://Example.com/path"), URL("https://example.COM:443/next")
        ))
    }

    @Test fun sameOriginRedirectPolicyRejectsDifferentHost() {
        assertEquals(false, RemoteHttpPolicy.sameOriginRedirectAllowed(
            URL("https://provider.example/path"), URL("https://cdn.example/next")
        ))
    }

    @Test fun sameOriginRedirectPolicyRejectsPortChanges() {
        assertEquals(false, RemoteHttpPolicy.sameOriginRedirectAllowed(
            URL("https://provider.example/path"), URL("https://provider.example:8443/next")
        ))
    }

    @Test fun sameOriginRedirectPolicyRejectsHttpsDowngrade() {
        assertEquals(false, RemoteHttpPolicy.sameOriginRedirectAllowed(
            URL("https://provider.example/path"), URL("http://provider.example/next")
        ))
    }

    @Test fun mediaRedirectKeepsRangeButDropsProviderCredentials() {
        val headers = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "X-Provider-Token" to "secret-token",
            "Range" to "bytes=100-199",
            "Accept-Encoding" to "identity",
            "User-Agent" to "SMflix"
        )
        val result = RemoteHttpPolicy.headersAfterMediaRedirect(
            headers, URL("https://provider.example/master.m3u8"), URL("https://cdn.example/segment.ts")
        )
        assertEquals(
            mapOf("Range" to "bytes=100-199", "Accept-Encoding" to "identity", "User-Agent" to "SMflix"),
            result
        )
    }

    @Test fun mediaSameOriginRedirectPreservesProviderHeaders() {
        val headers = mapOf("Authorization" to "Bearer secret", "Range" to "bytes=0-99")
        assertEquals(headers, RemoteHttpPolicy.headersAfterMediaRedirect(
            headers, URL("https://provider.example/a"), URL("https://provider.example/b")
        ))
    }

    @Test fun mediaProbeCrossOriginRedirectDropsCredentialsAndUnknownCustomHeaders() {
        val headers = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "X-Api-Key" to "secret-key",
            "X-Provider-Token" to "secret-token",
            "User-Agent" to "SMflix",
            "Referer" to "https://provider.example/path?token=secret",
            "Accept-Language" to "en"
        )
        val result = RemoteHttpPolicy.headersAfterProbeRedirect(
            headers, URL("https://provider.example/stream"), URL("https://cdn.example/stream")
        )
        assertEquals(mapOf("User-Agent" to "SMflix", "Accept-Language" to "en"), result)
    }

    @Test fun mediaProbeSameOriginRedirectPreservesAllHeaders() {
        val headers = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "X-Provider-Token" to "secret-token"
        )
        val result = RemoteHttpPolicy.headersAfterProbeRedirect(
            headers, URL("https://provider.example/stream"), URL("https://provider.example/redirected")
        )
        assertEquals(headers, result)
    }

    @Test fun mediaProbeDoesNotRestoreCredentialsAfterCrossOriginRedirectChain() {
        val original = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "User-Agent" to "SMflix"
        )
        val firstHop = RemoteHttpPolicy.headersAfterProbeRedirect(
            original, URL("https://provider.example/stream"), URL("https://cdn.example/stream")
        )
        val secondHop = RemoteHttpPolicy.headersAfterProbeRedirect(
            firstHop, URL("https://cdn.example/stream"), URL("https://edge.example/stream")
        )
        assertEquals(mapOf("User-Agent" to "SMflix"), secondHop)
    }

    @Test fun rejectsIpv4MappedIpv6PrivateNetworkAddresses() {
        val mappedPrivate = InetAddress.getByAddress(
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 10, 1, 2, 3)
        )
        assertEquals(true, RemoteHttpPolicy.isDisallowedAddress(mappedPrivate))
    }

    @Test fun rejectsIpv4MappedIpv6Loopback() {
        val mappedLoopback = InetAddress.getByAddress(
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 127, 0, 0, 1)
        )
        assertEquals(true, RemoteHttpPolicy.isDisallowedAddress(mappedLoopback))
    }
    @Test fun getRedirectCrossOriginDropsCredentialsAndUnknownCustomHeaders() {
        val headers = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "X-Api-Key" to "secret-key",
            "X-Provider-Token" to "secret-token",
            "X-Custom-Header" to "private-value",
            "Referer" to "https://provider.example/path?token=secret",
            "Accept" to "application/json",
            "Accept-Language" to "en",
            "User-Agent" to "SMflix"
        )
        val result = RemoteHttpPolicy.headersAfterGetRedirect(
            headers, URL("https://provider.example/api"), URL("https://cdn.example/api")
        )
        assertEquals(
            mapOf(
                "Accept" to "application/json",
                "Accept-Language" to "en",
                "User-Agent" to "SMflix"
            ),
            result
        )
    }

    @Test fun getRedirectSameOriginPreservesAllHeaders() {
        val headers = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "X-Provider-Token" to "secret-token",
            "X-Custom-Header" to "private-value"
        )
        val result = RemoteHttpPolicy.headersAfterGetRedirect(
            headers, URL("https://provider.example/api"), URL("https://provider.example/v2/api")
        )
        assertEquals(headers, result)
    }

    @Test fun getRedirectChainCannotRestoreHeadersRemovedAtFirstCrossOriginHop() {
        val original = mapOf(
            "Authorization" to "Bearer secret",
            "Cookie" to "session=secret",
            "X-Provider-Token" to "secret-token",
            "Accept" to "application/json",
            "User-Agent" to "SMflix"
        )
        val firstHop = RemoteHttpPolicy.headersAfterGetRedirect(
            original, URL("https://provider.example/api"), URL("https://cdn.example/api")
        )
        val secondHop = RemoteHttpPolicy.headersAfterGetRedirect(
            firstHop, URL("https://cdn.example/api"), URL("https://edge.example/api")
        )
        assertEquals(
            mapOf("Accept" to "application/json", "User-Agent" to "SMflix"),
            secondHop
        )
    }


    @Test fun mediaRangeHeaderHandlesOpenEndedAndFiniteRanges() {
        assertEquals(null, MediaRequestPolicy.buildRangeHeader(0L, -1L))
        assertEquals("bytes=0-99", MediaRequestPolicy.buildRangeHeader(0L, 100L))
        assertEquals("bytes=128-", MediaRequestPolicy.buildRangeHeader(128L, -1L))
        assertEquals("bytes=128-227", MediaRequestPolicy.buildRangeHeader(128L, 100L))
    }

    @Test fun mediaRangeHeaderRejectsZeroLengthAndNegativePosition() {
        assertThrows(IllegalArgumentException::class.java) {
            MediaRequestPolicy.buildRangeHeader(10L, 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MediaRequestPolicy.buildRangeHeader(-1L, 10L)
        }
    }

    @Test fun mediaRangeHeaderRejectsLongOverflow() {
        assertThrows(java.io.IOException::class.java) {
            MediaRequestPolicy.buildRangeHeader(Long.MAX_VALUE, 2L)
        }
    }

    @Test fun mediaRemainingBytesHonorsRequestedLengthAndServerRangeBehavior() {
        assertEquals(100L, MediaRequestPolicy.remainingBytes(500L, 100L, false, 200L))
        assertEquals(300L, MediaRequestPolicy.remainingBytes(500L, -1L, true, 200L))
        assertEquals(100L, MediaRequestPolicy.remainingBytes(100L, -1L, false, 200L))
        assertEquals(-1L, MediaRequestPolicy.remainingBytes(-1L, -1L, false, 0L))
        // A valid 206 may return fewer bytes than requested when the resource ends.
        assertEquals(40L, MediaRequestPolicy.remainingBytes(40L, 100L, false, 960L))
        // If Range is ignored, only bytes after the local skip are available.
        assertEquals(40L, MediaRequestPolicy.remainingBytes(1000L, 100L, true, 960L))
        // Unknown response length still relies on the requested finite cap.
        assertEquals(100L, MediaRequestPolicy.remainingBytes(-1L, 100L, false, 0L))
    }

    @Test fun zeroLengthMediaRequestHasNoRemainingBytes() {
        assertEquals(0L, MediaRequestPolicy.remainingBytes(500L, 0L, false, 0L))
    }


}

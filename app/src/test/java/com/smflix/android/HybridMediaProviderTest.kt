package com.smflix.android

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridMediaProviderTest {
    @Test fun manifestPathWinsOverRepositoryLikePayload() {
        val payload = JSONObject()
            .put("id", "org.example.addon")
            .put("resources", JSONArray().put("stream"))
            .put("plugins", JSONArray())
        assertEquals(
            ExtensionFormat.MANIFEST,
            ExtensionFormatDetector.detect("https://example.org/manifest.json", payload)
        )
    }

    @Test fun manifestShapeWinsEvenWhenUrlLooksLikeRepository() {
        val payload = JSONObject()
            .put("id", "org.example.addon")
            .put("resources", JSONArray().put("stream"))
            .put("providers", JSONArray())
        assertEquals(
            ExtensionFormat.MANIFEST,
            ExtensionFormatDetector.detect("https://example.org/repo.json", payload)
        )
    }

    @Test fun repositoryAndJavascriptFormatsAreRecognized() {
        assertEquals(
            ExtensionFormat.REPOSITORY,
            ExtensionFormatDetector.detect(
                "https://example.org/repo.json",
                JSONObject().put("plugins", JSONArray().put(JSONObject().put("url", "addon.json")))
            )
        )
        assertEquals(
            ExtensionFormat.JAVASCRIPT,
            ExtensionFormatDetector.detect("https://example.org/provider.mjs")
        )
    }

    @Test fun manifestAndQuarantinedJavascriptProvidersCanBeEnabledButPackagesCannot() {
        assertTrue(ExtensionEngine.isUserEnableable(ExtensionEngine.Format.MANIFEST))
        assertTrue(ExtensionEngine.isUserEnableable(ExtensionEngine.Format.JS_QUARANTINED))
        assertFalse(ExtensionEngine.isUserEnableable(ExtensionEngine.Format.PACKAGE_QUARANTINED))
    }

    @Test fun repeatedProviderFailuresAutoPauseTheMatchingProviderId() {
        val original = ExtensionEngine.exportBackup()
        try {
            val provider = JSONObject()
                .put("id", "auto-pause-regression")
                .put("name", "Auto pause regression")
                .put("version", "1.0.0")
                .put("url", "https://provider.example/manifest.json")
                .put("format", "MANIFEST")
                .put("enabled", true)
                .put("priority", 0)
                .put("categories", JSONArray().put("STREAMS"))
            ExtensionEngine.importBackup(
                JSONObject()
                    .put("schemaVersion", 1)
                    .put("safeMode", false)
                    .put("providers", JSONArray().put(provider))
            )

            repeat(5) {
                UniversalProviderEngine.record("auto-pause-regression", false, 10L, "test failure")
            }

            val installed = ExtensionEngine.state().providers
                .first { it.id == "auto-pause-regression" }
            assertFalse("Provider must be disabled after five consecutive failures", installed.enabled)
            assertEquals(ExtensionEngine.Health.PAUSED, installed.health)
        } finally {
            ExtensionEngine.importBackup(original)
        }
    }

    @Test fun nestedRepositoryIndexIsDetectedByFormatDetector() {
        val payload = JSONObject().put("data", JSONObject().put("packages",
            JSONArray().put(JSONObject().put("id", "nested").put("url", "provider.json"))
        ))
        assertEquals(
            ExtensionFormat.REPOSITORY,
            ExtensionFormatDetector.detect("https://example.org/extensions.json", payload)
        )
    }

    @Test fun routerPropagatesCallerCancellationInsteadOfTreatingItAsFallback() = runBlocking {
        val provider = FakeProvider("waiting", 0)
        val router = MediaProviderRouter({ listOf(provider) }, timeoutMs = 5_000)
        val job = launch {
            router.firstSuccessful("catalog") {
                delay(10_000)
                "should-not-return"
            }
        }
        delay(30)
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
    }

    @Test fun repositoryIndexReadsNestedDataArrays() {
        val entries = ExtensionEngine.repositoryEntries(
            JSONObject().put("data", JSONObject().put("packages",
                JSONArray().put(JSONObject().put("id", "one").put("url", "one.json"))
                    .put(JSONObject().put("id", "two").put("url", "two.json"))
            ))
        )
        assertEquals(2, entries.length())
        assertEquals("one", entries.getJSONObject(0).getString("id"))
        assertEquals("two", entries.getJSONObject(1).getString("id"))
    }

    @Test fun repositoryIndexPrefersTopLevelSupportedArray() {
        val topLevel = JSONArray().put(JSONObject().put("id", "top"))
        val nested = JSONArray().put(JSONObject().put("id", "nested"))
        val entries = ExtensionEngine.repositoryEntries(
            JSONObject().put("plugins", topLevel)
                .put("data", JSONObject().put("packages", nested))
        )
        assertEquals("top", entries.getJSONObject(0).getString("id"))
    }

    @Test fun repositoryIndexSupportsEveryDocumentedTopLevelAndNestedArrayKey() {
        val keys = listOf("plugins", "providers", "addons", "extensions", "items", "sources", "packages")
        keys.forEach { key ->
            val entry = JSONObject().put("id", key)
            val topLevel = ExtensionEngine.repositoryEntries(JSONObject().put(key, JSONArray().put(entry)))
            assertEquals("Top-level key $key should be recognized", key, topLevel.optJSONObject(0)?.optString("id"))

            val nested = ExtensionEngine.repositoryEntries(
                JSONObject().put("data", JSONObject().put(key, JSONArray().put(entry)))
            )
            assertEquals("Nested data.$key should be recognized", key, nested.optJSONObject(0)?.optString("id"))
        }
    }

    @Test fun repositoryIndexPreservesStringUrlEntriesForLaterNormalization() {
        val entries = ExtensionEngine.repositoryEntries(
            JSONObject().put("plugins", JSONArray().put("providers/one.json"))
        )
        assertEquals(1, entries.length())
        assertEquals("providers/one.json", entries.optString(0))
    }

    @Test fun repositoryIndexReturnsEmptyArrayForUnsupportedShape() {
        assertEquals(0, ExtensionEngine.repositoryEntries(JSONObject().put("name", "not a repo")).length())
    }

    @Test fun catalogNormalizationPreservesDescriptionAndBackground() {
        val item = ExtensionEngine.normalizeCatalog(
            JSONObject().put("id", "tt123").put("name", "Example")
                .put("overview", "A sample synopsis")
                .put("fanart", "https://cdn.example/backdrop.jpg")
        )
        assertEquals("A sample synopsis", item.description)
        assertEquals("https://cdn.example/backdrop.jpg", item.background)
    }

    @Test fun mimeResolverHandlesCommonMediaProtocols() {
        assertEquals(StreamMime.DASH, StreamMime.resolve("https://cdn.example/video.mpd"))
        assertEquals(StreamMime.HLS, StreamMime.resolve("https://cdn.example/master.m3u8?token=x"))
        assertEquals(StreamMime.MP4, StreamMime.resolve("https://cdn.example/video.mp4"))
        assertEquals(StreamMime.MATROSKA, StreamMime.resolve("https://cdn.example/video.mkv"))
        assertEquals(StreamMime.HLS, StreamMime.resolve("https://cdn.example/video", "application/x-mpegURL"))
    }

    @Test fun invalidUnitAndNonHttpUrlsAreRejected() {
        assertFalse(runCatching { validatePlayableStreamUrl("kotlin.Unit") }.isSuccess)
        assertFalse(runCatching { validatePlayableStreamUrl("file:///tmp/video.mp4") }.isSuccess)
        assertTrue(validatePlayableStreamUrl("https://cdn.example/video.mp4").startsWith("https://"))
    }

    @Test fun playbackUrlsRejectEmbeddedCredentials() {
        assertFalse(
            "Credentials must not be accepted in provider-controlled playback URLs",
            runCatching { validatePlayableStreamUrl("https://user:secret@cdn.example/video.m3u8") }.isSuccess
        )
    }

    @Test fun sandboxIpcRoundTripsOnlyVersionedBoundedRequests() {
        val request = SandboxIpcRequest(
            requestId = 42L,
            operation = SandboxIpcProtocol.OP_STREAMS,
            pluginId = "sample.plugin",
            pluginUrl = "https://plugins.example/provider.js",
            script = "export default {}",
            argumentsJson = """{"id":"tt123"}"""
        )
        val decoded = SandboxIpcProtocol.decodeRequest(SandboxIpcProtocol.encode(request))
        assertEquals(request, decoded)
        assertEquals(SandboxIpcProtocol.sha256(request.script), decoded.scriptSha256)
    }

    @Test fun sandboxIpcRejectsUnknownOperationsAndNonHttpsPluginUrls() {
        val base = SandboxIpcRequest(
            requestId = 7L,
            operation = SandboxIpcProtocol.OP_CATALOG,
            pluginId = "sample.plugin",
            pluginUrl = "https://plugins.example/provider.js",
            script = "export default {}",
            argumentsJson = "{}"
        )
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(operation = "arbitraryHostCall"))
        }.isSuccess)
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(pluginUrl = "http://plugins.example/provider.js"))
        }.isSuccess)
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(pluginUrl = "https://user:pass@plugins.example/provider.js"))
        }.isSuccess)
    }

    @Test fun sandboxIpcRejectsOversizedScriptArgumentsAndResults() {
        val base = SandboxIpcRequest(
            requestId = 8L,
            operation = SandboxIpcProtocol.OP_SEARCH,
            pluginId = "sample.plugin",
            pluginUrl = "https://plugins.example/provider.js",
            script = "x",
            argumentsJson = "{}"
        )
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(script = "x".repeat(SandboxIpcProtocol.MAX_SCRIPT_CHARS + 1)))
        }.isSuccess)
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(argumentsJson = "x".repeat(SandboxIpcProtocol.MAX_ARGUMENTS_CHARS + 1)))
        }.isSuccess)
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(SandboxIpcResponse(
                requestId = 8L,
                ok = true,
                resultJson = "x".repeat(SandboxIpcProtocol.MAX_RESULT_CHARS + 1)
            ))
        }.isSuccess)
    }

    @Test fun sandboxIpcEnforcesUtf8ByteLimitsNotOnlyCharacterCounts() {
        val base = SandboxIpcRequest(
            requestId = 81L,
            operation = SandboxIpcProtocol.OP_SEARCH,
            pluginId = "sample.plugin",
            pluginUrl = "https://plugins.example/provider.js",
            script = "x",
            argumentsJson = "{}"
        )
        val multiByteScript = "界".repeat(SandboxIpcProtocol.MAX_SCRIPT_BYTES / 3 + 1)
        assertTrue(multiByteScript.length < SandboxIpcProtocol.MAX_SCRIPT_CHARS)
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(script = multiByteScript))
        }.isSuccess)

        val multiByteArguments = JSONObject().put(
            "q",
            "界".repeat(SandboxIpcProtocol.MAX_ARGUMENTS_BYTES / 3 + 1)
        ).toString()
        assertTrue(multiByteArguments.length < SandboxIpcProtocol.MAX_ARGUMENTS_CHARS)
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(argumentsJson = multiByteArguments))
        }.isSuccess)
    }

    @Test fun sandboxIpcRejectsMalformedArgumentsAndPrivatePluginHosts() {
        val base = SandboxIpcRequest(
            requestId = 82L,
            operation = SandboxIpcProtocol.OP_SEARCH,
            pluginId = "sample.plugin",
            pluginUrl = "https://plugins.example/provider.js",
            script = "export default {}",
            argumentsJson = "{}"
        )
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(argumentsJson = "{not-json"))
        }.isSuccess)
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(pluginUrl = "https://127.0.0.1/provider.js"))
        }.isSuccess)
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(base.copy(pluginUrl = "https://localhost/provider.js"))
        }.isSuccess)
    }

    @Test fun sandboxIpcRejectsTamperedPluginScriptDigest() {
        val request = SandboxIpcRequest(
            requestId = 91L,
            operation = SandboxIpcProtocol.OP_SEARCH,
            pluginId = "sample.plugin",
            pluginUrl = "https://plugins.example/provider.js",
            script = "export default {}",
            argumentsJson = "{}"
        )
        assertFalse(runCatching {
            SandboxIpcProtocol.encode(request.copy(scriptSha256 = "0".repeat(64)))
        }.isSuccess)
    }

    @Test fun sandboxIpcRejectsProtocolVersionMismatch() {
        val invalid = """{"version":99,"requestId":1,"operation":"catalog","pluginId":"p","pluginUrl":"https://plugins.example/p.js","script":"x","argumentsJson":"{}"}"""
        assertFalse(runCatching { SandboxIpcProtocol.decodeRequest(invalid) }.isSuccess)
    }

    @Test fun sandboxIpcDecodesCorrelatedEngineUnavailableResponse() {
        val raw = SandboxIpcProtocol.encode(
            SandboxIpcResponse(
                requestId = 42L,
                ok = false,
                errorCode = IsolatedJsSandboxService.ERROR_ENGINE_UNAVAILABLE,
                errorMessage = "Runtime remains disabled"
            )
        )
        val decoded = SandboxIpcProtocol.decodeResponse(raw, 42L)
        assertEquals(42L, decoded.requestId)
        assertFalse(decoded.ok)
        assertEquals(IsolatedJsSandboxService.ERROR_ENGINE_UNAVAILABLE, decoded.errorCode)
    }

    @Test fun sandboxIpcRejectsMismatchedResponseIdsAndOversizedResponse() {
        val raw = SandboxIpcProtocol.encode(SandboxIpcResponse(requestId = 12L, ok = true, resultJson = "{}"))
        assertFalse(runCatching { SandboxIpcProtocol.decodeResponse(raw, 13L) }.isSuccess)
        assertFalse(runCatching {
            SandboxIpcProtocol.decodeResponse(
                """{"version":1,"requestId":12,"ok":true,"resultJson":"${"x".repeat(SandboxIpcProtocol.MAX_RESULT_CHARS + 1)}"}""",
                12L
            )
        }.isSuccess)
    }

    @Test fun externalSubtitlesMustShareThePlaybackOrigin() {
        assertTrue(isSameOriginSubtitleUrl(
            "https://cdn.example/video.m3u8",
            "https://cdn.example/subtitles/en.vtt"
        ))
        assertTrue(isSameOriginSubtitleUrl(
            "https://cdn.example:443/video.m3u8",
            "https://cdn.example/subtitles/en.vtt"
        ))
        assertFalse(isSameOriginSubtitleUrl(
            "https://cdn.example/video.m3u8",
            "https://subtitles.example/en.vtt"
        ))
        assertFalse(isSameOriginSubtitleUrl(
            "https://cdn.example/video.m3u8",
            "http://cdn.example/en.vtt"
        ))
        assertFalse(isSameOriginSubtitleUrl(
            "https://cdn.example/video.m3u8",
            "https://user:secret@cdn.example/en.vtt"
        ))
    }

    @Test fun routerFallsBackInPriorityOrder() = runBlocking {
        val first = FakeProvider("first", 0)
        val second = FakeProvider("second", 1)
        val attempts = mutableListOf<ProviderAttempt>()
        val router = MediaProviderRouter({ listOf(second, first) }, onAttempt = { attempts.add(it) })
        val result = router.firstSuccessful("catalog") { provider ->
            if (provider.providerId == "first") null else "ok"
        }
        assertEquals("ok", result)
        assertEquals(listOf("first", "second"), attempts.map { it.providerId })
        assertTrue(attempts.all { it.success || it.reason == "Empty catalog response" })
    }

    @Test fun routerTimesOutAndContinuesToNextProvider() = runBlocking {
        val slow = FakeProvider("slow", 0)
        val fast = FakeProvider("fast", 1)
        val router = MediaProviderRouter({ listOf(slow, fast) }, timeoutMs = 20)
        val result = router.firstSuccessful("search") { provider ->
            if (provider.providerId == "slow") {
                delay(100)
                "late"
            } else "fallback"
        }
        assertEquals("fallback", result)
    }

    @Test fun semanticVersionComparisonHandlesPrereleasesAndBuildMetadata() {
        assertTrue(ExtensionEngine.compareVersions("1.0.0-beta", "1.0.0") < 0)
        assertTrue(ExtensionEngine.compareVersions("1.0.0-alpha.2", "1.0.0-alpha.10") < 0)
        assertTrue(ExtensionEngine.compareVersions("v2.0.0", "1.9.99") > 0)
        assertEquals(0, ExtensionEngine.compareVersions("1.2.3+build.7", "1.2.3+build.8"))
    }

    @Test fun semanticVersionComparisonDoesNotOverflowLargeComponents() {
        assertTrue(
            ExtensionEngine.compareVersions("999999999999999999999.0.0", "999999999999999999998.9.9") > 0
        )
    }

    @Test fun malformedVersionLabelsUseStableDeterministicOrdering() {
        assertTrue(ExtensionEngine.compareVersions("unknown", "v1.0.0") < 0)
        assertEquals(0, ExtensionEngine.compareVersions("unknown", "UNKNOWN"))
    }

    @Test fun acceptedStreamCandidateIsRecordedWithoutChangingHealthCounters() {
        UniversalProviderEngine.clearDiagnostics()
        val before = UniversalProviderEngine.health("accepted-candidate-test")
        UniversalProviderEngine.recordAttempt(
            "accepted-candidate-test", true, 24L, "Stream candidate accepted"
        )
        val after = UniversalProviderEngine.health("accepted-candidate-test")
        val diagnostic = UniversalProviderEngine.diagnostics().first()
        assertEquals(before, after)
        assertEquals("accepted-candidate-test", diagnostic.provider)
        assertEquals("SUCCESS", diagnostic.level)
        assertTrue(diagnostic.reason.contains("24ms"))
    }

    @Test fun streamCandidateDiagnosticsCaptureHttpStatusWithoutChangingHealthCounters() {
        UniversalProviderEngine.clearDiagnostics()
        val before = UniversalProviderEngine.health("candidate-diagnostic-test")
        UniversalProviderEngine.recordAttempt(
            "candidate-diagnostic-test", false, 37L, "HTTP 403: access denied", 403
        )
        val after = UniversalProviderEngine.health("candidate-diagnostic-test")
        val diagnostic = UniversalProviderEngine.diagnostics().first()
        assertEquals(before, after)
        assertEquals("candidate-diagnostic-test", diagnostic.provider)
        assertTrue(diagnostic.reason.contains("HTTP 403"))
        assertTrue(diagnostic.reason.contains("access denied"))
    }

    @Test fun sandboxHttpPolicyRequiresHttpsDefaultPortAndDnsHostnames() {
        assertTrue(SandboxHttpPolicy.validateTarget("https://media.example/video").asciiHost == "media.example")
        listOf(
            "http://media.example/video",
            "https://media.example:8443/video",
            "https://127.0.0.1/video",
            "https://localhost/video",
            "https://service.local/video",
            "https://user:pass@media.example/video",
            "https://media.example/video#fragment"
        ).forEach { candidate ->
            assertFalse("Must reject $candidate", runCatching {
                SandboxHttpPolicy.validateTarget(candidate)
            }.isSuccess)
        }
    }

    @Test fun sandboxHttpPolicyRejectsPrivateOrReservedDnsAnswers() {
        val target = SandboxHttpPolicy.validateTarget("https://media.example/video")
        val publicAddress = java.net.InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
        val privateAddresses = listOf(
            byteArrayOf(10, 0, 0, 1),
            byteArrayOf(127, 0, 0, 1),
            byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()),
            byteArrayOf(192.toByte(), 168.toByte(), 1, 1),
            byteArrayOf(100, 64, 0, 1)
        ).map { java.net.InetAddress.getByAddress(it) }

        SandboxHttpPolicy.validateResolvedTarget(target, listOf(publicAddress))
        privateAddresses.forEach { address ->
            assertFalse("Must reject $address", runCatching {
                SandboxHttpPolicy.validateResolvedTarget(target, listOf(address))
            }.isSuccess)
        }
        assertFalse("A mixed public/private DNS answer must fail closed", runCatching {
            SandboxHttpPolicy.validateResolvedTarget(target, listOf(publicAddress, privateAddresses.first()))
        }.isSuccess)
        assertFalse(runCatching {
            SandboxHttpPolicy.validateResolvedTarget(target, emptyList())
        }.isSuccess)
    }

    @Test fun sandboxHttpPolicyRejectsIpv6NonGlobalAndDocumentationRanges() {
        val target = SandboxHttpPolicy.validateTarget("https://media.example/video")
        val loopback = java.net.InetAddress.getByAddress(ByteArray(16).also { it[15] = 1 })
        val uniqueLocal = java.net.InetAddress.getByAddress(
            byteArrayOf(0xfc.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        )
        val documentation = java.net.InetAddress.getByAddress(
            byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        )
        val specialPurpose2001 = java.net.InetAddress.getByAddress(
            byteArrayOf(0x20, 0x01, 0x00, 0x02, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        )
        val documentation3fff = java.net.InetAddress.getByAddress(
            byteArrayOf(0x3f, 0xff.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1)
        )
        listOf(loopback, uniqueLocal, documentation, specialPurpose2001, documentation3fff).forEach { address ->
            assertFalse("Must reject $address", runCatching {
                SandboxHttpPolicy.validateResolvedTarget(target, listOf(address))
            }.isSuccess)
        }
    }

    @Test fun sandboxHttpPolicyRevalidatesEveryRedirectTarget() {
        val sameOrigin = SandboxHttpPolicy.validateRedirect(
            "https://media.example/path/video.m3u8",
            "../subtitles/en.vtt"
        )
        assertEquals("media.example", sameOrigin.asciiHost)
        assertFalse(runCatching {
            SandboxHttpPolicy.validateRedirect("https://media.example/video", "http://127.0.0.1/admin")
        }.isSuccess)
        assertFalse(runCatching {
            SandboxHttpPolicy.validateRedirect("https://media.example/video", "https://localhost/admin")
        }.isSuccess)
    }

    @Test fun sandboxHttpPolicyPublishesConservativeBrokerLimits() {
        assertEquals(5, SandboxHttpPolicy.MAX_REDIRECTS)
        assertEquals(2 * 1024 * 1024, SandboxHttpPolicy.MAX_RESPONSE_BYTES)
        assertEquals(256 * 1024, SandboxHttpPolicy.MAX_REQUEST_BODY_BYTES)
        assertEquals(16, SandboxHttpPolicy.MAX_HEADER_COUNT)
    }


    @Test fun sandboxHttpRequestPolicyAllowsOnlyBoundedGetAndPostRequests() {
        val get = SandboxHttpRequestPolicy.validate(
            SandboxHttpRequestPolicy.Request(
                url = "https://api.example/catalog",
                headers = mapOf("Accept" to "application/json", "Accept-Language" to "en")
            )
        )
        assertEquals("GET", get.method)
        assertEquals("api.example", get.target.asciiHost)

        val post = SandboxHttpRequestPolicy.validate(
            SandboxHttpRequestPolicy.Request(
                url = "https://api.example/search",
                method = "POST",
                headers = mapOf("Content-Type" to "application/json"),
                body = "{}".toByteArray()
            )
        )
        assertEquals("POST", post.method)
        assertEquals("application/json", post.headers["content-type"])
    }

    @Test fun sandboxHttpRequestPolicyRejectsUnsafeMethodsHeadersAndBodies() {
        val url = "https://api.example/request"
        val invalidRequests = listOf(
            SandboxHttpRequestPolicy.Request(url, method = "DELETE"),
            SandboxHttpRequestPolicy.Request(url, headers = mapOf("Authorization" to "Bearer secret")),
            SandboxHttpRequestPolicy.Request(url, headers = mapOf("Cookie" to "session=secret")),
            SandboxHttpRequestPolicy.Request(url, headers = mapOf("Host" to "internal.example")),
            SandboxHttpRequestPolicy.Request(url, headers = mapOf("Accept" to "application/json\r\nHost: localhost")),
            SandboxHttpRequestPolicy.Request(url, method = "GET", body = byteArrayOf(1)),
            SandboxHttpRequestPolicy.Request(url, method = "POST", body = byteArrayOf(1)),
            SandboxHttpRequestPolicy.Request(
                url, method = "POST",
                headers = mapOf("Content-Type" to "application/octet-stream"),
                body = byteArrayOf(1)
            ),
            SandboxHttpRequestPolicy.Request(
                url, method = "POST",
                headers = mapOf("Content-Type" to "application/json"),
                body = ByteArray(SandboxHttpPolicy.MAX_REQUEST_BODY_BYTES + 1)
            )
        )
        invalidRequests.forEach { request ->
            assertFalse("Must reject request: ${request.method} ${request.headers.keys}",
                runCatching { SandboxHttpRequestPolicy.validate(request) }.isSuccess)
        }
    }

    @Test fun sandboxHttpRequestPolicyRejectsTooManyAndDuplicateCaseInsensitiveHeaders() {
        val tooMany = (1..SandboxHttpPolicy.MAX_HEADER_COUNT + 1).associate { "X-Test-$it" to "v" }
        assertFalse(runCatching {
            SandboxHttpRequestPolicy.validate(
                SandboxHttpRequestPolicy.Request("https://api.example", headers = tooMany)
            )
        }.isSuccess)

        assertFalse(runCatching {
            SandboxHttpRequestPolicy.validate(
                SandboxHttpRequestPolicy.Request(
                    "https://api.example",
                    headers = linkedMapOf("Accept" to "application/json", "accept" to "text/plain")
                )
            )
        }.isSuccess)
    }

    @Test fun sandboxHttpRequestPolicyStripsContentTypeAcrossRedirectOrigins() {
        val current = "https://api.example/search"
        val next = SandboxHttpPolicy.validateRedirect(current, "https://cdn.example/result")
        val forwarded = SandboxHttpRequestPolicy.headersForRedirect(
            current,
            next,
            mapOf("accept" to "application/json", "content-type" to "application/json")
        )
        assertEquals(mapOf("accept" to "application/json"), forwarded)

        val sameOrigin = SandboxHttpPolicy.validateRedirect(current, "/next")
        val sameOriginHeaders = SandboxHttpRequestPolicy.headersForRedirect(
            current,
            sameOrigin,
            mapOf("accept" to "application/json", "content-type" to "application/json")
        )
        assertEquals(2, sameOriginHeaders.size)
    }

    @Test fun sandboxHttpRequestPolicyAcceptsOnlyExpectedResponseTypesAndBoundedBodies() {
        SandboxHttpRequestPolicy.validateResponse("application/json; charset=utf-8", 128)
        SandboxHttpRequestPolicy.validateResponse("text/html", 1024)
        assertFalse(runCatching {
            SandboxHttpRequestPolicy.validateResponse("text/html", SandboxHttpPolicy.MAX_RESPONSE_BYTES.toLong() + 1)
        }.isSuccess)
        assertFalse(runCatching {
            SandboxHttpRequestPolicy.validateResponse("image/png", 128)
        }.isSuccess)
        assertFalse(runCatching {
            SandboxHttpRequestPolicy.validateResponse(null, 128)
        }.isSuccess)
    }

    @Test fun sandboxDnsPinningResolvesOnceAndBuildsAddressBoundSocketTarget() {
        val publicAddress = java.net.InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
        var resolutionCalls = 0
        val pinned = SandboxDnsPinning.resolveAndPin(
            "https://media.example/video",
            SandboxDnsPinning.Resolver { host ->
                resolutionCalls += 1
                assertEquals("media.example", host)
                listOf(publicAddress)
            }
        )

        assertEquals(1, resolutionCalls)
        assertEquals(listOf(publicAddress), pinned.addresses)
        val socketAddress = pinned.socketAddressFor(publicAddress)
        assertEquals(publicAddress, socketAddress.address)
        assertEquals(443, socketAddress.port)
        assertTrue(socketAddress.isUnresolved.not())
    }

    @Test fun sandboxDnsPinningRejectsMixedPublicAndPrivateAnswers() {
        val publicAddress = java.net.InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
        val privateAddress = java.net.InetAddress.getByAddress(
            byteArrayOf(10, 1, 2, 3)
        )
        assertFalse(runCatching {
            SandboxDnsPinning.resolveAndPin(
                "https://media.example/video",
                SandboxDnsPinning.Resolver { listOf(publicAddress, privateAddress) }
            )
        }.isSuccess)
    }

    @Test fun sandboxDnsPinningCannotCreateSocketTargetForUnpinnedAddress() {
        val pinnedAddress = java.net.InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1))
        val otherAddress = java.net.InetAddress.getByAddress(byteArrayOf(8, 8, 4, 4))
        val pinned = SandboxDnsPinning.resolveAndPin(
            "https://media.example/video",
            SandboxDnsPinning.Resolver { listOf(pinnedAddress) }
        )
        assertFalse(runCatching { pinned.socketAddressFor(otherAddress) }.isSuccess)
    }

    @Test fun sandboxDnsPinningRejectsOversizedDnsAnswerSets() {
        val answers = (1..17).map { index ->
            java.net.InetAddress.getByAddress(
                byteArrayOf(8, 8, 4, index.toByte())
            )
        }
        assertFalse(runCatching {
            SandboxDnsPinning.resolveAndPin(
                "https://media.example/video",
                SandboxDnsPinning.Resolver { answers }
            )
        }.isSuccess)
    }

    private class FakeProvider(
        override val providerId: String,
        override val priority: Int
    ) : MediaProvider {
        override val displayName = providerId
        override val version = "1"
        override val enabled = true
        override suspend fun getCatalog(type: String, catalogId: String, page: Int) = emptyList<CatalogItem>()
        override suspend fun search(query: String) = emptyList<CatalogItem>()
        override suspend fun getMeta(id: String) = MediaMeta(id, id)
        override suspend fun getStreams(id: String) = emptyList<StreamSource>()
    }
}

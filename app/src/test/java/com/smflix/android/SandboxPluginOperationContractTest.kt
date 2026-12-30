package com.smflix.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SandboxPluginOperationContractTest {
    @Test fun roundTripsAllSupportedOperationCalls() {
        val cases = listOf(
            SandboxPluginOperationContract.Operation.CATALOG to JSONObject()
                .put("type", "movie").put("catalogId", "popular").put("page", 2),
            SandboxPluginOperationContract.Operation.SEARCH to JSONObject().put("query", "sample title"),
            SandboxPluginOperationContract.Operation.META to JSONObject().put("id", "movie:123"),
            SandboxPluginOperationContract.Operation.STREAMS to JSONObject().put("id", "movie:123")
        )
        cases.forEach { (operation, args) ->
            val decoded = SandboxPluginOperationContract.decodeCall(
                SandboxPluginOperationContract.encodeCall(operation, args)
            )
            assertEquals(operation, decoded.operation)
            assertEquals(args.toString(), decoded.arguments.toString())
        }
    }

    @Test fun rejectsUnknownOperationsAndMalformedArguments() {
        val unknown = """{"version":1,"operation":"filesystem","arguments":{}}"""
        assertFalse(runCatching { SandboxPluginOperationContract.decodeCall(unknown) }.isSuccess)

        val invalidPage = """{"version":1,"operation":"catalog","arguments":{"type":"movie","catalogId":"","page":-1}}"""
        assertFalse(runCatching { SandboxPluginOperationContract.decodeCall(invalidPage) }.isSuccess)

        val shortQuery = """{"version":1,"operation":"search","arguments":{"query":"x"}}"""
        assertFalse(runCatching { SandboxPluginOperationContract.decodeCall(shortQuery) }.isSuccess)
    }

    @Test fun enforcesRequestAndResultByteLimits() {
        val oversized = " ".repeat(SandboxPluginOperationContract.MAX_REQUEST_BYTES + 1)
        assertFalse(runCatching { SandboxPluginOperationContract.decodeCall(oversized) }.isSuccess)

        val largeResult = " ".repeat(SandboxPluginOperationContract.MAX_RESULT_BYTES + 1)
        assertFalse(runCatching {
            SandboxPluginOperationContract.decodeResult(
                SandboxPluginOperationContract.Operation.SEARCH, largeResult
            )
        }.isSuccess)
    }

    @Test fun validatesResultShapePerOperation() {
        val catalog = """{"version":1,"ok":true,"result":[{"id":"1","title":"Example"}]}"""
        val decoded = SandboxPluginOperationContract.decodeResult(
            SandboxPluginOperationContract.Operation.CATALOG, catalog
        ) as JSONArray
        assertEquals(1, decoded.length())

        val invalidMeta = """{"version":1,"ok":true,"result":[]}"""
        assertFalse(runCatching {
            SandboxPluginOperationContract.decodeResult(
                SandboxPluginOperationContract.Operation.META, invalidMeta
            )
        }.isSuccess)
    }

    @Test fun rejectsOversizedCatalogCollectionsAndFailedEnvelopes() {
        val items = JSONArray()
        repeat(SandboxPluginOperationContract.MAX_CATALOG_ITEMS + 1) {
            items.put(JSONObject().put("id", it.toString()))
        }
        val tooMany = JSONObject().put("version", 1).put("ok", true).put("result", items).toString()
        assertFalse(runCatching {
            SandboxPluginOperationContract.decodeResult(
                SandboxPluginOperationContract.Operation.SEARCH, tooMany
            )
        }.isSuccess)

        val failure = """{"version":1,"ok":false,"error":{"code":"PLUGIN_ERROR"}}"""
        assertFalse(runCatching {
            SandboxPluginOperationContract.decodeResult(
                SandboxPluginOperationContract.Operation.STREAMS, failure
            )
        }.isSuccess)
    }
}

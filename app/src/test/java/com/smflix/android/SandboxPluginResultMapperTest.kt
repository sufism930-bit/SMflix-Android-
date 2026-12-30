package com.smflix.android

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SandboxPluginResultMapperTest {
    @Test fun mapsCatalogAndMetadataIntoCommonModels() {
        val catalog = """{"version":1,"ok":true,"result":[{"id":"tt1","title":"Example","year":2024,"rating":8.2,"genres":["Drama"]}]}"""
        val items = SandboxPluginResultMapper.catalog(
            catalog, SandboxPluginOperationContract.Operation.CATALOG
        )
        assertEquals("tt1", items.single().id)
        assertEquals("Example", items.single().title)
        assertEquals(2024, items.single().year)
        assertEquals(listOf("Drama"), items.single().genres)

        val meta = """{"version":1,"ok":true,"result":{"id":"tt1","title":"Example","type":"movie"}}"""
        assertEquals("movie", SandboxPluginResultMapper.meta(meta).type)
    }

    @Test fun rejectsInvalidCatalogFieldsAndWrongOperation() {
        val missingTitle = """{"version":1,"ok":true,"result":[{"id":"tt1"}]}"""
        assertFalse(runCatching {
            SandboxPluginResultMapper.catalog(missingTitle, SandboxPluginOperationContract.Operation.SEARCH)
        }.isSuccess)
        assertFalse(runCatching {
            SandboxPluginResultMapper.catalog(
                """{"version":1,"ok":true,"result":[]}""",
                SandboxPluginOperationContract.Operation.META
            )
        }.isSuccess)
    }

    @Test fun rejectsUnsafeHeadersAndCrossOriginSubtitles() {
        val unsafeHeader = JSONObject()
            .put("version", 1).put("ok", true)
            .put("result", org.json.JSONArray().put(
                JSONObject().put("name", "Test").put("url", "https://media.example/video.mp4")
                    .put("headers", JSONObject().put("Host", "attacker.example"))
            )).toString()
        assertFalse(runCatching { SandboxPluginResultMapper.streams(unsafeHeader) }.isSuccess)

        val crossOrigin = JSONObject()
            .put("version", 1).put("ok", true)
            .put("result", org.json.JSONArray().put(
                JSONObject().put("name", "Test").put("url", "https://media.example/video.mp4")
                    .put("subtitles", org.json.JSONArray().put(
                        JSONObject().put("url", "https://captions.example/sub.vtt")
                    ))
            )).toString()
        assertFalse(runCatching { SandboxPluginResultMapper.streams(crossOrigin) }.isSuccess)
    }

    @Test fun mapsSameOriginSubtitleAndNormalizesMime() {
        val raw = JSONObject()
            .put("version", 1).put("ok", true)
            .put("result", org.json.JSONArray().put(
                JSONObject().put("name", "Main").put("url", "https://media.example/video.m3u8")
                    .put("subtitles", org.json.JSONArray().put(
                        JSONObject().put("url", "https://media.example/en.vtt")
                            .put("language", "en").put("label", "English")
                    ))
            )).toString()
        val stream = SandboxPluginResultMapper.streams(raw).single()
        assertEquals(StreamMime.HLS, stream.mimeType)
        assertEquals("en", stream.subtitles.single().language)
    }
}

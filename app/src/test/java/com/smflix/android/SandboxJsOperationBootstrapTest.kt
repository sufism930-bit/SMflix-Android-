package com.smflix.android

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxJsOperationBootstrapTest {
    @Test fun createsOperationBridgeAndUsesHostPortOnly() {
        val call = SandboxPluginOperationContract.encodeCall(
            SandboxPluginOperationContract.Operation.SEARCH,
            JSONObject().put("query", "space opera")
        )
        val code = SandboxJsOperationBootstrap.build(
            "globalThis.smflixPlugin = { search: async (args) => [{ id: 'x', title: args.query }] };",
            call
        )
        assertTrue(code.contains("android.getNamedPort(\"smflixHost\")"))
        assertTrue(code.contains("globalThis.fetch = async"))
        assertTrue(code.contains("globalThis.smflixPlugin"))
        assertTrue(code.indexOf("globalThis.fetch = async") < code.indexOf("globalThis.smflixPlugin"))
        assertTrue(code.contains("\"search\""))
        assertTrue(code.contains("HOST_REQUEST_FAILED"))
    }

    @Test fun rejectsInvalidOperationEnvelopeBeforeBuildingCode() {
        val invalid = """{"version":1,"operation":"eval","arguments":{}}"""
        assertTrue(runCatching {
            SandboxJsOperationBootstrap.build("globalThis.smflixPlugin = {};", invalid)
        }.isFailure)
    }
}

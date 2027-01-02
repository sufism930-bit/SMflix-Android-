package com.smflix.android.plugins.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginExecutionPolicyTest {
    @Test
    fun executionRequiresUserEnabledPluginAndSafeModeOff() {
        PluginExecutionPolicy.requireExecutionAllowed(enabled = true, safeMode = false)
        assertThrows(IllegalArgumentException::class.java) {
            PluginExecutionPolicy.requireExecutionAllowed(enabled = false, safeMode = false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PluginExecutionPolicy.requireExecutionAllowed(enabled = true, safeMode = true)
        }
    }

    @Test
    fun scriptAndResultLimitsAreExplicit() {
        assertEquals(1_048_576, PluginExecutionPolicy.MAX_SCRIPT_BYTES)
        assertEquals(2_097_152, PluginExecutionPolicy.MAX_RESULT_BYTES)
        PluginExecutionPolicy.requireScriptWithinLimit("export const version = 1;")
        PluginExecutionPolicy.requireResultWithinLimit("""{"streams":[]}""")
    }

    @Test
    fun oversizedScriptIsRejectedBeforeExecution() {
        val oversized = "x".repeat(PluginExecutionPolicy.MAX_SCRIPT_BYTES + 1)
        assertThrows(IllegalArgumentException::class.java) {
            PluginExecutionPolicy.requireScriptWithinLimit(oversized)
        }
    }

    @Test
    fun oversizedResultAndRequestBodiesAreRejected() {
        val oversized = "x".repeat(PluginExecutionPolicy.MAX_RESULT_BYTES + 1)
        assertThrows(IllegalArgumentException::class.java) {
            PluginExecutionPolicy.requireResultWithinLimit(oversized)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PluginExecutionPolicy.requireRequestBodyWithinLimit(oversized)
        }
    }
}

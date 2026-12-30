package com.smflix.android

import androidx.javascriptengine.JavaScriptSandbox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidXJsSandboxFeaturePolicyTest {
    @Test
    fun rejectsRuntimeMissingAnyRequiredIsolationControl() {
        val supported = setOf(
            JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE,
            JavaScriptSandbox.JS_FEATURE_MESSAGE_PORTS,
            JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT,
            JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN
        )
        assertEquals(
            setOf(JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION),
            AndroidXJsSandboxFeaturePolicy.missingFeatures(supported::contains)
        )
    }

    @Test
    fun acceptsRuntimeOnlyWhenAllRequiredFeaturesArePresent() {
        assertTrue(
            AndroidXJsSandboxFeaturePolicy.missingFeatures { true }.isEmpty()
        )
    }
}

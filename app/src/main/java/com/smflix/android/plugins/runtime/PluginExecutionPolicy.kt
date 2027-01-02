package com.smflix.android.plugins.runtime

/**
 * Security limits shared by the isolated plugin runtime and its host bridges.
 *
 * This class deliberately does not execute code or perform network requests. Runtime
 * integration must call these checks before allocating a QuickJS context or exposing
 * any host capability.
 */
internal object PluginExecutionPolicy {
    const val MAX_SCRIPT_BYTES = 1 * 1024 * 1024
    const val MAX_RESULT_BYTES = 2 * 1024 * 1024
    const val MAX_REQUEST_BODY_BYTES = 2 * 1024 * 1024
    const val MAX_CONCURRENT_PLUGINS = 2
    const val EXECUTION_TIMEOUT_MS = 15_000L
    const val NETWORK_TIMEOUT_MS = 10_000
    const val MAX_REDIRECTS = 3

    fun requireExecutionAllowed(enabled: Boolean, safeMode: Boolean) {
        require(enabled) { "Plugin is disabled by the user" }
        require(!safeMode) { "Plugin execution is blocked while Safe Mode is enabled" }
    }

    fun requireScriptWithinLimit(source: String) {
        require(source.isNotBlank()) { "Plugin script is empty" }
        require(source.toByteArray(Charsets.UTF_8).size <= MAX_SCRIPT_BYTES) {
            "Plugin script exceeds the 1 MiB execution limit"
        }
    }

    fun requireResultWithinLimit(result: String) {
        require(result.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES) {
            "Plugin result exceeds the 2 MiB output limit"
        }
    }

    fun requireRequestBodyWithinLimit(body: String) {
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_REQUEST_BODY_BYTES) {
            "Plugin request body exceeds the 2 MiB limit"
        }
    }
}

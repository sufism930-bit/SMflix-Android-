package com.smflix.android

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Small, fail-closed execution foundation for publisher-verified plugin scripts.
 *
 * AndroidX JavaScriptEngine owns the isolated process. We intentionally do not nest
 * it inside IsolatedJsSandboxService (which is itself an isolated process).
 *
 * This lower-level evaluator is retained as a small isolated execution primitive.
 * The operation runner composes the host HTTP message-port session around verified
 * scripts; neither class is installed in the default provider graph. It accepts only
 * VerifiedSandboxPlugin, never raw downloaded code.
 */
internal class AndroidXJsSandboxExecutor(
    context: Context,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val heapLimitBytes: Long = DEFAULT_HEAP_LIMIT_BYTES
) {
    private val appContext = context.applicationContext

    init {
        require(timeoutMs in 1L..MAX_TIMEOUT_MS)
        require(heapLimitBytes in MIN_HEAP_LIMIT_BYTES..MAX_HEAP_LIMIT_BYTES)
    }

    /**
     * Executes only the exact script whose digest and publisher signature were
     * verified by SandboxPluginTrustVerifier. No Android Context, filesystem,
     * unrestricted fetch, or app Binder capability is exposed to JavaScript.
     *
     * The result is bounded. Timeout/cancellation closes the sandbox process,
     * which is the hard-stop fallback if isolate-level termination is unavailable.
     */
    suspend fun evaluateVerifiedScript(plugin: VerifiedSandboxPlugin): String =
        withTimeout(timeoutMs) {
            require(plugin.script.isNotBlank())
            require(plugin.script.toByteArray(Charsets.UTF_8).size <= SandboxIpcProtocol.MAX_SCRIPT_BYTES) {
                "Verified plugin script exceeds the runtime input limit"
            }
            check(JavaScriptSandbox.isSupported()) {
                "AndroidX JavaScript sandbox is not supported on this device"
            }

            val sandbox = awaitFuture(JavaScriptSandbox.createConnectedInstanceAsync(appContext)) { created ->
                // If cancellation wins the race with sandbox creation, do not leak its process.
                runCatching { created.close() }
            }
            try {
                val missing = AndroidXJsSandboxFeaturePolicy.missingFeatures { sandbox.isFeatureSupported(it) }
                check(missing.isEmpty()) {
                    "Required JavaScript sandbox features are unavailable: ${missing.joinToString()}"
                }

                val startup = IsolateStartupParameters().apply {
                    setMaxHeapSizeBytes(heapLimitBytes)
                    setMaxEvaluationReturnSizeBytes(MAX_RESULT_BYTES)
                }
                val isolate = sandbox.createIsolate(startup)
                try {
                    val result = awaitFuture(isolate.evaluateJavaScriptAsync(plugin.script))
                    require(result.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES) {
                        "JavaScript result exceeds the runtime output limit"
                    }
                    result
                } finally {
                    // Feature gate above guarantees isolate.close() interrupts evaluation.
                    runCatching { isolate.close() }
                }
            } finally {
                // Closing the sandbox terminates its dedicated isolated process.
                runCatching { sandbox.close() }
            }
        }

    private suspend fun <T> awaitFuture(
        future: ListenableFuture<T>,
        onLateValue: (T) -> Unit = {}
    ): T =
        suspendCancellableCoroutine { continuation ->
            future.addListener({
                try {
                    val value = future.get()
                    if (continuation.isActive) {
                        continuation.resume(value)
                    } else {
                        onLateValue(value)
                    }
                } catch (error: ExecutionException) {
                    if (continuation.isActive) continuation.resumeWithException(error.cause ?: error)
                } catch (error: Throwable) {
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }, DIRECT_EXECUTOR)
            continuation.invokeOnCancellation { future.cancel(true) }
        }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 8_000L
        const val MAX_TIMEOUT_MS = 15_000L
        const val DEFAULT_HEAP_LIMIT_BYTES = 32L * 1024L * 1024L
        const val MIN_HEAP_LIMIT_BYTES = 8L * 1024L * 1024L
        const val MAX_HEAP_LIMIT_BYTES = 64L * 1024L * 1024L
        const val MAX_RESULT_BYTES = 256 * 1024
        private val DIRECT_EXECUTOR = Executor { command -> command.run() }
    }
}

/** Pure feature gate, independently unit-testable without a device WebView runtime. */
internal object AndroidXJsSandboxFeaturePolicy {
    val requiredFeatures: Set<String> = setOf(
        JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE,
        JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION,
        JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT,
        JavaScriptSandbox.JS_FEATURE_MESSAGE_PORTS,
        JavaScriptSandbox.JS_FEATURE_PROMISE_RETURN
    )

    fun missingFeatures(isSupported: (String) -> Boolean): Set<String> =
        requiredFeatures.filterNot(isSupported).toSet()
}

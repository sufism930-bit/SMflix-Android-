package com.smflix.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Host-side IPC client. Its public entry point accepts only VerifiedSandboxPlugin,
 * which can be produced only by SandboxPluginTrustVerifier after checking an app-pinned key.
 *
 * The isolated service currently returns ENGINE_UNAVAILABLE; this client deliberately
 * does not imply that JavaScript execution is enabled.
 */
class SandboxIpcClient(
    context: Context,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS
) {
    private val appContext = context.applicationContext

    init {
        require(timeoutMs in 1L..MAX_TIMEOUT_MS) { "Invalid sandbox IPC timeout" }
    }

    /**
     * Preferred entry point for callers holding downloaded script and signed metadata.
     * Verification happens immediately before the request is constructed; untrusted or
     * modified scripts never cross the process boundary.
     */
    suspend fun executeSigned(
        verifier: SandboxPluginTrustVerifier,
        metadata: SignedSandboxPlugin,
        script: String,
        operation: String,
        argumentsJson: String = "{}"
    ): SandboxIpcResponse {
        val verified = verifier.verify(metadata, script)
            ?: throw SecurityException("Sandbox plugin publisher signature or script digest is invalid")
        return execute(verified, operation, argumentsJson)
    }

    suspend fun execute(
        plugin: VerifiedSandboxPlugin,
        operation: String,
        argumentsJson: String = "{}"
    ): SandboxIpcResponse = withTimeout(timeoutMs) {
        val requestId = nextRequestId()
        val request = SandboxIpcRequest(
            requestId = requestId,
            operation = operation,
            pluginId = plugin.metadata.pluginId,
            pluginUrl = plugin.metadata.pluginUrl,
            script = plugin.script,
            argumentsJson = argumentsJson,
            scriptSha256 = plugin.metadata.scriptSha256
        )
        val encoded = SandboxIpcProtocol.encode(request)
        requestOverBoundService(requestId, encoded)
    }

    private suspend fun requestOverBoundService(
        requestId: Long,
        encodedRequest: String
    ): SandboxIpcResponse = suspendCancellableCoroutine { continuation ->
        val finished = AtomicBoolean(false)
        val bound = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())

        lateinit var connection: ServiceConnection
        fun cleanup() {
            if (bound.compareAndSet(true, false)) {
                runCatching { appContext.unbindService(connection) }
            }
        }
        fun fail(error: Throwable) {
            if (finished.compareAndSet(false, true)) {
                cleanup()
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        }

        val replyMessenger = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what != IsolatedJsSandboxService.MSG_RESPONSE) return@Handler false
            val raw = message.data?.getString(IsolatedJsSandboxService.KEY_RESPONSE_JSON)
            try {
                require(!raw.isNullOrBlank()) { "Sandbox returned an empty IPC response" }
                val response = SandboxIpcProtocol.decodeResponse(raw, requestId)
                if (finished.compareAndSet(false, true)) {
                    cleanup()
                    if (continuation.isActive) continuation.resume(response)
                }
            } catch (error: Throwable) {
                fail(error)
            }
            true
        })

        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: android.os.IBinder?) {
                if (!continuation.isActive || finished.get()) {
                    cleanup()
                    return
                }
                try {
                    val remote = Messenger(binder ?: error("Sandbox service returned no binder"))
                    val message = Message.obtain(null, IsolatedJsSandboxService.MSG_EXECUTE).apply {
                        data = Bundle().apply {
                            putString(IsolatedJsSandboxService.KEY_REQUEST_JSON, encodedRequest)
                            putLong(IsolatedJsSandboxService.KEY_REQUEST_ID, requestId)
                        }
                        replyTo = replyMessenger
                    }
                    remote.send(message)
                } catch (error: Throwable) {
                    fail(error)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                fail(RemoteException("Sandbox service disconnected"))
            }

            override fun onBindingDied(name: ComponentName?) {
                fail(RemoteException("Sandbox service binding died"))
            }

            override fun onNullBinding(name: ComponentName?) {
                fail(RemoteException("Sandbox service returned a null binding"))
            }
        }

        continuation.invokeOnCancellation {
            if (finished.compareAndSet(false, true)) {
                mainHandler.post { cleanup() }
            }
        }

        try {
            val intent = Intent(appContext, IsolatedJsSandboxService::class.java)
            val didBind = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            if (!didBind) {
                fail(IllegalStateException("Could not bind isolated sandbox service"))
            } else {
                bound.set(true)
                // A fast service callback can race the bound flag; cleanup is retried on main.
                if (finished.get() || !continuation.isActive) mainHandler.post { cleanup() }
            }
        } catch (error: Throwable) {
            fail(error)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
        const val MAX_TIMEOUT_MS = 30_000L
        private val requestIds = AtomicLong(0L)

        private fun nextRequestId(): Long {
            val next = requestIds.incrementAndGet()
            if (next > 0L) return next
            requestIds.set(1L)
            return 1L
        }
    }
}

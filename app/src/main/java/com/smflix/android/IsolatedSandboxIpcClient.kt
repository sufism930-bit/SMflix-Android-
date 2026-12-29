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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One-request/one-binding Messenger client for the private isolated service.
 * Cancellation and timeout always attempt to unbind the service.
 */
class IsolatedSandboxIpcClient(context: Context) {
    private val appContext = context.applicationContext

    suspend fun execute(request: SandboxIpcRequest): SandboxIpcResponse =
        withTimeout(REQUEST_TIMEOUT_MS) {
            val requestJson = SandboxIpcProtocol.encode(request)
            suspendCancellableCoroutine { continuation ->
                val completed = AtomicBoolean(false)
                val bound = AtomicBoolean(false)
                lateinit var connection: ServiceConnection

                fun cleanup() {
                    if (bound.compareAndSet(true, false)) {
                        runCatching { appContext.unbindService(connection) }
                    }
                }

                fun finish(result: Result<SandboxIpcResponse>) {
                    if (completed.compareAndSet(false, true)) {
                        cleanup()
                        if (continuation.isActive) {
                            result.fold(
                                onSuccess = { continuation.resume(it) },
                                onFailure = { continuation.resumeWithException(it) }
                            )
                        }
                    }
                }

                val replyMessenger = Messenger(Handler(Looper.getMainLooper()) { message ->
                    if (message.what != IsolatedJsSandboxService.MSG_RESPONSE) {
                        finish(Result.failure(IllegalStateException("Unexpected sandbox IPC response")))
                    } else {
                        val raw = message.data?.getString(IsolatedJsSandboxService.KEY_RESPONSE_JSON)
                        val decoded = runCatching {
                            require(!raw.isNullOrBlank()) { "Missing sandbox IPC response" }
                            SandboxIpcProtocol.decodeResponse(raw, request.requestId)
                        }
                        finish(decoded)
                    }
                    true
                })

                connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: android.os.IBinder?) {
                        if (completed.get()) return
                        runCatching {
                            val remote = Messenger(requireNotNull(binder) { "Sandbox service returned no Binder" })
                            val message = Message.obtain(null, IsolatedJsSandboxService.MSG_EXECUTE).apply {
                                data = Bundle().apply {
                                    putString(IsolatedJsSandboxService.KEY_REQUEST_JSON, requestJson)
                                    putLong(IsolatedJsSandboxService.KEY_REQUEST_ID, request.requestId)
                                }
                                replyTo = replyMessenger
                            }
                            remote.send(message)
                        }.onFailure { finish(Result.failure(it)) }
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        finish(Result.failure(IllegalStateException("Isolated sandbox service disconnected")))
                    }

                    override fun onBindingDied(name: ComponentName?) {
                        finish(Result.failure(IllegalStateException("Isolated sandbox binding died")))
                    }
                }

                continuation.invokeOnCancellation {
                    if (completed.compareAndSet(false, true)) cleanup()
                }

                try {
                    val didBind = appContext.bindService(
                        Intent(appContext, IsolatedJsSandboxService::class.java),
                        connection,
                        Context.BIND_AUTO_CREATE
                    )
                    if (didBind) {
                        bound.set(true)
                        if (completed.get()) cleanup()
                    } else {
                        finish(Result.failure(IllegalStateException("Could not bind isolated sandbox service")))
                    }
                } catch (error: Exception) {
                    finish(Result.failure(error))
                }
            }
        }

    companion object {
        const val REQUEST_TIMEOUT_MS = 10_000L
    }
}

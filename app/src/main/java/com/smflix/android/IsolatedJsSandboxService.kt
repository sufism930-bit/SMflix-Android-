package com.smflix.android

import android.app.Service
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.util.Log

/**
 * Fail-closed IPC endpoint. The process is OS-isolated and has no permissions of its own.
 * Plugin downloads and all host capabilities must be brokered by the trusted app process.
 *
 * This endpoint deliberately does not evaluate scripts until a reviewed QuickJS engine
 * with enforceable memory/interrupt controls is integrated and verified.
 */
class IsolatedJsSandboxService : Service() {
    private lateinit var workerThread: HandlerThread
    private lateinit var incoming: Messenger

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("SMflix-JS-Sandbox").apply { start() }
        incoming = Messenger(Handler(workerThread.looper) { message -> handleMessage(message) })
    }

    override fun onBind(intent: android.content.Intent?): IBinder = incoming.binder

    override fun onDestroy() {
        workerThread.quitSafely()
        super.onDestroy()
    }

    private fun handleMessage(message: Message): Boolean {
        if (message.what != MSG_EXECUTE) return false
        val replyTo = message.replyTo ?: return true
        val raw = message.data?.getString(KEY_REQUEST_JSON)
        val response = runCatching {
            require(!raw.isNullOrBlank()) { "Missing sandbox request payload" }
            val request = SandboxIpcProtocol.decodeRequest(raw)
            SandboxIpcResponse(
                requestId = request.requestId,
                ok = false,
                errorCode = ERROR_ENGINE_UNAVAILABLE,
                errorMessage = "JavaScript engine is not enabled; plugin remains quarantined."
            )
        }.fold(
            onSuccess = { it },
            onFailure = {
                Log.w(TAG, "Rejected sandbox IPC request", it)
                SandboxIpcResponse(
                    requestId = (message.data?.getLong(KEY_REQUEST_ID, 0L) ?: 0L)
                        .takeIf { id -> id > 0L } ?: 1L,
                    ok = false,
                    errorCode = ERROR_INVALID_REQUEST,
                    errorMessage = it.message ?: "Invalid sandbox request"
                )
            }
        )

        return runCatching {
            val reply = Message.obtain(null, MSG_RESPONSE).apply {
                data = Bundle().apply {
                    putString(KEY_RESPONSE_JSON, SandboxIpcProtocol.encode(response))
                }
            }
            replyTo.send(reply)
            true
        }.getOrElse {
            Log.w(TAG, "Could not return sandbox IPC response", it)
            true
        }
    }

    companion object {
        const val MSG_EXECUTE = 1
        const val MSG_RESPONSE = 2
        const val KEY_REQUEST_JSON = "smflix.sandbox.request"
        const val KEY_RESPONSE_JSON = "smflix.sandbox.response"
        const val KEY_REQUEST_ID = "smflix.sandbox.request_id"
        const val ERROR_ENGINE_UNAVAILABLE = "ENGINE_UNAVAILABLE"
        const val ERROR_INVALID_REQUEST = "INVALID_REQUEST"
        private const val TAG = "SMflixSandbox"
    }
}

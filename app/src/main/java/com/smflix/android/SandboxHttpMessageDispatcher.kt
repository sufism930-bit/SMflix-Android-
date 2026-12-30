package com.smflix.android

import android.os.CancellationSignal
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * Host-side dispatcher for one message-port HTTP call.
 *
 * The dispatcher is constructed only by trusted app code. It never accepts a plugin
 * identity from the message; the verified plugin object determines the quota bucket.
 * The JS isolate receives only the serialized response, never the transport object.
 */
internal class SandboxHttpMessageDispatcher(
    private val bridge: SandboxHttpBridge
) {
    fun dispatch(
        plugin: VerifiedSandboxPlugin,
        rawMessage: String,
        cancellationSignal: CancellationSignal? = null
    ): String {
        val requestId = runCatching {
            JSONObject(rawMessage).optString("requestId").takeIf {
                it.matches(Regex("^[A-Za-z0-9_-]{1,64}$"))
            }
        }.getOrNull() ?: "invalid"

        return try {
            val call = SandboxHostMessageProtocol.decodeHttpCall(rawMessage)
            val result = bridge.execute(plugin, call.request, cancellationSignal)
            SandboxHostMessageProtocol.encodeHttpReply(
                SandboxHostMessageProtocol.HttpReply(
                    requestId = call.requestId,
                    finalUrl = result.finalUrl,
                    statusCode = result.statusCode,
                    contentType = result.contentType,
                    headers = result.headers,
                    body = result.body
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SandboxHostMessageProtocol.encodeFailure(requestId, "HOST_REQUEST_FAILED")
        }
    }
}

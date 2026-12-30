package com.smflix.android

import android.os.CancellationSignal

/**
 * Host-only capability boundary for sandbox HTTP.
 *
 * Callers must pass a VerifiedSandboxPlugin created by SandboxPluginTrustVerifier.
 * The plugin ID is taken exclusively from that verified object; there is deliberately
 * no pluginId argument in this API, so sandbox-provided JSON cannot select another
 * plugin's quota bucket.
 */
fun interface SandboxHttpTransport {
    fun execute(
        request: SandboxHttpRequestPolicy.Request,
        pluginId: String,
        cancellationSignal: CancellationSignal? = null
    ): SandboxHttpBroker.Response
}

/** Narrow host bridge exposed to a future isolated JS runtime adapter. */
class SandboxHttpBridge(
    private val transport: SandboxHttpTransport
) {
    data class Result(
        val finalUrl: String,
        val statusCode: Int,
        val contentType: String,
        val headers: Map<String, String>,
        val body: ByteArray
    )

    /**
     * Executes one bounded request on behalf of an authenticated plugin.
     * Request URL, method, headers, body, redirects, DNS and quotas are still
     * validated/enforced by the host-owned SandboxHttpBroker.
     */
    fun execute(
        plugin: VerifiedSandboxPlugin,
        request: SandboxHttpRequestPolicy.Request,
        cancellationSignal: CancellationSignal? = null
    ): Result {
        val response = transport.execute(
            request = request,
            pluginId = plugin.metadata.pluginId,
            cancellationSignal = cancellationSignal
        )
        return Result(
            finalUrl = response.finalUrl,
            statusCode = response.statusCode,
            contentType = response.contentType,
            headers = response.headers.toMap(),
            body = response.body.copyOf()
        )
    }
}

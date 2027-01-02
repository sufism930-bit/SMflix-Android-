package com.smflix.android.addons

import org.json.JSONObject
import java.net.URI

/** Minimal WHATWG-URL fields needed by bundled Nuvio-style provider scripts. */
internal object AddonUrlParser {
    fun parse(input: String, base: String = ""): JSONObject {
        require(input.isNotBlank()) { "URL input is empty" }
        val reference = URI(input.trim())
        val resolved = if (reference.isAbsolute) reference else {
            require(base.isNotBlank()) { "A base URL is required for relative URL references" }
            URI(base.trim()).resolve(reference)
        }.normalize()
        val scheme = resolved.scheme ?: throw IllegalArgumentException("URL scheme is missing")
        val authority = resolved.rawAuthority ?: ""
        val host = resolved.host ?: authority.substringAfterLast('@').substringBefore(':')
        val port = resolved.port.takeIf { it >= 0 }?.toString().orEmpty()
        val hostname = resolved.host ?: host.substringBeforeLast(':')
        val hostWithPort = if (port.isNotEmpty()) "$hostname:$port" else host
        val path = resolved.rawPath?.ifBlank { "/" } ?: "/"
        val search = resolved.rawQuery?.let { "?$it" }.orEmpty()
        val hash = resolved.rawFragment?.let { "#$it" }.orEmpty()
        val href = buildString {
            append(scheme).append(":")
            if (resolved.rawAuthority != null) append("//").append(authority)
            append(path)
            append(search)
            append(hash)
        }
        val origin = if (resolved.rawAuthority != null) "$scheme://$hostWithPort" else "null"
        return JSONObject()
            .put("href", href)
            .put("protocol", "$scheme:")
            .put("host", hostWithPort)
            .put("hostname", hostname)
            .put("port", port)
            .put("pathname", path)
            .put("search", search)
            .put("hash", hash)
            .put("origin", origin)
    }
}

package com.smflix.android

internal fun validatePlayableStreamUrl(rawUrl: String, caller: String = "unknown caller"): String {
    val candidate = rawUrl.trim()
    require(candidate.isNotBlank() && !candidate.equals("kotlin.Unit", true)) {
        "Invalid stream URL from $caller (selected.url): '$candidate'. Provider returned Unit/empty data."
    }
    require(candidate.startsWith("http://", true) || candidate.startsWith("https://", true)) {
        "Invalid stream URL from $caller (selected.url): '$candidate'. URL must start with http:// or https://."
    }
    val parsed = runCatching { java.net.URL(candidate) }.getOrElse {
        throw IllegalArgumentException("Invalid stream URL: expected a complete HTTP(S) URL.", it)
    }
    require(parsed.protocol.equals("http", true) || parsed.protocol.equals("https", true)) {
        "Unsupported stream URL protocol. Only HTTP and HTTPS streams can be played."
    }
    require(parsed.host.isNotBlank()) { "Invalid stream URL: host is missing." }
    return parsed.toExternalForm()
}

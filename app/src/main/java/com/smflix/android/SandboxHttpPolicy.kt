package com.smflix.android

import java.net.IDN
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL

/**
 * Pure policy checks for a future host-owned sandbox HTTP broker.
 *
 * Callers MUST resolve the hostname once, pass every returned address to
 * validateResolvedTarget(), and connect using that exact validated address set.
 * Re-resolving the hostname during connection reintroduces DNS-rebinding risk.
 * This class does not perform network I/O and does not itself make a request safe.
 */
object SandboxHttpPolicy {
    const val MAX_REDIRECTS = 5
    const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    const val MAX_REQUEST_BODY_BYTES = 256 * 1024
    const val MAX_HEADER_COUNT = 16
    const val MAX_HEADER_VALUE_CHARS = 4_096

    data class ValidatedTarget(
        val url: String,
        val asciiHost: String,
        val port: Int
    )

    /**
     * Validates URL syntax and canonical host identity before DNS resolution.
     * Only HTTPS on the default port is supported by the initial broker policy.
     */
    fun validateTarget(rawUrl: String): ValidatedTarget {
        require(rawUrl.isNotBlank() && rawUrl.length <= 8_192) { "Invalid sandbox HTTP URL length" }
        val parsed = URL(rawUrl)
        require(parsed.protocol.equals("https", ignoreCase = true)) {
            "Sandbox HTTP requests require HTTPS"
        }
        require(parsed.userInfo == null) { "Sandbox HTTP URL cannot contain credentials" }
        require(parsed.ref == null) { "Sandbox HTTP URL cannot contain a fragment" }
        require(parsed.port == -1 || parsed.port == 443) { "Sandbox HTTP requests require port 443" }

        val rawHost = parsed.host.trimEnd('.')
        require(rawHost.isNotBlank() && !rawHost.contains(':') && !rawHost.contains('%')) {
            "IP literals and scoped hosts are not allowed"
        }
        val host = IDN.toASCII(rawHost, IDN.USE_STD3_ASCII_RULES).lowercase()
        require(host.length <= 253 && host.contains('.')) { "A fully qualified DNS hostname is required" }
        require(host != "localhost" && !host.endsWith(".localhost") &&
            !host.endsWith(".local") && !host.endsWith(".internal")) {
            "Local hostnames are not allowed"
        }
        require(!host.matches(Regex("^[0-9.]+$"))) { "IP-literal hostnames are not allowed" }
        require(host.split('.').all { it.isNotBlank() && it.length <= 63 }) {
            "Invalid DNS hostname"
        }

        // Canonical HTTPS URLs omit the default port so ordinary :443 and no-port
        // forms do not diverge when signed metadata is compared byte-for-byte.
        val canonical = URL("https", host, -1, parsed.file).toString()
        return ValidatedTarget(canonical, host, 443)
    }

    /**
     * Rejects the entire DNS answer if ANY address is non-public. The host broker
     * must pin the validated answer for the connection and repeat this for each redirect.
     */
    fun validateResolvedTarget(target: ValidatedTarget, addresses: List<InetAddress>) {
        require(addresses.isNotEmpty()) { "Sandbox HTTP hostname did not resolve" }
        require(addresses.size <= 16) { "Sandbox HTTP DNS answer is too large" }
        require(addresses.all(::isPubliclyRoutable)) {
            "Sandbox HTTP hostname resolves to a non-public or reserved address"
        }
    }

    fun validateRedirect(currentUrl: String, location: String): ValidatedTarget {
        require(location.isNotBlank() && location.length <= 8_192) { "Invalid redirect location" }
        val resolved = URL(URL(currentUrl), location).toString()
        return validateTarget(resolved)
    }

    internal fun isPubliclyRoutable(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) return false

        val bytes = address.address
        if (address is Inet4Address) {
            val a = bytes[0].toInt() and 0xff
            val b = bytes[1].toInt() and 0xff
            val c = bytes[2].toInt() and 0xff
            return when {
                a == 0 || a == 10 || a == 127 || a >= 224 -> false
                a == 100 && b in 64..127 -> false
                a == 169 && b == 254 -> false
                a == 172 && b in 16..31 -> false
                a == 192 && (b == 0 || b == 168) -> false
                a == 192 && b == 88 && c == 99 -> false
                a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)) -> false
                a == 203 && b == 0 && c == 113 -> false
                else -> true
            }
        }

        if (address is Inet6Address) {
            // Only globally allocated 2000::/3 unicast space is eligible.
            val first = bytes[0].toInt() and 0xff
            if (first and 0xe0 != 0x20) return false
            // IANA special-purpose IPv6 space 2001::/23 is conservatively denied.
            // This includes protocol assignments, benchmarking and ORCHID ranges.
            if ((bytes[0].toInt() and 0xff) == 0x20 &&
                (bytes[1].toInt() and 0xff) == 0x01 &&
                (bytes[2].toInt() and 0xfe) == 0x00
            ) return false
            // Documentation prefix 2001:db8::/32 and 3fff::/20 are not routable.
            if ((bytes[0].toInt() and 0xff) == 0x20 &&
                (bytes[1].toInt() and 0xff) == 0x01 &&
                (bytes[2].toInt() and 0xff) == 0x0d &&
                (bytes[3].toInt() and 0xff) == 0xb8
            ) return false
            if ((bytes[0].toInt() and 0xff) == 0x3f &&
                (bytes[1].toInt() and 0xff) == 0xff &&
                (bytes[2].toInt() and 0xf0) == 0x00
            ) return false
            // Discard transition / special-use 6to4 and Teredo ranges.
            if ((bytes[0].toInt() and 0xff) == 0x20 &&
                ((bytes[1].toInt() and 0xff) == 0x02 ||
                    (bytes[1].toInt() and 0xff) == 0x01 && (bytes[2].toInt() and 0xff) == 0x00 &&
                    (bytes[3].toInt() and 0xff) == 0x00)
            ) return false
            return true
        }
        return false
    }
}

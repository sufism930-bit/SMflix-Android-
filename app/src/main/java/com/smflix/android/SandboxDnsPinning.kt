package com.smflix.android

import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Collections

/**
 * Creates an immutable, validated DNS snapshot for a future host-owned HTTP broker.
 *
 * The broker must connect using [PinnedTarget.socketAddressFor] (or an equivalent
 * address-bound socket API), preserve the original hostname for TLS SNI and certificate
 * verification, and must not resolve the hostname again during that connection.
 *
 * This class does not open sockets, perform TLS, or make HTTP requests.
 */
object SandboxDnsPinning {
    fun interface Resolver {
        fun resolve(asciiHost: String): List<InetAddress>
    }

    class PinnedTarget internal constructor(
        val target: SandboxHttpPolicy.ValidatedTarget,
        addresses: List<InetAddress>
    ) {
        /** A defensive, read-only snapshot of the validated DNS answers. */
        val addresses: List<InetAddress> =
            Collections.unmodifiableList(addresses.toList())

        /**
         * Builds a socket address only for an IP present in this validated snapshot.
         * Passing an InetAddress avoids a second hostname lookup at socket creation.
         */
        fun socketAddressFor(address: InetAddress): InetSocketAddress {
            require(addresses.any { it == address }) {
                "Address is not part of the validated DNS snapshot"
            }
            return InetSocketAddress(address, target.port)
        }
    }

    /**
     * Resolves exactly once, rejects the entire answer if any address is unsafe,
     * then returns the immutable snapshot that the transport must use.
     */
    fun resolveAndPin(
        rawUrl: String,
        resolver: Resolver = Resolver { host -> InetAddress.getAllByName(host).toList() }
    ): PinnedTarget {
        val target = SandboxHttpPolicy.validateTarget(rawUrl)
        val resolved = resolver.resolve(target.asciiHost).toList()
        SandboxHttpPolicy.validateResolvedTarget(target, resolved)
        return PinnedTarget(target, resolved)
    }
}

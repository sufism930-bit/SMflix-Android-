package com.smflix.android.core.network

import java.io.IOException

/**
 * Pure request/response arithmetic shared by the Media3 data source and JVM tests.
 * A zero-length DataSpec is handled without opening a network connection.
 */
internal object MediaRequestPolicy {
    const val LENGTH_UNSET = -1L

    fun buildRangeHeader(position: Long, length: Long): String? {
        require(position >= 0L) { "Media request position cannot be negative" }
        require(length == LENGTH_UNSET || length > 0L) {
            "Media request length must be positive or unset"
        }
        if (position == 0L && length == LENGTH_UNSET) return null
        val end = if (length == LENGTH_UNSET) {
            ""
        } else {
            try {
                Math.addExact(position, length - 1L).toString()
            } catch (error: ArithmeticException) {
                throw IOException("Requested media byte range is too large", error)
            }
        }
        return "bytes=$position-$end"
    }

    /**
     * Resource-specific credentials replace stream credentials for that exact external resource.
     * Media3's request headers are applied last, matching normal per-request override semantics.
     */
    fun headersForRequest(
        defaultHeaders: Map<String,String>,
        resourceHeaders: Map<String,String>?,
        dataSpecHeaders: Map<String,String>
    ): Map<String,String> = LinkedHashMap<String,String>().apply {
        putAll(resourceHeaders ?: defaultHeaders)
        putAll(dataSpecHeaders)
    }

    fun remainingBytes(
        responseContentLength: Long,
        requestedLength: Long,
        serverIgnoredRange: Boolean,
        requestedPosition: Long
    ): Long {
        require(responseContentLength >= LENGTH_UNSET) { "Invalid media response content length" }
        require(requestedLength == LENGTH_UNSET || requestedLength >= 0L) {
            "Invalid requested media length"
        }
        require(requestedPosition >= 0L) { "Media request position cannot be negative" }
        if (requestedLength == 0L) return 0L

        // A 206 response's Content-Length is the size of the returned range.
        // A 200 response that ignored Range reports the whole object, so subtract
        // the locally skipped prefix before applying the caller's requested cap.
        val availableFromResponse = if (responseContentLength >= 0L) {
            (responseContentLength - if (serverIgnoredRange) requestedPosition else 0L)
                .coerceAtLeast(0L)
        } else {
            LENGTH_UNSET
        }
        return when {
            requestedLength == LENGTH_UNSET -> availableFromResponse
            availableFromResponse == LENGTH_UNSET -> requestedLength
            else -> minOf(requestedLength, availableFromResponse)
        }
    }
}

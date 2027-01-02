package com.smflix.android.data.datasource

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.smflix.android.core.network.MediaRequestPolicy
import com.smflix.android.core.network.RemoteHttpPolicy
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.URL

private const val MEDIA_LENGTH_UNSET = -1L

/**
 * Media3 network source that routes every manifest, segment, key and subtitle GET through
 * RemoteHttpPolicy. Bytes are streamed directly; the complete media object is never buffered.
 */
class PolicyHttpDataSource(
    private val defaultRequestProperties: Map<String, String> = emptyMap(),
    private val credentialOrigin: String? = null,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val requestHeadersByUri: Map<String, Map<String, String>> = emptyMap()
) : BaseDataSource(true) {

    private var response: RemoteHttpPolicy.StreamingResponse? = null
    private var input: InputStream? = null
    private var openedDataSpec: DataSpec? = null
    private var resolvedUri: Uri? = null
    private var responseHeaders: Map<String, List<String>> = emptyMap()
    private var bytesRemaining: Long = MEDIA_LENGTH_UNSET
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        if (dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) {
            throw IOException("Only GET requests are supported by the secure media data source")
        }

        // Media3 permits a zero-byte DataSpec. Complete it locally instead of sending
        // the invalid range "bytes=N-(N-1)" or opening a needless network connection.
        if (dataSpec.length == 0L) {
            openedDataSpec = dataSpec
            resolvedUri = dataSpec.uri
            responseHeaders = emptyMap()
            bytesRemaining = 0L
            opened = true
            transferStarted(dataSpec)
            return 0L
        }

        val address = dataSpec.uri.toString()
        val range = MediaRequestPolicy.buildRangeHeader(dataSpec.position, dataSpec.length)
        val resourceHeaders = requestHeadersByUri[address]
        val combinedHeaders = MediaRequestPolicy.headersForRequest(
            defaultHeaders = defaultRequestProperties,
            resourceHeaders = resourceHeaders,
            dataSpecHeaders = dataSpec.httpRequestHeaders
        )
        // A subtitle's own headers are scoped to its URL and never inherit stream credentials.
        // Same-origin redirects retain those subtitle headers; cross-origin redirects are sanitized.
        val requestOrigin = if (resourceHeaders != null) address else credentialOrigin
        val headers = requestOrigin?.let { origin ->
            RemoteHttpPolicy.headersAfterMediaRedirect(combinedHeaders, URL(origin), URL(address))
        } ?: combinedHeaders
        try {
            val openedResponse = RemoteHttpPolicy.openStream(
                address = address,
                headers = headers,
                rangeHeader = range,
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs
            )
            response = openedResponse
            responseHeaders = openedResponse.responseHeaders
            resolvedUri = Uri.parse(openedResponse.finalUrl)

            if (openedResponse.statusCode !in 200..299) {
                throw IOException("Media server returned HTTP ${openedResponse.statusCode}")
            }
            val body = openedResponse.body ?: throw IOException("Media server returned an empty response")
            input = body

            // Some servers ignore Range and answer 200 with the complete resource.
            // In that case seek forward locally; a 206 response already starts at position.
            val ignoredRange = dataSpec.position > 0 && openedResponse.statusCode == 200
            if (ignoredRange) skipFully(body, dataSpec.position)

            bytesRemaining = MediaRequestPolicy.remainingBytes(
                responseContentLength = openedResponse.contentLength,
                requestedLength = dataSpec.length,
                serverIgnoredRange = ignoredRange,
                requestedPosition = dataSpec.position
            )
            openedDataSpec = dataSpec
            opened = true
            transferStarted(dataSpec)
            return bytesRemaining
        } catch (error: Exception) {
            runCatching { response?.close() }
            response = null
            input = null
            if (error is IOException) throw error
            throw IOException("Secure media request failed: ${error.message ?: "network error"}", error)
        }
    }

    private fun skipFully(source: InputStream, byteCount: Long) {
        var remaining = byteCount
        val scratch = ByteArray(8 * 1024)
        while (remaining > 0L) {
            val skipped = source.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
                continue
            }
            val read = source.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
            if (read == -1) {
                throw EOFException("Media response ended before requested position $byteCount")
            }
            remaining -= read
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val source = input ?: throw IOException("Media source is not open")
        val read = source.read(
            buffer,
            offset,
            if (bytesRemaining == MEDIA_LENGTH_UNSET) length
            else minOf(length.toLong(), bytesRemaining).toInt()
        )
        if (read == -1) {
            if (bytesRemaining > 0L && bytesRemaining != MEDIA_LENGTH_UNSET) {
                throw EOFException("Media response ended before the requested byte range was complete")
            }
            return C.RESULT_END_OF_INPUT
        }
        if (bytesRemaining != MEDIA_LENGTH_UNSET) bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = resolvedUri

    override fun getResponseHeaders(): Map<String, List<String>> = responseHeaders

    override fun close() {
        val wasOpened = opened
        val activeInput = input
        val activeResponse = response
        opened = false

        // Clear references and Media3 state even if either close operation throws.
        // Always attempt to close the owning HTTP response after closing its stream.
        try {
            activeInput?.close()
        } finally {
            try {
                activeResponse?.close()
            } finally {
                input = null
                response = null
                openedDataSpec = null
                resolvedUri = null
                responseHeaders = emptyMap()
                bytesRemaining = MEDIA_LENGTH_UNSET
                if (wasOpened) transferEnded()
            }
        }
    }

    class Factory(
        private val defaultRequestProperties: Map<String, String> = emptyMap(),
        private val credentialOrigin: String? = null,
        private val connectTimeoutMs: Int = 15_000,
        private val readTimeoutMs: Int = 30_000,
        private val requestHeadersByUri: Map<String, Map<String, String>> = emptyMap()
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = PolicyHttpDataSource(
            defaultRequestProperties,
            credentialOrigin,
            connectTimeoutMs,
            readTimeoutMs,
            requestHeadersByUri
        )
    }
}

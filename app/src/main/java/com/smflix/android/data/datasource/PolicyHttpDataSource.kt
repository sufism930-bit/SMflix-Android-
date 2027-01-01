package com.smflix.android.data.datasource

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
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
    private val readTimeoutMs: Int = 30_000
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
        check(dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET) {
            "Only GET requests are supported by the secure media data source"
        }
        val address = dataSpec.uri.toString()
        val range = buildRangeHeader(dataSpec.position, dataSpec.length)
        val combinedHeaders = LinkedHashMap<String, String>().apply {
            putAll(defaultRequestProperties)
            putAll(dataSpec.httpRequestHeaders)
        }
        val headers = credentialOrigin?.let { origin ->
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

            val contentLength = openedResponse.contentLength
            val availableFromResponse = if (contentLength >= 0) {
                (contentLength - if (ignoredRange) dataSpec.position else 0L).coerceAtLeast(0L)
            } else {
                MEDIA_LENGTH_UNSET
            }
            bytesRemaining = when {
                dataSpec.length != MEDIA_LENGTH_UNSET -> dataSpec.length
                else -> availableFromResponse
            }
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

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val source = input ?: throw IOException("Media source is not open")
        val read = source.read(buffer, offset, if (bytesRemaining == MEDIA_LENGTH_UNSET) length else minOf(length.toLong(), bytesRemaining).toInt())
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
        opened = false
        try {
            input?.close()
        } finally {
            input = null
            response?.close()
            response = null
            openedDataSpec = null
            resolvedUri = null
            responseHeaders = emptyMap()
            bytesRemaining = MEDIA_LENGTH_UNSET
            if (wasOpened) transferEnded()
        }
    }

    private fun buildRangeHeader(position: Long, length: Long): String? {
        if (position == 0L && length == MEDIA_LENGTH_UNSET) return null
        val end = if (length == MEDIA_LENGTH_UNSET) "" else {
            try {
                Math.addExact(position, length - 1L).toString()
            } catch (error: ArithmeticException) {
                throw IOException("Requested media byte range is too large", error)
            }
        }
        return "bytes=$position-$end"
    }

    private fun skipFully(source: InputStream, count: Long) {
        var remaining = count
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = source.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = source.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (read == -1) throw EOFException("Media server ignored Range and returned a shorter resource")
                remaining -= read
            }
        }
    }

    class Factory(
        private val defaultRequestProperties: Map<String, String> = emptyMap(),
        private val credentialOrigin: String? = null,
        private val connectTimeoutMs: Int = 15_000,
        private val readTimeoutMs: Int = 30_000
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = PolicyHttpDataSource(
            defaultRequestProperties,
            credentialOrigin,
            connectTimeoutMs,
            readTimeoutMs
        )
    }
}

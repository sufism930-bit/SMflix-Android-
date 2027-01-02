package com.smflix.android.addons

import java.io.ByteArrayOutputStream

/** Bounded Binder-safe chunking for raw addon HTTP response bodies. */
internal object AddonHttpByteChunks {
    fun split(bytes: ByteArray, chunkSize: Int = AddonRunnerIpc.HTTP_IPC_CHUNK_BYTES): List<ByteArray> {
        require(chunkSize in 1..AddonRunnerIpc.HTTP_IPC_CHUNK_BYTES) { "Invalid HTTP IPC chunk size" }
        if (bytes.isEmpty()) return emptyList()
        val chunks = ArrayList<ByteArray>((bytes.size + chunkSize - 1) / chunkSize)
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + chunkSize, bytes.size)
            chunks += bytes.copyOfRange(offset, end)
            offset = end
        }
        return chunks
    }

    fun append(output: ByteArrayOutputStream, chunk: ByteArray, maxBytes: Int = AddonRunnerIpc.MAX_HTTP_BODY_BYTES) {
        require(maxBytes >= 0 && output.size().toLong() + chunk.size <= maxBytes) {
            "Addon HTTP response exceeds the 2 MiB limit"
        }
        output.write(chunk)
    }
}

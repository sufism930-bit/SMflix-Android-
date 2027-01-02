package com.smflix.android.addons

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonHttpByteChunksTest {
    @Test
    fun splitsAndReassemblesArbitraryBinaryWithoutTextDecoding() {
        val source = ByteArray(70_123) { index -> ((index * 37) and 0xff).toByte() }
        val chunks = AddonHttpByteChunks.split(source)
        assertTrue(chunks.all { it.size <= AddonRunnerIpc.HTTP_IPC_CHUNK_BYTES })

        val output = ByteArrayOutputStream()
        chunks.forEach { AddonHttpByteChunks.append(output, it) }

        assertArrayEquals(source, output.toByteArray())
    }

    @Test
    fun emptyBodyProducesNoChunksAndCanBeReassembled() {
        val chunks = AddonHttpByteChunks.split(byteArrayOf())
        assertTrue(chunks.isEmpty())
        val output = ByteArrayOutputStream()
        chunks.forEach { AddonHttpByteChunks.append(output, it) }
        assertEquals(0, output.size())
    }

    @Test
    fun rejectsResponseWhenAccumulatedBytesExceedLimit() {
        val output = ByteArrayOutputStream()
        AddonHttpByteChunks.append(output, byteArrayOf(0, 0xff.toByte()), maxBytes = 2)
        val failure = runCatching {
            AddonHttpByteChunks.append(output, byteArrayOf(1), maxBytes = 2)
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertArrayEquals(byteArrayOf(0, 0xff.toByte()), output.toByteArray())
    }
}

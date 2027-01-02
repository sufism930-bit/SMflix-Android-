package com.smflix.android.addons

import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonHttpResponseWireTest {
    @Test
    fun encodesArbitraryBinaryBytesWithoutTextConversion() {
        val bytes = byteArrayOf(0, 0xff.toByte(), 0xc3.toByte(), 0x28, 0x80.toByte(), 0x7f)
        val wire = JSONObject(AddonHttpResponseWire.encode(206, """{"content-type":"application/octet-stream"}""", bytes))

        assertEquals(206, wire.getInt("status"))
        assertEquals("application/octet-stream", wire.getJSONObject("headers").getString("content-type"))
        assertArrayEquals(bytes, Base64.getDecoder().decode(wire.getString("bodyBase64")))
    }

    @Test
    fun encodesEmptyBinaryBody() {
        val wire = JSONObject(AddonHttpResponseWire.encode(204, "{}", byteArrayOf()))

        assertEquals(204, wire.getInt("status"))
        assertTrue(Base64.getDecoder().decode(wire.getString("bodyBase64")).isEmpty())
    }

    @Test
    fun rejectsNonObjectResponseHeaders() {
        val failure = runCatching {
            AddonHttpResponseWire.encode(200, """["not","headers"]""", byteArrayOf(1))
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
    }
}

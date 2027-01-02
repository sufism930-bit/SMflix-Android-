package com.smflix.android.addons

import org.junit.Assert.assertEquals
import org.junit.Test

class AddonUrlParserTest {
    @Test
    fun parsesAbsoluteUrlFields() {
        val parsed = AddonUrlParser.parse("https://media.example:8443/watch?id=42#part")
        assertEquals("https://media.example:8443/watch?id=42#part", parsed.getString("href"))
        assertEquals("https:", parsed.getString("protocol"))
        assertEquals("media.example", parsed.getString("hostname"))
        assertEquals("8443", parsed.getString("port"))
        assertEquals("/watch", parsed.getString("pathname"))
        assertEquals("?id=42", parsed.getString("search"))
        assertEquals("#part", parsed.getString("hash"))
        assertEquals("https://media.example:8443", parsed.getString("origin"))
    }

    @Test
    fun resolvesRelativeUrlAgainstBaseDirectory() {
        val parsed = AddonUrlParser.parse("../streams/master.m3u8?lang=en", "https://media.example/player/index.html")
        assertEquals("https://media.example/streams/master.m3u8?lang=en", parsed.getString("href"))
    }

    @Test
    fun resolvesRootRelativeUrlAgainstOrigin() {
        val parsed = AddonUrlParser.parse("/api/resolve", "https://media.example/player/index.html")
        assertEquals("https://media.example/api/resolve", parsed.getString("href"))
    }
}

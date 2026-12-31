package com.smflix.android.addons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonHttpBrokerHeadersTest {
    @Suppress("UNCHECKED_CAST")
    private fun parseHeaders(raw: String): Map<String, String> {
        val method = AddonHttpBroker::class.java.getDeclaredMethod("parseHeaders", String::class.java)
        method.isAccessible = true
        return method.invoke(AddonHttpBroker(), raw) as Map<String, String>
    }

    @Test fun suppliesBrowserHeadersWhenProviderSendsNoHeaders() {
        val headers = parseHeaders("{}")
        assertTrue(headers.getValue("User-Agent").startsWith("Mozilla/5.0"))
        assertEquals("application/json, text/plain, */*", headers["Accept"])
        assertEquals("en-US,en;q=0.9", headers["Accept-Language"])
    }

    @Test fun providerHeadersOverrideDefaultsCaseInsensitively() {
        val headers = parseHeaders("""{"user-agent":"ProviderAgent/1.0","ACCEPT":"application/xml"}""")
        assertEquals("ProviderAgent/1.0", headers["user-agent"])
        assertEquals("application/xml", headers["ACCEPT"])
        assertFalse(headers.keys.any { it == "User-Agent" })
        assertFalse(headers.keys.any { it == "Accept" })
        assertEquals(3, headers.size)
    }

    @Test fun blankHeaderJsonStillReceivesBrowserDefaults() {
        val headers = parseHeaders("")
        assertTrue(headers.containsKey("User-Agent"))
        assertTrue(headers.containsKey("Accept"))
        assertTrue(headers.containsKey("Accept-Language"))
    }
}

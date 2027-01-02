package com.smflix.android.addons

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonCheerioBridgeTest {
    @Test
    fun selectsElementsAndReadsTextAttributesAndInnerHtml() {
        val bridge = AddonCheerioBridge()
        val document = bridge.load(
            "<html><body><div class='card'><a href='/watch/1'>Movie One</a><span>1080p</span></div></body></html>"
        )
        val ids = JSONArray(bridge.select(document, ".card"))
        assertEquals(1, ids.length())
        val cardId = ids.getString(0)
        assertTrue(bridge.text(document, cardId).contains("Movie One"))
        val links = JSONArray(bridge.find(document, cardId, "a"))
        assertEquals(1, links.length())
        assertEquals("/watch/1", bridge.attr(document, links.getString(0), "href"))
        assertTrue(bridge.innerHtml(document, cardId).contains("1080p"))
    }

    @Test
    fun returnsEmptyResultsForInvalidSelectorsAndUnknownDocuments() {
        val bridge = AddonCheerioBridge()
        val document = bridge.load("<p>hello</p>")
        assertEquals("[]", bridge.select(document, "["))
        assertEquals("[]", bridge.select("missing", "p"))
        assertEquals("__UNDEFINED__", bridge.attr(document, "missing", "href"))
    }
}

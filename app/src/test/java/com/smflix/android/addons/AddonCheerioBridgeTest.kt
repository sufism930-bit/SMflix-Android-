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
    fun supportsSiblingTraversalAndBoundsSelectorResults() {
        val bridge = AddonCheerioBridge()
        val document = bridge.load("<ul>" + (1..600).joinToString("") { "<li>Item $it</li>" } + "</ul>")
        val ids = JSONArray(bridge.select(document, "li"))
        assertEquals(500, ids.length())
        val first = ids.getString(0)
        val second = bridge.next(document, first)
        assertTrue(second.startsWith("$document:next:"))
        assertTrue(bridge.text(document, second).contains("Item 2"))
        assertEquals(first, bridge.prev(document, second).let { bridge.prev(document, it) }.let { bridge.next(document, it) })
    }

    @Test
    fun evictsOldDocumentsAndRejectsOversizedHtml() {
        val bridge = AddonCheerioBridge()
        val firstDocument = bridge.load("<p>first</p>")
        repeat(8) { bridge.load("<p>document $it</p>") }
        assertEquals("[]", bridge.select(firstDocument, "p"))

        val oversized = "x".repeat(1_048_577)
        try {
            bridge.load(oversized)
            throw AssertionError("Expected oversized HTML to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message.orEmpty().contains("parser limit"))
        }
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

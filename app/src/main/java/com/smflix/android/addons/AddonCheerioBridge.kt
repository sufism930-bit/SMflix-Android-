package com.smflix.android.addons

import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong

/** Small, bounded DOM bridge for common cheerio selectors used by bundled Nuvio providers. */
internal class AddonCheerioBridge : QuickJsCheerioBridge {
    private val sequence = AtomicLong(1L)
    private val documents = LinkedHashMap<String, Document>(16, 0.75f, true)
    private val elements = LinkedHashMap<String, Element>(256, 0.75f, true)

    @Synchronized
    override fun load(html: String): String {
        require(html.toByteArray(Charsets.UTF_8).size <= MAX_HTML_BYTES) {
            "Provider HTML exceeds the local parser limit"
        }
        val id = "doc_" + sequence.getAndIncrement()
        documents[id] = Jsoup.parse(html)
        trimCaches()
        return id
    }

    @Synchronized
    override fun select(documentId: String, selector: String): String {
        val document = documents[documentId] ?: return "[]"
        return runCatching {
            val found = if (selector.isBlank()) emptyList() else document.select(selector).take(MAX_MATCHES)
            encodeElements(documentId, found, "select")
        }.getOrDefault("[]")
    }

    @Synchronized
    override fun find(documentId: String, elementId: String, selector: String): String {
        val element = elements[elementId] ?: return "[]"
        return runCatching {
            val found = if (selector.isBlank()) emptyList() else element.select(selector).take(MAX_MATCHES)
            encodeElements(documentId, found, "find")
        }.getOrDefault("[]")
    }

    @Synchronized
    override fun text(documentId: String, elementIds: String): String {
        val value = elementIds.split(',').asSequence()
            .filter(String::isNotBlank)
            .mapNotNull { elements[it]?.text() }
            .joinToString(" ")
        return value.take(MAX_TEXT_CHARS)
    }

    @Synchronized
    override fun html(documentId: String, elementId: String): String =
        if (elementId.isBlank()) documents[documentId]?.html().orEmpty().take(MAX_TEXT_CHARS)
        else elements[elementId]?.html().orEmpty().take(MAX_TEXT_CHARS)

    @Synchronized
    override fun innerHtml(documentId: String, elementId: String): String =
        elements[elementId]?.html().orEmpty().take(MAX_TEXT_CHARS)

    @Synchronized
    override fun attr(documentId: String, elementId: String, name: String): String {
        val element = elements[elementId] ?: return "__UNDEFINED__"
        return if (element.hasAttr(name)) element.attr(name).take(MAX_ATTRIBUTE_CHARS) else "__UNDEFINED__"
    }

    @Synchronized
    override fun next(documentId: String, elementId: String): String {
        val next = elements[elementId]?.nextElementSibling() ?: return "__NONE__"
        return rememberElement(documentId, "next", next)
    }

    @Synchronized
    override fun prev(documentId: String, elementId: String): String {
        val previous = elements[elementId]?.previousElementSibling() ?: return "__NONE__"
        return rememberElement(documentId, "prev", previous)
    }

    @Synchronized
    fun clear() {
        documents.clear()
        elements.clear()
    }

    private fun encodeElements(documentId: String, found: List<Element>, kind: String): String {
        val ids = JSONArray()
        found.forEachIndexed { index, element ->
            ids.put(rememberElement(documentId, kind + index, element))
        }
        return ids.toString()
    }

    private fun rememberElement(documentId: String, kind: String, element: Element): String {
        val id = "$documentId:$kind:" + sequence.getAndIncrement()
        elements[id] = element
        while (elements.size > MAX_CACHED_ELEMENTS) {
            val iterator = elements.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
        return id
    }

    private fun trimCaches() {
        while (documents.size > MAX_CACHED_DOCUMENTS) {
            val iterator = documents.entries.iterator()
            if (!iterator.hasNext()) break
            val oldId = iterator.next().key
            iterator.remove()
            elements.keys.removeAll { it.startsWith("$oldId:") }
        }
    }

    private companion object {
        const val MAX_HTML_BYTES = 1 * 1024 * 1024
        const val MAX_MATCHES = 500
        const val MAX_TEXT_CHARS = 256 * 1024
        const val MAX_ATTRIBUTE_CHARS = 8 * 1024
        const val MAX_CACHED_DOCUMENTS = 8
        const val MAX_CACHED_ELEMENTS = 4096
    }
}

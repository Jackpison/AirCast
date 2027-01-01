package com.aircast.core

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

internal object Xml {
    /** Parses untrusted XML. Documents that declare a DTD or entities are refused outright. */
    fun parse(text: String): Element {
        if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) {
            throw IOException("DTDs are not accepted")
        }
        try {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val builder = factory.newDocumentBuilder().apply { setErrorHandler(null) }
            return builder.parse(InputSource(StringReader(text.trimStart('\uFEFF', ' ', '\r', '\n', '\t')))).documentElement
        } catch (e: org.xml.sax.SAXException) {
            throw IOException("Bad XML", e)
        } catch (e: StackOverflowError) {
            throw IOException("Nested too deeply", e)
        }
    }

    fun escape(s: String) = buildString {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> if (c >= ' ' || c == '\n' || c == '\t') append(c)
        }
    }
}

internal val Node.simpleName: String get() = localName ?: nodeName.substringAfter(':')

internal fun Element.children(name: String? = null): List<Element> =
    (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>()
        .filter { name == null || it.simpleName == name }

/** First descendant with this local name, depth first. */
internal fun Element.find(name: String): Element? {
    for (c in children()) {
        if (c.simpleName == name) return c
        c.find(name)?.let { return it }
    }
    return null
}

internal fun Element.findAll(name: String): List<Element> =
    children().flatMap { (if (it.simpleName == name) listOf(it) else emptyList()) + it.findAll(name) }

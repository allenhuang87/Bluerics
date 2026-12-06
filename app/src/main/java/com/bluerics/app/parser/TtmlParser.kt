package com.bluerics.app.parser

import com.bluerics.app.model.LyricLine
import com.bluerics.app.model.LyricWord
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Parses Apple Music / lrc.red TTML synchronized lyrics XML.
 * Supports both line-level `<p begin="..." end="...">` and word-level `<span begin="..." end="...">`.
 */
object TtmlParser {

    fun parse(ttmlXml: String): List<LyricLine> {
        if (ttmlXml.isBlank()) return emptyList()

        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                // Prevent XXE while remaining compatible with Android's XML parser
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            val builder = factory.newDocumentBuilder()
            val document = builder.parse(ByteArrayInputStream(ttmlXml.toByteArray(Charsets.UTF_8)))
            val paragraphs = document.getElementsByTagNameNS("*", "p")
            val lines = mutableListOf<LyricLine>()

            for (i in 0 until paragraphs.length) {
                val pElem = paragraphs.item(i) as? Element ?: continue
                val beginAttr = pElem.getAttribute("begin")
                if (beginAttr.isBlank()) continue

                val startMs = parseTtmlTime(beginAttr) ?: continue
                val endMs = pElem.getAttribute("end").takeIf { it.isNotBlank() }?.let(::parseTtmlTime)

                val words = mutableListOf<LyricWord>()
                val textBuilder = StringBuilder()

                collectParagraphContent(pElem, words, textBuilder)

                val cleanText = textBuilder.toString().replace(Regex("""\s+"""), " ").trim()
                if (cleanText.isNotEmpty()) {
                    lines += LyricLine(
                        startMs = startMs,
                        endMs = endMs ?: words.lastOrNull()?.endMs,
                        text = cleanText,
                        words = words,
                    )
                }
            }

            val sorted = lines.sortedBy { it.startMs }
            sorted.mapIndexed { idx, line ->
                val computedEnd = line.endMs ?: sorted.getOrNull(idx + 1)?.startMs
                line.copy(endMs = computedEnd)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun collectParagraphContent(
        element: Element,
        words: MutableList<LyricWord>,
        textBuilder: StringBuilder,
    ) {
        val children = element.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            when (node.nodeType) {
                Node.TEXT_NODE -> {
                    val text = node.nodeValue.orEmpty()
                    if (text.isNotEmpty()) {
                        textBuilder.append(text)
                    }
                }
                Node.ELEMENT_NODE -> {
                    val child = node as Element
                    val localName = child.localName ?: child.tagName
                    if (localName.equals("span", ignoreCase = true)) {
                        val role = child.getAttributeNS("http://www.w3.org/ns/ttml#metadata", "role")
                            .ifBlank { child.getAttribute("ttm:role") }
                        // Skip phonetic/transliteration annotations inside spans to avoid duplicated text
                        if (role.equals("x-roman", ignoreCase = true) ||
                            role.equals("x-translation", ignoreCase = true)
                        ) {
                            continue
                        }

                        val spanBegin = child.getAttribute("begin")
                        val spanEnd = child.getAttribute("end")
                        if (spanBegin.isNotBlank()) {
                            val ws = parseTtmlTime(spanBegin)
                            val we = spanEnd.takeIf { it.isNotBlank() }?.let(::parseTtmlTime)
                            val spanText = child.textContent.orEmpty()
                            if (ws != null && spanText.isNotBlank()) {
                                words += LyricWord(
                                    startMs = ws,
                                    endMs = (we ?: ws).coerceAtLeast(ws),
                                    text = spanText,
                                )
                            }
                            textBuilder.append(spanText)
                        } else {
                            collectParagraphContent(child, words, textBuilder)
                        }
                    } else if (localName.equals("br", ignoreCase = true)) {
                        textBuilder.append(" ")
                    }
                }
            }
        }
    }

    internal fun parseTtmlTime(raw: String): Long? {
        val value = raw.trim()
        if (value.isEmpty()) return null

        // Milliseconds suffix: e.g., "12345ms"
        if (value.endsWith("ms", ignoreCase = true)) {
            return value.dropLast(2).toDoubleOrNull()?.toLong()
        }
        // Seconds suffix: e.g., "12.345s"
        if (value.endsWith("s", ignoreCase = true)) {
            return value.dropLast(1).toDoubleOrNull()?.let { (it * 1000.0).toLong() }
        }

        // Clock time: HH:MM:SS.mmm or MM:SS.mmm or SS.mmm
        val parts = value.split(":")
        return try {
            when (parts.size) {
                3 -> {
                    val h = parts[0].toLong()
                    val m = parts[1].toLong()
                    val s = parts[2].toDouble()
                    ((h * 3600L + m * 60L) * 1000L) + (s * 1000.0).toLong()
                }
                2 -> {
                    val m = parts[0].toLong()
                    val s = parts[1].toDouble()
                    (m * 60L * 1000L) + (s * 1000.0).toLong()
                }
                1 -> {
                    (parts[0].toDouble() * 1000.0).toLong()
                }
                else -> null
            }
        } catch (_: NumberFormatException) {
            null
        }
    }
}

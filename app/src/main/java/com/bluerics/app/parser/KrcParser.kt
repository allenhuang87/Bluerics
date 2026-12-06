package com.bluerics.app.parser

import com.bluerics.app.model.LyricLine
import com.bluerics.app.model.LyricWord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.util.Base64
import java.util.zip.InflaterInputStream

/**
 * Decodes and parses KuGou proprietary `.krc` lyrics:
 * Base64 -> strip 4-byte `krc1` header -> XOR with 16-byte static key -> Zlib inflate -> parse word timings.
 */
object KrcParser {

    // Standard KuGou KRC XOR decryption key
    private val KRC_XOR_KEY = byteArrayOf(
        0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2d, 0xce.toByte(), 0xd2.toByte(), 0x6e, 0x69
    )

    private val LINE_REGEX = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val WORD_REGEX = Regex("""<(\d+),(\d+),\d+>([^<]*)""")
    private val LANG_META_REGEX = Regex("""^\[language:([^]]+)]$""")
    private val json = Json { ignoreUnknownKeys = true }

    fun decodeBase64Krc(base64Content: String): String? {
        if (base64Content.isBlank()) return null
        return try {
            val cleaned = base64Content.replace("\n", "").replace("\r", "").trim()
            val rawBytes = Base64.getDecoder().decode(cleaned)
            if (rawBytes.size <= 4) return null

            val payload = rawBytes.copyOfRange(4, rawBytes.size)
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor KRC_XOR_KEY[i % KRC_XOR_KEY.size].toInt()).toByte()
            }

            ByteArrayInputStream(payload).use { bis ->
                InflaterInputStream(bis).use { inflater ->
                    inflater.bufferedReader(Charsets.UTF_8).readText()
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parseDecodedKrc(krcText: String): List<LyricLine> {
        if (krcText.isBlank()) return emptyList()

        val normalized = krcText
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")

        var translations: List<String> = emptyList()
        val parsedLines = mutableListOf<LyricLine>()

        for (rawLine in normalized.split("\n")) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val langMatch = LANG_META_REGEX.matchEntire(trimmed)
            if (langMatch != null) {
                translations = extractTranslations(langMatch.groupValues[1])
                continue
            }

            val lineMatch = LINE_REGEX.matchEntire(trimmed) ?: continue
            val startMs = lineMatch.groupValues[1].toLongOrNull() ?: continue
            val durationMs = lineMatch.groupValues[2].toLongOrNull() ?: 0L
            val content = lineMatch.groupValues[3]

            val words = mutableListOf<LyricWord>()
            val textBuilder = StringBuilder()

            val wordMatches = WORD_REGEX.findAll(content).toList()
            if (wordMatches.isEmpty()) {
                val plain = content.replace(Regex("""<[^>]+>"""), "").trim()
                textBuilder.append(plain)
            } else {
                for (wm in wordMatches) {
                    val wordOffset = wm.groupValues[1].toLongOrNull() ?: 0L
                    val wordDur = wm.groupValues[2].toLongOrNull() ?: 0L
                    val token = wm.groupValues[3]
                    textBuilder.append(token)
                    if (token.isNotBlank()) {
                        words += LyricWord(
                            startMs = startMs + wordOffset,
                            endMs = startMs + wordOffset + wordDur,
                            text = token,
                        )
                    }
                }
            }

            val cleanText = textBuilder.toString().trim()
            if (cleanText.isNotEmpty()) {
                parsedLines += LyricLine(
                    startMs = startMs,
                    endMs = startMs + durationMs,
                    text = cleanText,
                    words = words,
                )
            }
        }

        // Attach KuGou translation array if aligned with lyric lines
        return parsedLines.mapIndexed { idx, line ->
            val trans = translations.getOrNull(idx)?.takeIf { it.isNotBlank() && it != line.text }
            line.copy(translation = trans)
        }.sortedBy { it.startMs }
    }

    private fun extractTranslations(base64Json: String): List<String> {
        return try {
            val decoded = String(Base64.getDecoder().decode(base64Json.trim()), Charsets.UTF_8)
            val root = json.parseToJsonElement(decoded).jsonObject
            val contentArr = root["content"]?.jsonArray ?: return emptyList()
            // type == 1 is lyric translation (type == 0 is romaji/transliteration)
            val translationObj = contentArr
                .map { it.jsonObject }
                .firstOrNull { it["type"]?.jsonPrimitive?.intOrNull == 1 }
                ?: return emptyList()

            val lyricContent = translationObj["lyricContent"]?.jsonArray ?: return emptyList()
            lyricContent.map { lineElem ->
                lineElem.jsonArray.joinToString("") { it.jsonPrimitive.content }.trim()
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

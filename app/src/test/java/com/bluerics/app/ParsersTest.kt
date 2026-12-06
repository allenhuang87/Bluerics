package com.bluerics.app

import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.parser.KrcParser
import com.bluerics.app.parser.LrcParser
import com.bluerics.app.parser.TtmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DeflaterOutputStream

class ParsersTest {

    @Test
    fun `parses enhanced LRC from lrc red stripping inline tags while keeping word timing`() {
        val raw = """
            [ti:Never Gonna Give You Up (2022 Remaster)]
            [ar:Rick Astley]
            [00:19.79]<00:19.79>We're <00:20.05>no <00:20.30>strangers <00:20.83>to <00:21.08>love <00:23.05>
            [00:23.79]<00:23.79>You <00:24.02>know <00:24.28>the <00:24.52>rules <00:27.83>
        """.trimIndent()

        val result = LrcParser.parse(raw)
        assertTrue(result.isSynced)
        assertEquals("Never Gonna Give You Up (2022 Remaster)", result.title)
        assertEquals("Rick Astley", result.artist)
        assertEquals(2, result.lines.size)

        val first = result.lines[0]
        assertEquals(19_790L, first.startMs)
        assertEquals(23_050L, first.endMs)
        assertEquals("We're no strangers to love", first.text)
        assertFalse(first.text.contains("<"))
        assertEquals(5, first.words.size)
        assertEquals(19_790L, first.words[0].startMs)
        assertEquals("We're ", first.words[0].text)
    }

    @Test
    fun `parses multi-timestamp lines, offset tag, and bilingual translations`() {
        val raw = """
            [offset:500]
            [00:10.00][00:40.00]Hello world
            [00:10.00]你好世界
        """.trimIndent()

        val result = LrcParser.parse(raw)
        assertTrue(result.isSynced)
        assertEquals(2, result.lines.size)
        assertEquals(9_500L, result.lines[0].startMs)
        assertEquals("Hello world", result.lines[0].text)
        assertEquals("你好世界", result.lines[0].translation)
        assertEquals(39_500L, result.lines[1].startMs)
        assertEquals("Hello world", result.lines[1].text)
    }

    @Test
    fun `parses TTML with word spans and skips transliteration roles`() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body>
                <div>
                  <p begin="00:00:12.500" end="00:00:15.000">
                    <span begin="00:00:12.500" end="00:00:13.200">Never </span>
                    <span begin="00:00:13.200" end="00:00:14.000">gonna</span>
                    <span ttm:role="x-roman">neva gona</span>
                  </p>
                  <p begin="16.2s" end="19.5s">Give you up</p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val lines = TtmlParser.parse(xml)
        assertEquals(2, lines.size)
        assertEquals(12_500L, lines[0].startMs)
        assertEquals("Never gonna", lines[0].text)
        assertEquals(2, lines[0].words.size)
        assertEquals(16_200L, lines[1].startMs)
        assertEquals("Give you up", lines[1].text)
    }

    @Test
    fun `decodes XOR Zlib KuGou KRC binary payload with translations`() {
        val langJson = """{"content":[{"type":1,"lyricContent":[["你好世界"]]}]}"""
        val langBase64 = Base64.getEncoder().encodeToString(langJson.toByteArray(Charsets.UTF_8))
        val rawKrc = """
            [language:$langBase64]
            [12340,2500]<0,500,0>Hello <500,1000,0>world
        """.trimIndent()

        val encodedBase64 = encodeTestKrc(rawKrc)
        val decoded = KrcParser.decodeBase64Krc(encodedBase64)
        assertNotNull(decoded)

        val lines = KrcParser.parseDecodedKrc(decoded!!)
        assertEquals(1, lines.size)
        assertEquals(12_340L, lines[0].startMs)
        assertEquals(14_840L, lines[0].endMs)
        assertEquals("Hello world", lines[0].text)
        assertEquals("你好世界", lines[0].translation)
        assertEquals(2, lines[0].words.size)
        assertEquals(12_840L, lines[0].words[1].startMs)
    }

    @Test
    fun `binary search finds active lyric line accurately`() {
        val parsed = LrcParser.parse(
            """
            [00:10.00]Line 0
            [00:20.00]Line 1
            [00:30.00]Line 2
            """.trimIndent()
        )
        val doc = LyricsDocument(
            provider = LyricsProviderId.LRCLIB,
            trackTitle = "Test",
            artistName = "Artist",
            sourceUrl = "https://lrclib.net",
            isSynced = true,
            lines = parsed.lines,
        )

        assertEquals(-1, doc.findActiveLineIndex(5_000L))
        assertEquals(0, doc.findActiveLineIndex(10_000L))
        assertEquals(0, doc.findActiveLineIndex(19_999L))
        assertEquals(1, doc.findActiveLineIndex(20_000L))
        assertEquals(2, doc.findActiveLineIndex(95_000L))
    }

    companion object {
        private val KRC_KEY = byteArrayOf(
            0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47,
            0x51, 0x36, 0x31, 0x2d, 0xce.toByte(), 0xd2.toByte(), 0x6e, 0x69
        )

        fun encodeTestKrc(plainKrc: String): String {
            val deflated = ByteArrayOutputStream().use { bos ->
                DeflaterOutputStream(bos).use { dos ->
                    dos.write(plainKrc.toByteArray(Charsets.UTF_8))
                }
                bos.toByteArray()
            }
            for (i in deflated.indices) {
                deflated[i] = (deflated[i].toInt() xor KRC_KEY[i % KRC_KEY.size].toInt()).toByte()
            }
            val header = "krc1".toByteArray(Charsets.US_ASCII)
            val full = header + deflated
            return Base64.getEncoder().encodeToString(full)
        }
    }
}

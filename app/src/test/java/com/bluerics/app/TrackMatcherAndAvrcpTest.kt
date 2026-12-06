package com.bluerics.app

import com.bluerics.app.media.AvrcpMetadataFormatter
import com.bluerics.app.model.AvrcpFormatMode
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.LyricLine
import com.bluerics.app.model.TrackInfo
import com.bluerics.app.provider.TrackMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackMatcherAndAvrcpTest {

    @Test
    fun `cleans YouTube Music Topic artist and Spotify remaster suffixes`() {
        assertEquals("Rick Astley", TrackMatcher.cleanArtist("Rick Astley - Topic"))
        assertEquals("Bohemian Rhapsody", TrackMatcher.cleanTitle("Bohemian Rhapsody (Remastered 2011)"))
        assertEquals("Blinding Lights", TrackMatcher.cleanTitle("Blinding Lights [Official Audio]"))
        assertEquals("Daft Punk", TrackMatcher.primaryArtist("Daft Punk, Pharrell Williams"))
    }

    @Test
    fun `ranks original track above remix with mismatched duration`() {
        val target = TrackInfo(
            title = "Never Gonna Give You Up",
            artist = "Rick Astley - Topic",
            durationMs = 214_000L,
        )

        val exactScore = TrackMatcher.scoreCandidate(
            target = target,
            candidateTitle = "Never Gonna Give You Up (2022 Remaster)",
            candidateArtist = "Rick Astley",
            candidateDurationMs = 213_560L,
        )
        val remixScore = TrackMatcher.scoreCandidate(
            target = target,
            candidateTitle = "Never Gonna Give You Up (Cake Mix)",
            candidateArtist = "Rick Astley",
            candidateDurationMs = 346_120L,
        )

        assertTrue("Expected exactScore ($exactScore) > remixScore ($remixScore)", exactScore > remixScore + 40.0)
    }

    @Test
    fun `formats AVRCP metadata modes, mediaId cycling, translations, and max length`() {
        val track = TrackInfo(
            title = "Never Gonna Give You Up",
            artist = "Rick Astley",
            album = "Whenever You Need Somebody",
            durationMs = 214_000L,
        )
        val current = LyricLine(
            startMs = 43_000L,
            text = "Never gonna give you up",
            translation = "绝不会放弃你",
        )
        val next = LyricLine(
            startMs = 45_000L,
            text = "Never gonna let you down",
        )

        // 1. Classic CSDN / Car BT format
        val classic = AvrcpMetadataFormatter.format(
            track = track,
            currentLine = current,
            nextLine = next,
            lineIndex = 5,
            settings = BluericsSettings(
                avrcpFormatMode = AvrcpFormatMode.LYRIC_IN_TITLE_TRACK_IN_ARTIST,
                cycleMediaId = true,
            ),
        )
        assertEquals("Never gonna give you up", classic.title)
        assertEquals("Never Gonna Give You Up - Rick Astley", classic.artist)
        assertEquals("Whenever You Need Somebody", classic.album)

        val nextClassic = AvrcpMetadataFormatter.format(
            track = track,
            currentLine = next,
            nextLine = null,
            lineIndex = 6,
            settings = BluericsSettings(cycleMediaId = true),
        )
        assertNotEquals(classic.mediaId, nextClassic.mediaId)

        // 2. Dual-line scrolling lyrics mode with translation + max length
        val dual = AvrcpMetadataFormatter.format(
            track = track,
            currentLine = current,
            nextLine = next,
            lineIndex = 5,
            settings = BluericsSettings(
                avrcpFormatMode = AvrcpFormatMode.DUAL_LINE_LYRICS,
                showTranslationInBracket = true,
                maxLineLength = 20,
            ),
        )
        assertTrue(dual.title.length <= 20)
        assertTrue(dual.title.endsWith("…"))
        assertTrue(dual.artist.length <= 20)
        assertEquals("Never Gonna Give You Up - Rick Astley", dual.album)

        // 3. Before first lyric line falls back cleanly to original track info
        val intro = AvrcpMetadataFormatter.format(
            track = track,
            currentLine = null,
            nextLine = current,
            lineIndex = -1,
            settings = BluericsSettings(),
        )
        assertEquals("Never Gonna Give You Up", intro.title)
        assertEquals("Rick Astley", intro.artist)
    }
}

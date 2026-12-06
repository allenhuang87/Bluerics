package com.bluerics.app.media

import com.bluerics.app.model.AvrcpBroadcastPayload
import com.bluerics.app.model.AvrcpFormatMode
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.LyricLine
import com.bluerics.app.model.TrackInfo

/**
 * Formats live lyrics into standard Bluetooth AVRCP metadata fields (TITLE / ARTIST / ALBUM / MEDIA_ID),
 * following the AVRCP metadata-multiplexing convention used by car Bluetooth lyrics receivers.
 */
object AvrcpMetadataFormatter {

    fun format(
        track: TrackInfo,
        currentLine: LyricLine?,
        nextLine: LyricLine?,
        lineIndex: Int,
        settings: BluericsSettings,
        updateCount: Long = 0L,
    ): AvrcpBroadcastPayload {
        val rawLyric = currentLine?.let { buildLineText(it, settings) }?.takeIf { it.isNotBlank() }
        val nextLyric = nextLine?.let { buildLineText(it, settings) }?.takeIf { it.isNotBlank() }

        val trackSummary = if (track.artist.isNotBlank()) {
            "${track.title} - ${track.artist}"
        } else {
            track.title
        }

        val mediaId = if (settings.cycleMediaId) {
            "bluerics:${track.cacheKey.hashCode()}:$lineIndex"
        } else {
            "bluerics:${track.cacheKey.hashCode()}"
        }

        // Before the first vocal line or during instrumental breaks, display clean track metadata
        if (rawLyric == null) {
            return AvrcpBroadcastPayload(
                title = track.title,
                artist = track.artist,
                album = track.album,
                mediaId = mediaId,
                lineIndex = lineIndex,
                isBroadcasting = true,
                updateCount = updateCount,
            )
        }

        val lyricTitle = truncate(rawLyric, settings.maxLineLength)
        val truncatedNext = nextLyric?.let { truncate(it, settings.maxLineLength) }

        val (outTitle, outArtist, outAlbum) = when (settings.avrcpFormatMode) {
            AvrcpFormatMode.LYRIC_IN_TITLE_TRACK_IN_ARTIST -> Triple(
                lyricTitle,
                trackSummary,
                track.album,
            )

            AvrcpFormatMode.LYRIC_IN_TITLE_TRACK_IN_ALBUM -> Triple(
                lyricTitle,
                track.artist,
                track.title,
            )

            AvrcpFormatMode.DUAL_LINE_LYRICS -> Triple(
                lyricTitle,
                truncatedNext ?: trackSummary,
                trackSummary,
            )

            AvrcpFormatMode.LYRIC_ONLY_TITLE -> Triple(
                lyricTitle,
                track.artist,
                track.album,
            )
        }

        return AvrcpBroadcastPayload(
            title = outTitle,
            artist = outArtist,
            album = outAlbum,
            mediaId = mediaId,
            lineIndex = lineIndex,
            isBroadcasting = true,
            updateCount = updateCount,
        )
    }

    private fun buildLineText(line: LyricLine, settings: BluericsSettings): String {
        val base = line.text.trim()
        if (base.isEmpty()) return ""
        val translation = line.translation?.trim()
        return if (settings.showTranslationInBracket && !translation.isNullOrBlank()) {
            "$base ($translation)"
        } else {
            base
        }
    }

    private fun truncate(text: String, maxLen: Int): String {
        if (maxLen <= 0 || text.length <= maxLen) return text
        return text.take((maxLen - 1).coerceAtLeast(1)).trimEnd() + "…"
    }
}

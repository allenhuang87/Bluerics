package com.bluerics.app.parser

import com.bluerics.app.model.LyricLine
import com.bluerics.app.model.LyricWord

/**
 * Parses standard LRC and Enhanced LRC (ELRC) containing inline word timestamps
 * such as those returned by lrc.red:
 * `[00:19.79]<00:19.79>We're <00:20.05>no <00:20.30>strangers <00:23.05>`
 */
object LrcParser {

    // Matches [mm:ss], [mm:ss.xx], [mm:ss.xxx], [mm:ss:xx], or [hh:mm:ss.xx]
    private val LINE_TIMESTAMP_REGEX = Regex("""\[(\d{1,2}:)?(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

    // Matches inline ELRC word timestamps <mm:ss.xx> or <mm:ss.xxx>
    private val WORD_TIMESTAMP_REGEX = Regex("""<(\d{1,2}:)?(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")

    // Matches metadata tags like [ti:...], [ar:...], [offset:+500]
    private val META_TAG_REGEX = Regex("""^\[([a-zA-Z]+):(.*)]$""")

    data class ParseResult(
        val lines: List<LyricLine>,
        val isSynced: Boolean,
        val offsetMs: Long = 0L,
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
    )

    fun parse(rawContent: String): ParseResult {
        if (rawContent.isBlank()) {
            return ParseResult(emptyList(), isSynced = false)
        }

        val normalized = rawContent
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")

        var offsetMs = 0L
        var metaTitle: String? = null
        var metaArtist: String? = null
        var metaAlbum: String? = null

        val rawLines = normalized.split("\n")
        val timedEntries = mutableListOf<LyricLine>()
        val plainEntries = mutableListOf<String>()

        for (rawLine in rawLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val timestampMatches = LINE_TIMESTAMP_REGEX.findAll(trimmed).toList()
            if (timestampMatches.isEmpty()) {
                val metaMatch = META_TAG_REGEX.matchEntire(trimmed)
                if (metaMatch != null) {
                    val key = metaMatch.groupValues[1].lowercase()
                    val value = metaMatch.groupValues[2].trim()
                    when (key) {
                        "offset" -> offsetMs = value.toLongOrNull() ?: 0L
                        "ti" -> if (value.isNotEmpty()) metaTitle = value
                        "ar" -> if (value.isNotEmpty()) metaArtist = value
                        "al" -> if (value.isNotEmpty()) metaAlbum = value
                    }
                } else {
                    plainEntries += trimmed
                }
                continue
            }

            // Text content comes after the last leading/inline [...] tag
            val lastTagEnd = timestampMatches.last().range.last + 1
            val payload = if (lastTagEnd <= trimmed.length) trimmed.substring(lastTagEnd) else ""
            val (cleanText, parsedWords, explicitEndMs) = parseEnhancedPayload(payload)

            for (match in timestampMatches) {
                val rawTimeMs = parseTimeGroups(
                    hoursStr = match.groupValues[1],
                    minutesStr = match.groupValues[2],
                    secondsStr = match.groupValues[3],
                    fractionStr = match.groupValues[4],
                )
                timedEntries += LyricLine(
                    startMs = rawTimeMs,
                    endMs = explicitEndMs,
                    text = cleanText,
                    words = parsedWords,
                )
            }
        }

        if (timedEntries.isEmpty()) {
            val plainLines = plainEntries.map { LyricLine(startMs = 0L, text = it) }
            return ParseResult(
                lines = plainLines,
                isSynced = false,
                offsetMs = offsetMs,
                title = metaTitle,
                artist = metaArtist,
                album = metaAlbum,
            )
        }

        // Apply LRC [offset:] tag: positive offset means lyrics appear earlier
        val adjusted = timedEntries.map { line ->
            val shiftedStart = (line.startMs - offsetMs).coerceAtLeast(0L)
            val shiftedEnd = line.endMs?.let { (it - offsetMs).coerceAtLeast(shiftedStart) }
            val shiftedWords = line.words.map { word ->
                val ws = (word.startMs - offsetMs).coerceAtLeast(0L)
                val we = (word.endMs - offsetMs).coerceAtLeast(ws)
                word.copy(startMs = ws, endMs = we)
            }
            line.copy(startMs = shiftedStart, endMs = shiftedEnd, words = shiftedWords)
        }.sortedBy { it.startMs }

        // Merge lines sharing exact same start timestamp (common pattern for bilingual translations)
        val merged = mutableListOf<LyricLine>()
        for (line in adjusted) {
            val prev = merged.lastOrNull()
            if (prev != null && prev.startMs == line.startMs && prev.text.isNotBlank() && line.text.isNotBlank()) {
                if (prev.translation == null && prev.text != line.text) {
                    merged[merged.lastIndex] = prev.copy(translation = line.text)
                }
            } else {
                merged += line
            }
        }

        // Populate missing endMs from next line startMs
        val finalized = merged.mapIndexed { index, line ->
            val nextStart = merged.getOrNull(index + 1)?.startMs
            val computedEnd = line.endMs ?: nextStart
            line.copy(endMs = computedEnd)
        }

        return ParseResult(
            lines = finalized,
            isSynced = true,
            offsetMs = offsetMs,
            title = metaTitle,
            artist = metaArtist,
            album = metaAlbum,
        )
    }

    private data class EnhancedPayload(
        val cleanText: String,
        val words: List<LyricWord>,
        val endMs: Long?,
    )

    private fun parseEnhancedPayload(payload: String): EnhancedPayload {
        val wordMatches = WORD_TIMESTAMP_REGEX.findAll(payload).toList()
        if (wordMatches.isEmpty()) {
            return EnhancedPayload(
                cleanText = payload.trim(),
                words = emptyList(),
                endMs = null,
            )
        }

        val words = mutableListOf<LyricWord>()
        val cleanBuilder = StringBuilder()

        // Any text before the first <...> token
        val leadingText = payload.substring(0, wordMatches.first().range.first)
        if (leadingText.isNotEmpty()) {
            cleanBuilder.append(leadingText)
        }

        var trailingEndMs: Long? = null

        for (i in wordMatches.indices) {
            val match = wordMatches[i]
            val startMs = parseTimeGroups(
                hoursStr = match.groupValues[1],
                minutesStr = match.groupValues[2],
                secondsStr = match.groupValues[3],
                fractionStr = match.groupValues[4],
            )
            val textStart = match.range.last + 1
            val textEnd = if (i + 1 < wordMatches.size) wordMatches[i + 1].range.first else payload.length
            val segment = payload.substring(textStart, textEnd)

            if (segment.isEmpty() && i == wordMatches.lastIndex) {
                // Trailing end timestamp like `<00:23.05>` at end of ELRC line
                trailingEndMs = startMs
                continue
            }

            cleanBuilder.append(segment)

            val nextTimeMs = if (i + 1 < wordMatches.size) {
                val nm = wordMatches[i + 1]
                parseTimeGroups(
                    hoursStr = nm.groupValues[1],
                    minutesStr = nm.groupValues[2],
                    secondsStr = nm.groupValues[3],
                    fractionStr = nm.groupValues[4],
                )
            } else {
                startMs + 500L
            }

            if (segment.isNotBlank()) {
                words += LyricWord(
                    startMs = startMs,
                    endMs = nextTimeMs.coerceAtLeast(startMs),
                    text = segment,
                )
            }
        }

        val cleanText = cleanBuilder.toString().replace(Regex("""\s+"""), " ").trim()
        return EnhancedPayload(
            cleanText = cleanText,
            words = words,
            endMs = trailingEndMs ?: words.lastOrNull()?.endMs,
        )
    }

    private fun parseTimeGroups(
        hoursStr: String,
        minutesStr: String,
        secondsStr: String,
        fractionStr: String,
    ): Long {
        val hours = hoursStr.removeSuffix(":").toLongOrNull() ?: 0L
        val minutes = minutesStr.toLongOrNull() ?: 0L
        val seconds = secondsStr.toLongOrNull() ?: 0L
        val millis = when (fractionStr.length) {
            0 -> 0L
            1 -> (fractionStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fractionStr.toLongOrNull() ?: 0L) * 10L
            else -> fractionStr.take(3).toLongOrNull() ?: 0L
        }
        return ((hours * 3600L + minutes * 60L + seconds) * 1000L) + millis
    }
}

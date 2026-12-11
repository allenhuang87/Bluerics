package com.bluerics.app.source

/** Filename helpers shared by the folder browser and the lyrics lookup. */
object MusicFiles {
    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "ape", "wma",
    )

    fun isAudio(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXTENSIONS
    }

    /** "Song.flac" -> "Song". Returns the input when it has no extension. */
    fun baseName(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot <= 0) fileName else fileName.substring(0, dot)
    }

    /** Candidate .lrc file names for [audioFileName], most likely first. */
    fun lyricsFileNames(audioFileName: String): List<String> {
        val base = baseName(audioFileName)
        return listOf("$base.lrc", "$base.LRC")
    }

    /** Turns "01 - Song Name" into "Song Name". Keeps the text when there is no leading number. */
    fun titleFromFileName(fileName: String): String {
        var title = baseName(fileName)
        title = title.replace(Regex("""^\d{1,3}\s*[-._)\s]\s*"""), "").trim()
        title = title.replace(Regex("""^Track\s*\d+\s*[-._]\s*""", RegexOption.IGNORE_CASE), "").trim()
        return title.ifBlank { baseName(fileName) }
    }

    /** Splits "Artist - Title" into a pair. Returns null for the artist when there is no separator. */
    fun artistAndTitle(fileName: String): Pair<String?, String> {
        val base = baseName(fileName)
        val stripped = base.replace(Regex("""^\d{1,3}\s*[-._)\s]\s*"""), "")
        val match = Regex("""^(.+?)\s+-\s+(.+)$""").matchEntire(stripped)
        return if (match != null) {
            match.groupValues[1].trim() to match.groupValues[2].trim()
        } else {
            null to stripped.ifBlank { base }
        }
    }
}

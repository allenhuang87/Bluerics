package com.bluerics.app.provider

import com.bluerics.app.model.TrackInfo
import kotlin.math.abs

/**
 * Normalizes noisy streaming metadata (Spotify remaster suffixes, YouTube Music "- Topic",
 * featured artists) and scores candidate search hits by title, artist, and duration match.
 */
object TrackMatcher {

    private val PAREN_NOISE_REGEX = Regex(
        """\s*[\(\[](?:remaster(?:ed)?|official\s*(?:video|audio|lyric\s*video|mv)?|lyric\s*video|audio|hd|hq|explicit|clean|radio\s*edit|single\s*version|album\s*version|deluxe|bonus\s*track|live(?:\s+at.*)?|feat\.?[^)\]]*|ft\.?[^)\]]*|\d{4}\s*remaster(?:ed)?).*?[\)\]]""",
        RegexOption.IGNORE_CASE
    )
    private val DASH_NOISE_REGEX = Regex(
        """\s*[-–—]\s*(?:remaster(?:ed)?(?:\s*\d{4})?|\d{4}\s*remaster(?:ed)?|radio\s*edit|single\s*version|album\s*version|explicit|clean|official\s*(?:audio|video)|mono|stereo)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val FEAT_SUFFIX_REGEX = Regex(
        """\s+(?:feat\.?|ft\.?|featuring)\s+.*$""",
        RegexOption.IGNORE_CASE
    )
    private val YT_TOPIC_REGEX = Regex("""\s*-\s*Topic\s*$""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM_REGEX = Regex("""[^\p{L}\p{N}\s]""")

    fun cleanTitle(rawTitle: String): String {
        var s = rawTitle.trim()
        s = PAREN_NOISE_REGEX.replace(s, " ")
        s = DASH_NOISE_REGEX.replace(s, "")
        s = FEAT_SUFFIX_REGEX.replace(s, "")
        return s.replace(Regex("""\s+"""), " ").trim().ifBlank { rawTitle.trim() }
    }

    fun cleanArtist(rawArtist: String): String {
        var s = rawArtist.trim()
        s = YT_TOPIC_REGEX.replace(s, "")
        // Often Spotify/YT Music sends "Artist A, Artist B" or "Artist A • Album"; keep primary artist for cleaner matching
        if (s.contains("•")) {
            s = s.substringBefore("•").trim()
        }
        return s.replace(Regex("""\s+"""), " ").trim().ifBlank { rawArtist.trim() }
    }

    fun primaryArtist(rawArtist: String): String {
        val cleaned = cleanArtist(rawArtist)
        return cleaned
            .split(",", "&", ";", " x ", " X ", " feat.", " ft.", "/")
            .firstOrNull { it.isNotBlank() }
            ?.trim()
            ?: cleaned
    }

    fun normalizeForComparison(text: String): String =
        NON_ALNUM_REGEX.replace(text.lowercase(), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    /**
     * Scores a candidate track against the target [TrackInfo].
     * Higher is better; negative scores indicate a poor mismatch (e.g., DJ mix / wrong duration).
     */
    fun scoreCandidate(
        target: TrackInfo,
        candidateTitle: String,
        candidateArtist: String,
        candidateDurationMs: Long? = null,
    ): Double {
        val targetTitleNorm = normalizeForComparison(cleanTitle(target.title))
        val targetRawTitleNorm = normalizeForComparison(target.title)
        val candTitleNorm = normalizeForComparison(cleanTitle(candidateTitle))
        val candRawTitleNorm = normalizeForComparison(candidateTitle)

        val targetArtistNorm = normalizeForComparison(cleanArtist(target.artist))
        val targetPrimaryArtistNorm = normalizeForComparison(primaryArtist(target.artist))
        val candArtistNorm = normalizeForComparison(cleanArtist(candidateArtist))

        var score = 0.0

        // 1. Title similarity (up to 50 points)
        score += when {
            candRawTitleNorm == targetRawTitleNorm -> 52.0
            candTitleNorm == targetTitleNorm && targetTitleNorm.isNotEmpty() -> 48.0
            else -> tokenOverlap(targetTitleNorm, candTitleNorm) * 44.0
        }

        // Penalize unintended remix/karaoke/instrumental/live versions if target wasn't asking for them
        val undesiredKeywords = listOf("remix", "mix", "karaoke", "instrumental", "pianoforte", "acoustic", "live", "sped up", "slowed", "cover")
        for (kw in undesiredKeywords) {
            val candHas = candRawTitleNorm.contains(kw)
            val targetHas = targetRawTitleNorm.contains(kw)
            if (candHas && !targetHas) {
                score -= 18.0
            }
        }

        // 2. Artist similarity (up to 35 points)
        if (targetArtistNorm.isNotEmpty()) {
            score += when {
                candArtistNorm == targetArtistNorm || candArtistNorm == targetPrimaryArtistNorm -> 35.0
                candArtistNorm.contains(targetPrimaryArtistNorm) || targetArtistNorm.contains(candArtistNorm) -> 28.0
                else -> tokenOverlap(targetArtistNorm, candArtistNorm) * 30.0
            }
        }

        // 3. Duration closeness (up to +25 points, or heavy penalty if far off)
        if (target.durationMs > 5_000L && candidateDurationMs != null && candidateDurationMs > 5_000L) {
            val diffSec = abs(target.durationMs - candidateDurationMs) / 1000.0
            score += when {
                diffSec <= 2.0 -> 25.0
                diffSec <= 5.0 -> 18.0
                diffSec <= 10.0 -> 8.0
                diffSec <= 20.0 -> -5.0
                else -> -35.0
            }
        }

        return score
    }

    private fun tokenOverlap(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val tokensA = a.split(" ").filter { it.isNotEmpty() }.toSet()
        val tokensB = b.split(" ").filter { it.isNotEmpty() }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0.0
        val intersection = tokensA.intersect(tokensB).size.toDouble()
        val union = tokensA.union(tokensB).size.toDouble()
        return intersection / union
    }
}

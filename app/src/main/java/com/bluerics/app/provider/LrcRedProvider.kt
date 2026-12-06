package com.bluerics.app.provider

import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.TrackInfo
import com.bluerics.app.parser.LrcParser
import com.bluerics.app.parser.TtmlParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Lyrics provider for https://lrc.red
 *
 * API endpoints:
 * - Search: GET /search.json?q={query}
 * - Synced LRC (ELRC): GET /s/{isrc}.lrc
 * - Synced TTML fallback: GET /s/{isrc}.ttml
 *
 * Terms of use compliance:
 * - Sends identifying User-Agent with app name, link, and contact email.
 * - Attaches attribution URL https://lrc.red/s/{isrc} for UI credit display.
 */
class LrcRedProvider(
    private val client: OkHttpClient,
    private val baseUrl: String = "https://lrc.red",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) : LyricsProvider {

    override val id: LyricsProviderId = LyricsProviderId.LRC_RED

    @Serializable
    private data class SearchResponse(
        val hits: List<Hit> = emptyList(),
    )

    @Serializable
    private data class Hit(
        val isrc: String = "",
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val duration: Double? = null,
    )

    override suspend fun fetchLyrics(track: TrackInfo): LyricsDocument? = withContext(Dispatchers.IO) {
        val cleanTitle = TrackMatcher.cleanTitle(track.title)
        val primaryArtist = TrackMatcher.primaryArtist(track.artist)
        val queries = buildList {
            if (primaryArtist.isNotBlank()) add("$primaryArtist $cleanTitle")
            if (cleanTitle.isNotBlank()) add(cleanTitle)
        }.distinct()

        val allHits = linkedMapOf<String, Hit>()
        for (q in queries) {
            val hits = searchHits(q)
            for (h in hits) {
                if (h.isrc.isNotBlank()) {
                    allHits.putIfAbsent(h.isrc, h)
                }
            }
            if (allHits.isNotEmpty()) break
        }

        if (allHits.isEmpty()) return@withContext null

        val ranked = allHits.values
            .map { hit ->
                val durMs = hit.duration?.let { (it * 1000.0).toLong() }
                hit to TrackMatcher.scoreCandidate(track, hit.title, hit.artist, durMs)
            }
            .filter { it.second >= 18.0 }
            .sortedByDescending { it.second }
            .take(3)

        for ((hit, _) in ranked) {
            val doc = downloadByIsrc(
                isrc = hit.isrc,
                title = hit.title.ifBlank { track.title },
                artist = hit.artist.ifBlank { track.artist },
                album = hit.album.ifBlank { track.album },
                durationMs = hit.duration?.let { (it * 1000.0).toLong() } ?: track.durationMs.takeIf { it > 0L },
            )
            if (doc != null && doc.lines.isNotEmpty()) {
                return@withContext doc
            }
        }
        null
    }

    override suspend fun search(query: String): List<LyricsSearchCandidate> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        searchHits(query).take(12).map { hit ->
            LyricsSearchCandidate(
                provider = LyricsProviderId.LRC_RED,
                id = hit.isrc,
                title = hit.title,
                artist = hit.artist,
                album = hit.album,
                durationMs = hit.duration?.let { (it * 1000.0).toLong() },
            )
        }
    }

    override suspend fun fetchCandidate(candidate: LyricsSearchCandidate): LyricsDocument? =
        withContext(Dispatchers.IO) {
            if (candidate.id.isBlank()) return@withContext null
            downloadByIsrc(
                isrc = candidate.id,
                title = candidate.title,
                artist = candidate.artist,
                album = candidate.album,
                durationMs = candidate.durationMs,
            )
        }

    private fun searchHits(query: String): List<Hit> {
        val url = "${baseUrl.trimEnd('/')}/search.json".toHttpUrlOrNull()
            ?.newBuilder()
            ?.addQueryParameter("q", query)
            ?.build()
            ?: return emptyList()

        val body = executeGet(url.toString()) ?: return emptyList()
        return runCatching { json.decodeFromString<SearchResponse>(body).hits }
            .getOrDefault(emptyList())
    }

    private fun downloadByIsrc(
        isrc: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long?,
    ): LyricsDocument? {
        val base = baseUrl.trimEnd('/')
        val sourcePageUrl = "https://lrc.red/s/$isrc"

        // 1. Prefer .lrc (lrc.red serves Enhanced LRC with both line and word timestamps)
        val lrcBody = executeGet("$base/s/$isrc.lrc")
        if (!lrcBody.isNullOrBlank()) {
            val parsed = LrcParser.parse(lrcBody)
            if (parsed.isSynced && parsed.lines.isNotEmpty()) {
                return LyricsDocument(
                    provider = LyricsProviderId.LRC_RED,
                    trackTitle = title,
                    artistName = artist,
                    albumName = album.ifBlank { null },
                    durationMs = durationMs,
                    sourceUrl = sourcePageUrl,
                    isSynced = true,
                    lines = parsed.lines,
                )
            }
        }

        // 2. Fallback to .ttml if .lrc isn't present
        val ttmlBody = executeGet("$base/s/$isrc.ttml")
        if (!ttmlBody.isNullOrBlank()) {
            val lines = TtmlParser.parse(ttmlBody)
            if (lines.isNotEmpty()) {
                return LyricsDocument(
                    provider = LyricsProviderId.LRC_RED,
                    trackTitle = title,
                    artistName = artist,
                    albumName = album.ifBlank { null },
                    durationMs = durationMs,
                    sourceUrl = sourcePageUrl,
                    isSynced = true,
                    lines = lines,
                )
            }
        }

        return null
    }

    private fun executeGet(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, application/xml;q=0.9, */*;q=0.8")
            .get()
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val USER_AGENT =
            "Bluerics/1.0 (https://github.com/h9wrd/Bluerics; h9wrd@users.noreply.github.com)"
    }
}

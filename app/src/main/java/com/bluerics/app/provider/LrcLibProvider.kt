package com.bluerics.app.provider

import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.TrackInfo
import com.bluerics.app.parser.LrcParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.math.roundToInt

/**
 * Lyrics provider for https://lrclib.net
 *
 * API endpoints:
 * - Exact lookup: GET /api/get?track_name=...&artist_name=...&album_name=...&duration=...
 * - Search: GET /api/search?track_name=...&artist_name=... (or ?q=...)
 * - Fetch by ID: GET /api/get/{id}
 */
class LrcLibProvider(
    private val client: OkHttpClient,
    private val baseUrl: String = "https://lrclib.net",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) : LyricsProvider {

    override val id: LyricsProviderId = LyricsProviderId.LRCLIB

    @Serializable
    private data class LrcLibRecord(
        val id: Long = 0L,
        val name: String? = null,
        val trackName: String? = null,
        val artistName: String? = null,
        val albumName: String? = null,
        val duration: Double? = null,
        val instrumental: Boolean = false,
        val plainLyrics: String? = null,
        val syncedLyrics: String? = null,
    ) {
        val resolvedTitle: String get() = trackName ?: name ?: ""
        val resolvedArtist: String get() = artistName ?: ""
        val durationMs: Long? get() = duration?.let { (it * 1000.0).toLong() }
    }

    override suspend fun fetchLyrics(track: TrackInfo): LyricsDocument? = withContext(Dispatchers.IO) {
        val cleanTitle = TrackMatcher.cleanTitle(track.title)
        val cleanArtist = TrackMatcher.cleanArtist(track.artist)
        val primaryArtist = TrackMatcher.primaryArtist(track.artist)

        // 1. Try fast exact match endpoint first
        val exact = queryExact(
            trackName = cleanTitle,
            artistName = cleanArtist.ifBlank { primaryArtist },
            albumName = track.album.takeIf { it.isNotBlank() },
            durationSec = track.durationMs.takeIf { it > 5_000L }?.let { (it / 1000.0).roundToInt() },
        )
        if (exact != null && (!exact.syncedLyrics.isNullOrBlank() || exact.instrumental)) {
            return@withContext recordToDocument(exact, track)
        }

        // 2. Fallback to structured search (tolerates slight duration differences on YT Music / Spotify)
        val candidates = mutableListOf<LrcLibRecord>()
        if (cleanTitle.isNotBlank()) {
            candidates += querySearch(trackName = cleanTitle, artistName = primaryArtist.takeIf { it.isNotBlank() })
        }
        if (candidates.isEmpty()) {
            val q = listOf(primaryArtist, cleanTitle).filter { it.isNotBlank() }.joinToString(" ")
            if (q.isNotBlank()) {
                candidates += querySearch(generalQuery = q)
            }
        }

        if (candidates.isEmpty()) {
            return@withContext exact?.let { recordToDocument(it, track) }
        }

        val best = candidates
            .distinctBy { it.id }
            .map { rec ->
                var score = TrackMatcher.scoreCandidate(
                    target = track,
                    candidateTitle = rec.resolvedTitle,
                    candidateArtist = rec.resolvedArtist,
                    candidateDurationMs = rec.durationMs,
                )
                if (!rec.syncedLyrics.isNullOrBlank()) score += 20.0
                else if (rec.instrumental) score += 5.0
                rec to score
            }
            .filter { it.second >= 20.0 }
            .maxByOrNull { it.second }
            ?.first

        best?.let { recordToDocument(it, track) } ?: exact?.let { recordToDocument(it, track) }
    }

    override suspend fun search(query: String): List<LyricsSearchCandidate> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        querySearch(generalQuery = query)
            .sortedByDescending { !it.syncedLyrics.isNullOrBlank() }
            .take(12)
            .map { rec ->
                LyricsSearchCandidate(
                    provider = LyricsProviderId.LRCLIB,
                    id = rec.id.toString(),
                    title = rec.resolvedTitle,
                    artist = rec.resolvedArtist,
                    album = rec.albumName.orEmpty(),
                    durationMs = rec.durationMs,
                )
            }
    }

    override suspend fun fetchCandidate(candidate: LyricsSearchCandidate): LyricsDocument? =
        withContext(Dispatchers.IO) {
            val idLong = candidate.id.toLongOrNull() ?: return@withContext null
            val url = "${baseUrl.trimEnd('/')}/api/get/$idLong"
            val body = executeGet(url) ?: return@withContext null
            val record = runCatching { json.decodeFromString<LrcLibRecord>(body) }.getOrNull()
                ?: return@withContext null
            recordToDocument(record, null)
        }

    private fun queryExact(
        trackName: String,
        artistName: String,
        albumName: String?,
        durationSec: Int?,
    ): LrcLibRecord? {
        if (trackName.isBlank() || artistName.isBlank()) return null
        val builder = "${baseUrl.trimEnd('/')}/api/get".toHttpUrlOrNull()?.newBuilder() ?: return null
        builder.addQueryParameter("track_name", trackName)
        builder.addQueryParameter("artist_name", artistName)
        if (!albumName.isNullOrBlank()) {
            builder.addQueryParameter("album_name", albumName)
        }
        if (durationSec != null && durationSec > 0) {
            builder.addQueryParameter("duration", durationSec.toString())
        }
        val body = executeGet(builder.build().toString()) ?: return null
        return runCatching { json.decodeFromString<LrcLibRecord>(body) }.getOrNull()
    }

    private fun querySearch(
        generalQuery: String? = null,
        trackName: String? = null,
        artistName: String? = null,
    ): List<LrcLibRecord> {
        val builder = "${baseUrl.trimEnd('/')}/api/search".toHttpUrlOrNull()?.newBuilder()
            ?: return emptyList()
        if (!generalQuery.isNullOrBlank()) {
            builder.addQueryParameter("q", generalQuery)
        } else {
            if (!trackName.isNullOrBlank()) builder.addQueryParameter("track_name", trackName)
            if (!artistName.isNullOrBlank()) builder.addQueryParameter("artist_name", artistName)
        }
        val body = executeGet(builder.build().toString()) ?: return emptyList()
        return runCatching { json.decodeFromString<List<LrcLibRecord>>(body) }
            .getOrDefault(emptyList())
    }

    private fun recordToDocument(record: LrcLibRecord, fallbackTrack: TrackInfo?): LyricsDocument? {
        val title = record.resolvedTitle.ifBlank { fallbackTrack?.title.orEmpty() }
        val artist = record.resolvedArtist.ifBlank { fallbackTrack?.artist.orEmpty() }
        val album = record.albumName?.takeIf { it.isNotBlank() } ?: fallbackTrack?.album?.takeIf { it.isNotBlank() }
        val sourceUrl = if (record.id > 0L) "https://lrclib.net/api/get/${record.id}" else "https://lrclib.net"

        if (!record.syncedLyrics.isNullOrBlank()) {
            val parsed = LrcParser.parse(record.syncedLyrics)
            if (parsed.lines.isNotEmpty()) {
                return LyricsDocument(
                    provider = LyricsProviderId.LRCLIB,
                    trackTitle = title,
                    artistName = artist,
                    albumName = album,
                    durationMs = record.durationMs ?: fallbackTrack?.durationMs?.takeIf { it > 0L },
                    sourceUrl = sourceUrl,
                    isSynced = parsed.isSynced,
                    lines = parsed.lines,
                    instrumental = false,
                )
            }
        }

        if (record.instrumental) {
            return LyricsDocument(
                provider = LyricsProviderId.LRCLIB,
                trackTitle = title,
                artistName = artist,
                albumName = album,
                durationMs = record.durationMs ?: fallbackTrack?.durationMs?.takeIf { it > 0L },
                sourceUrl = sourceUrl,
                isSynced = true,
                lines = emptyList(),
                instrumental = true,
            )
        }

        if (!record.plainLyrics.isNullOrBlank()) {
            val parsed = LrcParser.parse(record.plainLyrics)
            if (parsed.lines.isNotEmpty()) {
                return LyricsDocument(
                    provider = LyricsProviderId.LRCLIB,
                    trackTitle = title,
                    artistName = artist,
                    albumName = album,
                    durationMs = record.durationMs ?: fallbackTrack?.durationMs?.takeIf { it > 0L },
                    sourceUrl = sourceUrl,
                    isSynced = false,
                    lines = parsed.lines,
                    instrumental = false,
                )
            }
        }

        return null
    }

    private fun executeGet(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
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
        const val USER_AGENT = "Bluerics/1.0 (https://github.com/h9wrd/Bluerics)"
    }
}

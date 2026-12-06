package com.bluerics.app.provider

import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.TrackInfo
import com.bluerics.app.parser.KrcParser
import com.bluerics.app.parser.LrcParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64

/**
 * Lyrics provider for KuGou Music.
 *
 * Flow:
 * 1. Direct HTTPS candidate lookup:
 *    GET https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword={artist} - {title}&duration={durationMs}
 * 2. Optional song-hash fallback via mobilecdn.kugou.com if direct search yields no candidates.
 * 3. Download word-synced `.krc` (XOR + Zlib) via https://lyrics.kugou.com/download?fmt=krc
 *    with automatic fallback to standard `.lrc` (fmt=lrc).
 */
class KuGouProvider(
    private val client: OkHttpClient,
    private val lyricsBaseUrl: String = "https://lyrics.kugou.com",
    private val songSearchBaseUrl: String = "http://mobilecdn.kugou.com",
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) : LyricsProvider {

    override val id: LyricsProviderId = LyricsProviderId.KUGOU

    @Serializable
    private data class CandidateSearchResponse(
        val candidates: List<KuGouCandidate> = emptyList(),
    )

    @Serializable
    private data class KuGouCandidate(
        val id: String = "",
        val accesskey: String = "",
        val song: String = "",
        val singer: String = "",
        val duration: Long = 0L,
        val score: Int = 0,
    )

    @Serializable
    private data class DownloadResponse(
        val content: String = "",
        val fmt: String = "",
    )

    @Serializable
    private data class SongSearchResponse(
        val data: SongSearchData? = null,
    )

    @Serializable
    private data class SongSearchData(
        val info: List<SongItem> = emptyList(),
    )

    @Serializable
    private data class SongItem(
        val hash: String = "",
        @SerialName("songname") val songName: String = "",
        @SerialName("singername") val singerName: String = "",
        val duration: Long = 0L, // seconds
    )

    override suspend fun fetchLyrics(track: TrackInfo): LyricsDocument? = withContext(Dispatchers.IO) {
        val cleanTitle = TrackMatcher.cleanTitle(track.title)
        val primaryArtist = TrackMatcher.primaryArtist(track.artist)
        val keyword = if (primaryArtist.isNotBlank()) "$primaryArtist - $cleanTitle" else cleanTitle

        // 1. Direct KuGou lyrics search (with duration first, then without duration if empty)
        var candidates = searchLyricsCandidates(
            keyword = keyword,
            durationMs = track.durationMs.takeIf { it > 5_000L },
            hash = null,
        )
        if (candidates.isEmpty() && track.durationMs > 5_000L) {
            candidates = searchLyricsCandidates(keyword = keyword, durationMs = null, hash = null)
        }

        // 2. Fallback: look up song hash via KuGou song search
        if (candidates.isEmpty()) {
            val songs = searchSongs("$primaryArtist $cleanTitle".trim())
            val bestSong = songs.maxByOrNull { s ->
                TrackMatcher.scoreCandidate(track, s.songName, s.singerName, s.duration * 1000L)
            }
            if (bestSong != null && bestSong.hash.isNotBlank()) {
                candidates = searchLyricsCandidates(
                    keyword = "${bestSong.singerName} - ${bestSong.songName}",
                    durationMs = bestSong.duration.takeIf { it > 0L }?.times(1000L),
                    hash = bestSong.hash,
                )
            }
        }

        if (candidates.isEmpty()) return@withContext null

        val ranked = candidates
            .filter { it.id.isNotBlank() && it.accesskey.isNotBlank() }
            .map { cand ->
                val baseScore = TrackMatcher.scoreCandidate(
                    target = track,
                    candidateTitle = cand.song,
                    candidateArtist = cand.singer,
                    candidateDurationMs = cand.duration.takeIf { it > 0L },
                )
                cand to (baseScore + (cand.score.coerceIn(0, 100) * 0.08))
            }
            .filter { it.second >= 18.0 }
            .sortedByDescending { it.second }
            .take(3)

        for ((cand, _) in ranked) {
            val doc = downloadLyrics(
                id = cand.id,
                accessKey = cand.accesskey,
                title = cand.song.ifBlank { track.title },
                artist = cand.singer.ifBlank { track.artist },
                album = track.album.takeIf { it.isNotBlank() },
                durationMs = cand.duration.takeIf { it > 0L } ?: track.durationMs.takeIf { it > 0L },
            )
            if (doc != null && doc.lines.isNotEmpty()) {
                return@withContext doc
            }
        }
        null
    }

    override suspend fun search(query: String): List<LyricsSearchCandidate> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        searchLyricsCandidates(keyword = query, durationMs = null, hash = null)
            .filter { it.id.isNotBlank() && it.accesskey.isNotBlank() }
            .take(12)
            .map { cand ->
                LyricsSearchCandidate(
                    provider = LyricsProviderId.KUGOU,
                    id = cand.id,
                    title = cand.song,
                    artist = cand.singer,
                    durationMs = cand.duration.takeIf { it > 0L },
                    extraAccessKey = cand.accesskey,
                )
            }
    }

    override suspend fun fetchCandidate(candidate: LyricsSearchCandidate): LyricsDocument? =
        withContext(Dispatchers.IO) {
            val key = candidate.extraAccessKey ?: return@withContext null
            downloadLyrics(
                id = candidate.id,
                accessKey = key,
                title = candidate.title,
                artist = candidate.artist,
                album = candidate.album.takeIf { it.isNotBlank() },
                durationMs = candidate.durationMs,
            )
        }

    private fun searchLyricsCandidates(
        keyword: String,
        durationMs: Long?,
        hash: String?,
    ): List<KuGouCandidate> {
        val builder = "${lyricsBaseUrl.trimEnd('/')}/search".toHttpUrlOrNull()?.newBuilder()
            ?: return emptyList()
        builder.addQueryParameter("ver", "1")
        builder.addQueryParameter("man", "yes")
        builder.addQueryParameter("client", "pc")
        builder.addQueryParameter("keyword", keyword)
        if (durationMs != null && durationMs > 0L) {
            builder.addQueryParameter("duration", durationMs.toString())
        }
        if (!hash.isNullOrBlank()) {
            builder.addQueryParameter("hash", hash)
        }

        val body = executeGet(builder.build().toString()) ?: return emptyList()
        return runCatching { json.decodeFromString<CandidateSearchResponse>(body).candidates }
            .getOrDefault(emptyList())
    }

    private fun searchSongs(keyword: String): List<SongItem> {
        val builder = "${songSearchBaseUrl.trimEnd('/')}/api/v3/search/song".toHttpUrlOrNull()?.newBuilder()
            ?: return emptyList()
        builder.addQueryParameter("format", "json")
        builder.addQueryParameter("keyword", keyword)
        builder.addQueryParameter("page", "1")
        builder.addQueryParameter("pagesize", "8")

        val body = executeGet(builder.build().toString()) ?: return emptyList()
        return runCatching { json.decodeFromString<SongSearchResponse>(body).data?.info.orEmpty() }
            .getOrDefault(emptyList())
    }

    private fun downloadLyrics(
        id: String,
        accessKey: String,
        title: String,
        artist: String,
        album: String?,
        durationMs: Long?,
    ): LyricsDocument? {
        // 1. Prefer KRC for word-level timing + built-in translations
        val krcBase64 = requestDownloadPayload(id, accessKey, "krc")
        if (!krcBase64.isNullOrBlank()) {
            val decodedKrc = KrcParser.decodeBase64Krc(krcBase64)
            if (!decodedKrc.isNullOrBlank()) {
                val lines = KrcParser.parseDecodedKrc(decodedKrc)
                if (lines.isNotEmpty()) {
                    return LyricsDocument(
                        provider = LyricsProviderId.KUGOU,
                        trackTitle = title,
                        artistName = artist,
                        albumName = album,
                        durationMs = durationMs,
                        sourceUrl = "https://www.kugou.com",
                        isSynced = true,
                        lines = lines,
                    )
                }
            }
        }

        // 2. Fallback to plain UTF-8 LRC
        val lrcBase64 = requestDownloadPayload(id, accessKey, "lrc")
        if (!lrcBase64.isNullOrBlank()) {
            val lrcText = runCatching {
                val cleaned = lrcBase64.replace("\n", "").replace("\r", "").trim()
                String(Base64.getDecoder().decode(cleaned), Charsets.UTF_8)
            }.getOrNull()

            if (!lrcText.isNullOrBlank()) {
                val parsed = LrcParser.parse(lrcText)
                if (parsed.lines.isNotEmpty()) {
                    return LyricsDocument(
                        provider = LyricsProviderId.KUGOU,
                        trackTitle = title,
                        artistName = artist,
                        albumName = album,
                        durationMs = durationMs,
                        sourceUrl = "https://www.kugou.com",
                        isSynced = parsed.isSynced,
                        lines = parsed.lines,
                    )
                }
            }
        }

        return null
    }

    private fun requestDownloadPayload(id: String, accessKey: String, fmt: String): String? {
        val builder = "${lyricsBaseUrl.trimEnd('/')}/download".toHttpUrlOrNull()?.newBuilder()
            ?: return null
        builder.addQueryParameter("ver", "1")
        builder.addQueryParameter("client", "pc")
        builder.addQueryParameter("id", id)
        builder.addQueryParameter("accesskey", accessKey)
        builder.addQueryParameter("fmt", fmt)
        builder.addQueryParameter("charset", "utf8")

        val body = executeGet(builder.build().toString()) ?: return null
        return runCatching { json.decodeFromString<DownloadResponse>(body).content }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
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
        const val USER_AGENT = "Bluerics/1.0 (Android)"
    }
}

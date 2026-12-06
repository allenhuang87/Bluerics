package com.bluerics.app.provider

import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.TrackInfo

data class LyricsSearchCandidate(
    val provider: LyricsProviderId,
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long? = null,
    val extraAccessKey: String? = null,
)

interface LyricsProvider {
    val id: LyricsProviderId

    suspend fun fetchLyrics(track: TrackInfo): LyricsDocument?

    suspend fun search(query: String): List<LyricsSearchCandidate>

    suspend fun fetchCandidate(candidate: LyricsSearchCandidate): LyricsDocument?
}

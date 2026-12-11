package com.bluerics.app.media

import com.bluerics.app.data.SettingsRepository
import com.bluerics.app.model.AvrcpBroadcastPayload
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.SyncStatus
import com.bluerics.app.model.TrackInfo
import com.bluerics.app.parser.LrcParser
import com.bluerics.app.provider.LyricsRepository
import com.bluerics.app.source.SmbFileReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** State of the lyrics for the track that is playing right now. */
data class LyricsState(
    val status: SyncStatus = SyncStatus.IDLE,
    val track: TrackInfo? = null,
    val lyrics: LyricsDocument? = null,
    val activeLineIndex: Int = -1,
    val positionMs: Long = 0L,
    val trackOffsetMs: Long = 0L,
    /** What the car head unit should show right now. */
    val carTitle: String = "",
    val carArtist: String = "",
    val carAlbum: String = "",
    val isPushingToCar: Boolean = false,
    val lastError: String? = null,
)

/**
 * Looks up the lyrics for the current track and keeps track of which line is active.
 *
 * The playback controller reports the position; this engine maps it to a lyric line and
 * formats the text for the car head unit. It does not watch other apps.
 */
class LyricsEngine(
    private val lyricsRepository: LyricsRepository,
    private val settingsRepository: SettingsRepository,
    /** Gives the reader for an SMB source id, used to read a .lrc next to the song. */
    private val readerFor: (String) -> SmbFileReader?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _settings = MutableStateFlow(BluericsSettings())
    val settings: StateFlow<BluericsSettings> = _settings.asStateFlow()

    private val _state = MutableStateFlow(LyricsState())
    val state: StateFlow<LyricsState> = _state.asStateFlow()

    private var fetchJob: Job? = null
    private var currentKey: String? = null
    private var trackOffsetMs: Long = 0L

    init {
        scope.launch {
            settingsRepository.settingsFlow.collect { _settings.value = it }
        }
    }

    fun currentSettings(): BluericsSettings = _settings.value

    /**
     * Tells the engine that a new track started.
     *
     * @param sourceId the SMB source the track is read from
     * @param lrcPaths paths of possible .lrc files next to the song, tried in order
     */
    fun onTrackChanged(track: TrackInfo, sourceId: String, lrcPaths: List<String> = emptyList()) {
        val key = "$sourceId:${track.cacheKey}"
        if (key == currentKey) return
        currentKey = key
        trackOffsetMs = 0L
        scope.launch { trackOffsetMs = settingsRepository.getTrackOffsetMs(key) }

        _state.update {
            it.copy(
                status = SyncStatus.LOADING_LYRICS,
                track = track,
                lyrics = null,
                activeLineIndex = -1,
                trackOffsetMs = 0L,
                isPushingToCar = false,
                lastError = null,
            )
        }

        fetchJob?.cancel()
        fetchJob = scope.launch {
            val settings = _settings.value
            // 1. A .lrc file that sits next to the song.
            val local = lrcPaths.firstNotNullOfOrNull { loadSiblingLyrics(sourceId, it, track) }
            // 2. Online providers, in the order the user configured.
            val online = if (local != null) null else lyricsRepository.fetchLyrics(
                track = track,
                providerOrder = settings.providerOrder,
                enabledProviders = settings.enabledProviders,
            ).document
            if (currentKey != key) return@launch

            val doc = local ?: online
            _state.update {
                it.copy(
                    lyrics = doc,
                    status = when {
                        doc == null -> SyncStatus.NO_LYRICS
                        doc.instrumental -> SyncStatus.INSTRUMENTAL
                        !doc.isSynced -> SyncStatus.NO_LYRICS
                        else -> SyncStatus.BROADCASTING
                    },
                    lastError = if (doc == null) "No lyrics found for this track" else null,
                )
            }
        }
    }

    /** Applies lyrics the user picked by hand on the search screen. */
    fun applyManualLyrics(doc: LyricsDocument) {
        fetchJob?.cancel()
        _state.update {
            it.copy(
                lyrics = doc,
                status = if (doc.isSynced) SyncStatus.BROADCASTING else SyncStatus.NO_LYRICS,
                lastError = null,
            )
        }
    }

    /** Retries the online lookup with one specific provider. */
    fun retryWithProvider(provider: LyricsProviderId) {
        val track = _state.value.track ?: return
        fetchJob?.cancel()
        _state.update { it.copy(status = SyncStatus.LOADING_LYRICS) }
        fetchJob = scope.launch {
            val doc = lyricsRepository.fetchLyrics(
                track = track,
                providerOrder = _settings.value.providerOrder,
                enabledProviders = _settings.value.enabledProviders,
                forcedProvider = provider,
                bypassCache = true,
            ).document
            _state.update {
                if (doc != null) {
                    it.copy(lyrics = doc, status = SyncStatus.BROADCASTING, lastError = null)
                } else {
                    it.copy(status = SyncStatus.NO_LYRICS, lastError = "No lyrics on ${provider.shortLabel}")
                }
            }
        }
    }

    fun nudgeOffset(deltaMs: Long) {
        val key = currentKey ?: return
        trackOffsetMs = (trackOffsetMs + deltaMs).coerceIn(-5000L, 5000L)
        _state.update { it.copy(trackOffsetMs = trackOffsetMs) }
        scope.launch { settingsRepository.setTrackOffsetMs(key, trackOffsetMs) }
    }

    fun resetOffset() {
        val key = currentKey ?: return
        trackOffsetMs = 0L
        _state.update { it.copy(trackOffsetMs = 0L) }
        scope.launch { settingsRepository.setTrackOffsetMs(key, 0L) }
    }

    /**
     * Called several times a second while a track plays. Works out the active line and the
     * text for the car display. Returns true when the displayed line changed.
     */
    fun onPositionUpdate(positionMs: Long): Boolean {
        val state = _state.value
        val track = state.track ?: return false
        val settings = _settings.value
        val doc = state.lyrics

        val effective = positionMs + settings.globalOffsetMs + state.trackOffsetMs
        val index = doc?.findActiveLineIndex(effective) ?: -1
        val current = if (doc != null && index in doc.lines.indices) doc.lines[index] else null
        val next = if (doc != null) doc.nextNonBlankLine(index) else null
        val payload = AvrcpMetadataFormatter.format(track, current, next, index, settings)

        val changed = index != state.activeLineIndex
        _state.update {
            it.copy(
                activeLineIndex = index,
                positionMs = positionMs,
                carTitle = payload.title,
                carArtist = payload.artist,
                carAlbum = payload.album,
                isPushingToCar = doc != null && doc.isSynced && index >= 0,
            )
        }
        return changed
    }

    /** Text for the car head unit, or null when it should keep the normal track info. */
    fun carMetadata(): AvrcpBroadcastPayload? {
        val state = _state.value
        if (!state.isPushingToCar) return null
        return AvrcpBroadcastPayload(
            title = state.carTitle,
            artist = state.carArtist,
            album = state.carAlbum,
        )
    }

    private suspend fun loadSiblingLyrics(sourceId: String, lrcPath: String, track: TrackInfo): LyricsDocument? =
        withContext(Dispatchers.IO) {
            val reader = readerFor(sourceId) ?: return@withContext null
            runCatching {
                reader.open(lrcPath).use { file ->
                    if (file.size <= 0L || file.size > 2_000_000L) return@runCatching null
                    val bytes = ByteArray(file.size.toInt())
                    var read = 0
                    while (read < bytes.size) {
                        val n = file.readAt(read.toLong(), bytes, read, bytes.size - read)
                        if (n <= 0) break
                        read += n
                    }
                    val text = decodeLrcBytes(bytes)
                    val parsed = LrcParser.parse(text)
                    if (parsed.lines.isEmpty()) return@runCatching null
                    LyricsDocument(
                        provider = LyricsProviderId.LRCLIB,
                        trackTitle = parsed.title ?: track.title,
                        artistName = parsed.artist ?: track.artist,
                        albumName = parsed.album ?: track.album,
                        durationMs = track.durationMs,
                        sourceUrl = "file",
                        isSynced = parsed.isSynced,
                        lines = parsed.lines,
                    )
                }
            }.getOrNull()
        }

    /** .lrc files saved on Windows are often GBK encoded rather than UTF-8. */
    private fun decodeLrcBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()
        return if (utf8 != null && !utf8.contains('\uFFFD')) utf8 else String(bytes, charset("GBK"))
    }

    fun release() {
        scope.cancel()
    }
}

private inline fun <T : com.bluerics.app.source.SmbOpenFile, R> T.use(block: (T) -> R): R {
    try {
        return block(this)
    } finally {
        close()
    }
}

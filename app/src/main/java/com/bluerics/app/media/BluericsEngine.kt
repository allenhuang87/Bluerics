package com.bluerics.app.media

import android.content.Context
import android.graphics.Bitmap
import android.media.session.MediaController
import android.os.SystemClock
import com.bluerics.app.data.SettingsRepository
import com.bluerics.app.model.AvrcpBroadcastPayload
import com.bluerics.app.model.BluericsLiveState
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.SourcePlaybackSnapshot
import com.bluerics.app.model.SyncStatus
import com.bluerics.app.model.TrackInfo
import com.bluerics.app.provider.LyricsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Central state machine coordinating:
 * - Active source music playback (Spotify, YouTube Music, Apple Music, etc.) or Built-in Simulator
 * - Multi-provider synced lyrics lookup (lrc.red, LRCLIB, KuGou)
 * - Bluetooth A2DP / LE Audio connectivity monitoring
 * - High-precision 100ms lyric timeline tracking & AVRCP proxy metadata broadcasting
 */
class BluericsEngine(
    private val context: Context,
    private val lyricsRepository: LyricsRepository,
    private val settingsRepository: SettingsRepository,
    val bluetoothMonitor: BluetoothAudioMonitor,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _settings = MutableStateFlow(BluericsSettings())
    val settings: StateFlow<BluericsSettings> = _settings.asStateFlow()

    private val _liveState = MutableStateFlow(BluericsLiveState())
    val liveState: StateFlow<BluericsLiveState> = _liveState.asStateFlow()

    private val _albumArt = MutableStateFlow<Bitmap?>(null)
    val albumArt: StateFlow<Bitmap?> = _albumArt.asStateFlow()

    private var activeSourceController: MediaController? = null
    private var sourceSnapshot: SourcePlaybackSnapshot = SourcePlaybackSnapshot()
    private var simulatedSnapshot: SourcePlaybackSnapshot? = null
    private var simulatedDocument: LyricsDocument? = null

    private var currentTrackKey: String? = null
    private var trackOffsetMs: Long = 0L
    private var fetchJob: Job? = null
    private var syncTickerJob: Job? = null
    private var notificationListenerConnected = false
    private var broadcaster: AvrcpLyricsBroadcaster? = null
    private var pendingPriorityReclaim = false

    val transportDelegate = object : AvrcpLyricsBroadcaster.TransportDelegate {
        override fun onPlay() {
            if (simulatedSnapshot != null) {
                toggleSimulationPlayPause(forcePlay = true)
            } else {
                runCatching { activeSourceController?.transportControls?.play() }
            }
        }

        override fun onPause() {
            if (simulatedSnapshot != null) {
                toggleSimulationPlayPause(forcePlay = false)
            } else {
                runCatching { activeSourceController?.transportControls?.pause() }
            }
        }

        override fun onSkipToNext() {
            if (simulatedSnapshot == null) {
                runCatching { activeSourceController?.transportControls?.skipToNext() }
            }
        }

        override fun onSkipToPrevious() {
            if (simulatedSnapshot == null) {
                runCatching { activeSourceController?.transportControls?.skipToPrevious() }
            }
        }

        override fun onSeekTo(posMs: Long) {
            seekTo(posMs)
        }

        override fun onStop() {
            if (simulatedSnapshot != null) {
                stopSimulation()
            } else {
                runCatching { activeSourceController?.transportControls?.stop() }
            }
        }
    }

    init {
        bluetoothMonitor.start()

        scope.launch {
            settingsRepository.settingsFlow.collectLatest { newSettings ->
                _settings.value = newSettings
                evaluateAndBroadcast(forceReclaim = false)
            }
        }

        scope.launch {
            bluetoothMonitor.state.collectLatest { btState ->
                _liveState.update { it.copy(bluetoothState = btState) }
                evaluateAndBroadcast(forceReclaim = btState.isConnected)
            }
        }
    }

    fun currentSettings(): BluericsSettings = _settings.value

    fun attachBroadcaster(instance: AvrcpLyricsBroadcaster) {
        broadcaster = instance
        evaluateAndBroadcast(forceReclaim = true)
    }

    fun detachBroadcaster(instance: AvrcpLyricsBroadcaster) {
        if (broadcaster === instance) {
            instance.deactivate()
            broadcaster = null
        }
    }

    fun setNotificationListenerConnected(connected: Boolean) {
        notificationListenerConnected = connected
        evaluateAndBroadcast(forceReclaim = false)
    }

    fun onSourcePlaybackUpdated(
        snapshot: SourcePlaybackSnapshot,
        albumArt: Bitmap?,
        controller: MediaController?,
    ) {
        val prevSnapshot = sourceSnapshot
        sourceSnapshot = snapshot
        activeSourceController = controller
        _albumArt.value = albumArt

        // If user starts real music playback, automatically exit simulation mode
        if (snapshot.isPlaying && simulatedSnapshot != null) {
            simulatedSnapshot = null
            simulatedDocument = null
        }

        // If the underlying music app just started playing or resumed, gently reclaim AVRCP priority
        if (snapshot.isPlaying && (!prevSnapshot.isPlaying || prevSnapshot.track?.cacheKey != snapshot.track?.cacheKey)) {
            pendingPriorityReclaim = true
        }

        handleActiveSnapshotChanged()
    }

    /**
     * Launches a built-in simulated playback session with a real fetched LyricsDocument,
     * allowing immediate testing of car Bluetooth AVRCP lyrics without needing another music app.
     */
    fun startSimulation(document: LyricsDocument) {
        val lastTimestamp = document.lines.lastOrNull()?.let { (it.endMs ?: it.startMs) + 5_000L } ?: 180_000L
        val duration = (document.durationMs ?: lastTimestamp).coerceAtLeast(30_000L)
        val simTrack = TrackInfo(
            title = document.trackTitle,
            artist = document.artistName,
            album = document.albumName.orEmpty(),
            durationMs = duration,
            packageName = "com.bluerics.simulator",
            appName = "Bluerics Simulator",
        )
        simulatedDocument = document
        simulatedSnapshot = SourcePlaybackSnapshot(
            track = simTrack,
            isPlaying = true,
            basePositionMs = (document.lines.firstOrNull()?.startMs ?: 0L).coerceAtLeast(0L)
                .let { if (it > 3_000L) it - 2_000L else 0L },
            lastPositionUpdateElapsedMs = SystemClock.elapsedRealtime(),
            playbackSpeed = 1.0f,
            isSimulated = true,
        )
        currentTrackKey = simTrack.cacheKey
        trackOffsetMs = 0L
        pendingPriorityReclaim = true

        _liveState.update {
            it.copy(
                track = simTrack,
                lyrics = document,
                activeLineIndex = -1,
                durationMs = duration,
                isSimulated = true,
                triedProviders = listOf(document.provider),
                lastError = null,
            )
        }

        BluericsForegroundService.start(context)
        ensureSyncTickerRunning()
        evaluateAndBroadcast(forceReclaim = true)
    }

    fun toggleSimulationPlayPause(forcePlay: Boolean? = null) {
        val sim = simulatedSnapshot ?: return
        val now = SystemClock.elapsedRealtime()
        val currentPos = sim.currentPositionMs(now)
        val nextPlaying = forcePlay ?: !sim.isPlaying
        simulatedSnapshot = sim.copy(
            isPlaying = nextPlaying,
            basePositionMs = currentPos,
            lastPositionUpdateElapsedMs = now,
        )
        if (nextPlaying) {
            pendingPriorityReclaim = true
            ensureSyncTickerRunning()
        }
        evaluateAndBroadcast(forceReclaim = nextPlaying)
    }

    fun stopSimulation() {
        simulatedSnapshot = null
        simulatedDocument = null
        currentTrackKey = null
        handleActiveSnapshotChanged()
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        val sim = simulatedSnapshot
        if (sim != null) {
            simulatedSnapshot = sim.copy(
                basePositionMs = clamped,
                lastPositionUpdateElapsedMs = SystemClock.elapsedRealtime(),
            )
            evaluateAndBroadcast(forceReclaim = false)
            return
        }
        runCatching { activeSourceController?.transportControls?.seekTo(clamped) }
    }

    fun forceRefetchWithProvider(provider: LyricsProviderId) {
        val track = activeSnapshot().track ?: return
        simulatedDocument = null
        fetchLyricsForTrack(track, forcedProvider = provider, bypassCache = true)
    }

    fun nudgeTrackOffset(deltaMs: Long) {
        val track = activeSnapshot().track ?: return
        trackOffsetMs = (trackOffsetMs + deltaMs).coerceIn(-5000L, 5000L)
        scope.launch {
            settingsRepository.setTrackOffsetMs(track.cacheKey, trackOffsetMs)
        }
        evaluateAndBroadcast(forceReclaim = false)
    }

    fun resetTrackOffset() {
        val track = activeSnapshot().track ?: return
        trackOffsetMs = 0L
        scope.launch {
            settingsRepository.setTrackOffsetMs(track.cacheKey, 0L)
        }
        evaluateAndBroadcast(forceReclaim = false)
    }

    private fun activeSnapshot(): SourcePlaybackSnapshot = simulatedSnapshot ?: sourceSnapshot

    private fun handleActiveSnapshotChanged() {
        val snap = activeSnapshot()
        val track = snap.track

        if (track == null || !track.isValid) {
            fetchJob?.cancel()
            currentTrackKey = null
            stopSyncTicker()
            val inactivePayload = broadcaster?.deactivate() ?: AvrcpBroadcastPayload()
            val hasPerm = notificationListenerConnected ||
                BluericsNotificationListenerService.isNotificationAccessEnabled(context)
            _liveState.update {
                it.copy(
                    status = if (hasPerm) SyncStatus.IDLE else SyncStatus.PERMISSION_REQUIRED,
                    track = null,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    lyrics = null,
                    activeLineIndex = -1,
                    avrcpPayload = inactivePayload,
                    isSimulated = false,
                    lastError = null,
                )
            }
            return
        }

        if (track.cacheKey != currentTrackKey) {
            currentTrackKey = track.cacheKey
            scope.launch {
                trackOffsetMs = settingsRepository.getTrackOffsetMs(track.cacheKey)
            }
            if (snap.isSimulated && simulatedDocument != null) {
                _liveState.update {
                    it.copy(track = track, lyrics = simulatedDocument, isSimulated = true)
                }
            } else {
                fetchLyricsForTrack(track, forcedProvider = null, bypassCache = false)
            }
        }

        if (snap.isPlaying) {
            ensureSyncTickerRunning()
        } else {
            stopSyncTicker()
        }

        evaluateAndBroadcast(forceReclaim = pendingPriorityReclaim)
    }

    private fun fetchLyricsForTrack(
        track: TrackInfo,
        forcedProvider: LyricsProviderId?,
        bypassCache: Boolean,
    ) {
        fetchJob?.cancel()
        val currentSettings = _settings.value
        _liveState.update {
            it.copy(
                status = SyncStatus.LOADING_LYRICS,
                track = track,
                lyrics = null,
                activeLineIndex = -1,
                durationMs = track.durationMs,
                isSimulated = activeSnapshot().isSimulated,
                lastError = null,
                triedProviders = emptyList(),
            )
        }

        fetchJob = scope.launch {
            val result = lyricsRepository.fetchLyrics(
                track = track,
                providerOrder = currentSettings.providerOrder,
                enabledProviders = currentSettings.enabledProviders,
                forcedProvider = forcedProvider,
                bypassCache = bypassCache,
            )

            // Guard against stale async result if user skipped track
            if (activeSnapshot().track?.cacheKey != track.cacheKey) return@launch

            _liveState.update {
                it.copy(
                    lyrics = result.document,
                    triedProviders = result.triedProviders,
                    lastError = if (result.document == null) {
                        "No lyrics found on ${result.triedProviders.joinToString(", ") { p -> p.shortLabel }}"
                    } else null,
                )
            }
            pendingPriorityReclaim = true
            evaluateAndBroadcast(forceReclaim = true)
        }
    }

    private fun ensureSyncTickerRunning() {
        if (syncTickerJob?.isActive == true) return
        syncTickerJob = scope.launch {
            while (isActive) {
                val snap = activeSnapshot()
                if (!snap.isPlaying) break
                evaluateAndBroadcast(forceReclaim = false)
                delay(100L)
            }
        }
    }

    private fun stopSyncTicker() {
        syncTickerJob?.cancel()
        syncTickerJob = null
    }

    private fun evaluateAndBroadcast(forceReclaim: Boolean) {
        val currentSettings = _settings.value
        val snap = activeSnapshot()
        val track = snap.track
        val btState = bluetoothMonitor.state.value
        val hasPerm = notificationListenerConnected ||
            BluericsNotificationListenerService.isNotificationAccessEnabled(context)

        if (track == null || !track.isValid) {
            val inactivePayload = broadcaster?.deactivate() ?: AvrcpBroadcastPayload()
            _liveState.update {
                it.copy(
                    status = if (hasPerm) SyncStatus.IDLE else SyncStatus.PERMISSION_REQUIRED,
                    bluetoothState = btState,
                    avrcpPayload = inactivePayload,
                )
            }
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val rawPos = snap.currentPositionMs(nowElapsed)

        // Loop simulator cleanly if it hits the end
        if (snap.isSimulated && snap.isPlaying && track.durationMs > 0L && rawPos >= track.durationMs) {
            simulatedSnapshot = snap.copy(
                basePositionMs = 0L,
                lastPositionUpdateElapsedMs = nowElapsed,
            )
        }

        val totalOffsetMs = currentSettings.globalOffsetMs + trackOffsetMs
        val effectivePosMs = (rawPos + totalOffsetMs).coerceAtLeast(0L)
        val doc = _liveState.value.lyrics
        val lineIndex = doc?.findActiveLineIndex(effectivePosMs) ?: -1
        val currentLine = if (doc != null && lineIndex in doc.lines.indices) doc.lines[lineIndex] else null
        val nextLine = if (doc != null) doc.nextNonBlankLine(lineIndex) else null

        val btGatePassed = snap.isSimulated || !currentSettings.bluetoothOnly || btState.isConnected

        val shouldBroadcastAvrcp = currentSettings.serviceEnabled &&
            snap.isPlaying &&
            btGatePassed &&
            doc != null &&
            doc.isSynced &&
            !doc.instrumental &&
            doc.lines.isNotEmpty()

        val status = when {
            !hasPerm && !snap.isSimulated -> SyncStatus.PERMISSION_REQUIRED
            !currentSettings.serviceEnabled -> SyncStatus.PAUSED
            !snap.isPlaying -> SyncStatus.PAUSED
            !btGatePassed -> SyncStatus.WAITING_FOR_BLUETOOTH
            fetchJob?.isActive == true -> SyncStatus.LOADING_LYRICS
            doc == null -> SyncStatus.NO_LYRICS
            doc.instrumental -> SyncStatus.INSTRUMENTAL
            !doc.isSynced || doc.lines.isEmpty() -> SyncStatus.NO_LYRICS
            else -> SyncStatus.BROADCASTING
        }

        val payload = if (shouldBroadcastAvrcp) {
            if (broadcaster == null) {
                BluericsForegroundService.start(context)
            }
            val formatted = AvrcpMetadataFormatter.format(
                track = track,
                currentLine = currentLine,
                nextLine = nextLine,
                lineIndex = lineIndex,
                settings = currentSettings,
            )
            val claim = forceReclaim || pendingPriorityReclaim
            pendingPriorityReclaim = false
            broadcaster?.publish(
                payload = formatted,
                durationMs = track.durationMs,
                positionMs = rawPos,
                isPlaying = snap.isPlaying,
                playbackSpeed = snap.playbackSpeed,
                albumArt = _albumArt.value,
                settings = currentSettings,
                forceClaimPriority = claim,
            ) ?: formatted.copy(isBroadcasting = true)
        } else {
            broadcaster?.deactivate() ?: AvrcpBroadcastPayload(isBroadcasting = false)
        }

        _liveState.update {
            it.copy(
                status = status,
                track = track,
                isPlaying = snap.isPlaying,
                positionMs = rawPos,
                durationMs = track.durationMs,
                activeLineIndex = lineIndex,
                bluetoothState = btState,
                avrcpPayload = payload,
                activeOffsetMs = totalOffsetMs,
                isSimulated = snap.isSimulated,
            )
        }
    }
}

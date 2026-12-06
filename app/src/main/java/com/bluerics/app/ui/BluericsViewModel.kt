package com.bluerics.app.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bluerics.app.BluericsApplication
import com.bluerics.app.media.BluericsForegroundService
import com.bluerics.app.media.BluericsNotificationListenerService
import com.bluerics.app.model.AvrcpFormatMode
import com.bluerics.app.model.BluericsLiveState
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.LyricLine
import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.provider.LyricsSearchCandidate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PermissionSnapshot(
    val hasNotificationAccess: Boolean = false,
    val hasPostNotifications: Boolean = true,
    val hasBluetoothConnect: Boolean = true,
)

data class SearchUiState(
    val query: String = "",
    val selectedProviders: Set<LyricsProviderId> = LyricsProviderId.entries.toSet(),
    val isSearching: Boolean = false,
    val loadingCandidateId: String? = null,
    val results: List<LyricsSearchCandidate> = emptyList(),
    val message: String? = null,
)

class BluericsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as BluericsApplication
    private val engine = app.engine
    private val settingsRepo = app.settingsRepository
    private val lyricsRepo = app.lyricsRepository

    val liveState: StateFlow<BluericsLiveState> = engine.liveState
    val settings: StateFlow<BluericsSettings> = engine.settings
    val albumArt: StateFlow<Bitmap?> = engine.albumArt

    private val _permissions = MutableStateFlow(PermissionSnapshot())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _searchState = MutableStateFlow(SearchUiState())
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _cachedCount = MutableStateFlow(0)
    val cachedCount: StateFlow<Int> = _cachedCount.asStateFlow()

    init {
        refreshPermissionsAndState()
        refreshCacheCount()
    }

    fun refreshPermissionsAndState() {
        val notifAccess = BluericsNotificationListenerService.isNotificationAccessEnabled(app)
        val postNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                app,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val btConnect = engine.bluetoothMonitor.hasBluetoothPermission()

        _permissions.value = PermissionSnapshot(
            hasNotificationAccess = notifAccess,
            hasPostNotifications = postNotif,
            hasBluetoothConnect = btConnect,
        )
        engine.bluetoothMonitor.refresh()
        if (notifAccess) {
            BluericsNotificationListenerService.requestRefresh()
        }
    }

    fun refreshCacheCount() {
        viewModelScope.launch {
            _cachedCount.value = lyricsRepo.cachedCount()
        }
    }

    fun setServiceEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(serviceEnabled = enabled) }
            if (enabled) {
                BluericsForegroundService.start(app)
            } else {
                BluericsForegroundService.stop(app)
            }
        }
    }

    fun setBluetoothOnly(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(bluetoothOnly = enabled) }
        }
    }

    fun setAvrcpFormatMode(mode: AvrcpFormatMode) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(avrcpFormatMode = mode) }
        }
    }

    fun setCycleMediaId(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(cycleMediaId = enabled) }
        }
    }

    fun setSilentAudioPulse(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(silentAudioPulse = enabled) }
        }
    }

    fun setSendLegacyBroadcast(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(sendLegacyBroadcast = enabled) }
        }
    }

    fun setShowTranslationInBracket(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(showTranslationInBracket = enabled) }
        }
    }

    fun setMaxLineLength(maxLen: Int) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(maxLineLength = maxLen) }
        }
    }

    fun setGlobalOffsetMs(offsetMs: Long) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(globalOffsetMs = offsetMs) }
        }
    }

    fun toggleProviderEnabled(provider: LyricsProviderId) {
        viewModelScope.launch {
            settingsRepo.update { current ->
                val next = current.enabledProviders.toMutableSet()
                if (provider in next && next.size > 1) {
                    next.remove(provider)
                } else {
                    next.add(provider)
                }
                current.copy(enabledProviders = next)
            }
        }
    }

    fun moveProvider(provider: LyricsProviderId, delta: Int) {
        viewModelScope.launch {
            settingsRepo.update { current ->
                val list = current.providerOrder.toMutableList()
                val idx = list.indexOf(provider)
                val target = (idx + delta).coerceIn(0, list.lastIndex)
                if (idx >= 0 && idx != target) {
                    list.removeAt(idx)
                    list.add(target, provider)
                }
                current.copy(providerOrder = list)
            }
        }
    }

    fun setMonitorAllMusicApps(monitorAll: Boolean) {
        viewModelScope.launch {
            settingsRepo.update { it.copy(monitorAllMusicApps = monitorAll) }
        }
    }

    fun toggleAllowedPackage(packageName: String) {
        viewModelScope.launch {
            settingsRepo.update { current ->
                val next = current.allowedPackages.toMutableSet()
                if (packageName in next) next.remove(packageName) else next.add(packageName)
                current.copy(allowedPackages = next)
            }
        }
    }

    fun clearLyricsCache() {
        viewModelScope.launch {
            lyricsRepo.clearCache()
            refreshCacheCount()
        }
    }

    fun nudgeTrackOffset(deltaMs: Long) = engine.nudgeTrackOffset(deltaMs)
    fun resetTrackOffset() = engine.resetTrackOffset()
    fun refetchWithProvider(provider: LyricsProviderId) = engine.forceRefetchWithProvider(provider)
    fun seekTo(positionMs: Long) = engine.seekTo(positionMs)
    fun toggleSimulationPlayPause() = engine.toggleSimulationPlayPause()
    fun stopSimulation() = engine.stopSimulation()

    fun updateSearchQuery(query: String) {
        _searchState.update { it.copy(query = query) }
    }

    fun toggleSearchProvider(provider: LyricsProviderId) {
        _searchState.update { current ->
            val next = current.selectedProviders.toMutableSet()
            if (provider in next && next.size > 1) next.remove(provider) else next.add(provider)
            current.copy(selectedProviders = next)
        }
    }

    fun executeSearch() {
        val state = _searchState.value
        val query = state.query.trim()
        if (query.isBlank()) return

        viewModelScope.launch {
            _searchState.update { it.copy(isSearching = true, message = null) }
            val providers = settings.value.providerOrder.filter { it in state.selectedProviders }
            val results = lyricsRepo.searchAcrossProviders(query, providers)
            _searchState.update {
                it.copy(
                    isSearching = false,
                    results = results,
                    message = if (results.isEmpty()) "No matching tracks found." else null,
                )
            }
        }
    }

    fun simulateCandidate(candidate: LyricsSearchCandidate, onStarted: () -> Unit) {
        viewModelScope.launch {
            _searchState.update { it.copy(loadingCandidateId = "${candidate.provider.name}:${candidate.id}", message = null) }
            val doc = lyricsRepo.fetchCandidate(candidate)
            _searchState.update { it.copy(loadingCandidateId = null) }
            if (doc != null && doc.lines.isNotEmpty()) {
                engine.startSimulation(doc)
                onStarted()
            } else {
                _searchState.update {
                    it.copy(message = "Could not load synced lyrics from ${candidate.provider.displayName}.")
                }
            }
        }
    }

    /**
     * Built-in offline demo so users can immediately verify their car stereo's Bluetooth AVRCP
     * lyric display even without network access or an active streaming session.
     */
    fun startBuiltInDemo(onStarted: () -> Unit) {
        val demoDoc = LyricsDocument(
            provider = LyricsProviderId.LRC_RED,
            trackTitle = "Bluerics AVRCP Test",
            artistName = "Bluetooth Lyrics Demo",
            albumName = "Car Stereo Sync Check",
            durationMs = 36_000L,
            sourceUrl = "https://lrc.red",
            isSynced = true,
            lines = listOf(
                LyricLine(0L, 4_000L, "♪ Connected to Bluetooth AVRCP Lyrics"),
                LyricLine(4_000L, 8_000L, "Line 1: Testing real-time car display updates"),
                LyricLine(8_000L, 12_000L, "Line 2: Lyrics are sent in AVRCP TITLE field"),
                LyricLine(12_000L, 16_000L, "Line 3: Song & Artist stay visible in ARTIST"),
                LyricLine(16_000L, 20_000L, "Line 4: Works with Spotify, YT Music & more"),
                LyricLine(20_000L, 24_000L, "Line 5: Powered by lrc.red, LRCLIB & KuGou"),
                LyricLine(24_000L, 28_000L, "Line 6: Use -100ms / +100ms to tune BT delay"),
                LyricLine(28_000L, 32_000L, "Line 7: Steering wheel controls pass right through"),
                LyricLine(32_000L, 36_000L, "♪ Test complete — looping…"),
            ),
        )
        engine.startSimulation(demoDoc)
        onStarted()
    }
}

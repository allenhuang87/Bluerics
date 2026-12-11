package com.bluerics.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bluerics.app.BluericsApplication
import com.bluerics.app.media.LyricsEngine
import com.bluerics.app.model.AvrcpFormatMode
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.LyricsDocument
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.playback.PlaybackUiState
import com.bluerics.app.provider.LyricsSearchCandidate
import com.bluerics.app.source.SmbTestResult
import com.bluerics.app.source.SmbSourceConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the folder browser is showing. */
data class BrowserUiState(
    val sourceId: String? = null,
    val path: String = "",
    val entries: List<com.bluerics.app.source.SmbEntry> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
    /** When set, only files whose name contains this text are shown. */
    val filter: String = "",
)

data class SearchUiState(
    val query: String = "",
    val selectedProviders: Set<LyricsProviderId> = LyricsProviderId.entries.toSet(),
    val isSearching: Boolean = false,
    val results: List<LyricsSearchCandidate> = emptyList(),
    val message: String? = null,
)

class BluericsViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as BluericsApplication
    private val settingsRepo = app.settingsRepository
    private val lyricsRepo = app.lyricsRepository

    val settings: StateFlow<BluericsSettings> = app.lyricsEngine.settings
    val lyrics: StateFlow<com.bluerics.app.media.LyricsState> = app.lyricsEngine.state
    val playback: StateFlow<PlaybackUiState> = app.playbackController.state
    val sources: StateFlow<List<SmbSourceConfig>> = app.credentialStore.sources
    val bluetooth: StateFlow<com.bluerics.app.model.BluetoothAudioState> = app.bluetoothMonitor.state

    private val _browser = MutableStateFlow(BrowserUiState())
    val browser: StateFlow<BrowserUiState> = _browser.asStateFlow()

    private val _searchState = MutableStateFlow(SearchUiState())
    val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

    private val _testResult = MutableStateFlow<SmbTestResult?>(null)
    val testResult: StateFlow<SmbTestResult?> = _testResult.asStateFlow()

    private val _cacheCount = MutableStateFlow(0)
    val cacheCount: StateFlow<Int> = _cacheCount.asStateFlow()

    init {
        viewModelScope.launch {
            app.playbackController.connect()
            _cacheCount.value = lyricsRepo.cachedCount()
        }
    }

    // ---- Folder browser ----

    fun openSource(sourceId: String) {
        val source = app.credentialStore.sourceById(sourceId) ?: return
        _browser.value = BrowserUiState(sourceId = sourceId, path = source.directory)
        loadFolder(sourceId, source.directory)
    }

    fun openFolder(path: String) {
        val id = _browser.value.sourceId ?: return
        _browser.update { it.copy(path = path, isLoading = true, error = null) }
        loadFolder(id, path)
    }

    fun goUp() {
        val current = _browser.value
        val source = current.sourceId?.let { app.credentialStore.sourceById(it) } ?: return
        if (current.path == source.directory) return
        val parent = com.bluerics.app.source.SmbClient.normalize(current.path.substringBeforeLast('/', ""))
        openFolder(parent)
    }

    private fun loadFolder(sourceId: String, path: String) {
        _browser.update { it.copy(isLoading = true, error = null) }
        app.listFolder(sourceId, path) { result ->
            result.fold(
                onSuccess = { entries ->
                    _browser.update { it.copy(entries = entries, isLoading = false) }
                },
                onFailure = { e ->
                    _browser.update { it.copy(isLoading = false, error = e.message ?: "Cannot open folder") }
                },
            )
        }
    }

    fun setFilter(text: String) {
        _browser.update { it.copy(filter = text) }
    }

    fun refresh() {
        val current = _browser.value
        val id = current.sourceId ?: return
        loadFolder(id, current.path)
    }

    // ---- Playback ----

    /** Plays the audio files of the current folder, starting with the file that was tapped. */
    fun playFile(entry: com.bluerics.app.source.SmbEntry) {
        val id = _browser.value.sourceId ?: return
        val visibleFiles = visibleAudioFiles()
        val index = visibleFiles.indexOfFirst { it.path == entry.path }
        if (index < 0) return
        app.setActiveSource(id)
        app.playbackController.playFolder(id, visibleFiles, index)
    }

    /** Plays every audio file in the folder from the first one. */
    fun playAll() {
        val id = _browser.value.sourceId ?: return
        val files = visibleAudioFiles()
        if (files.isEmpty()) return
        app.setActiveSource(id)
        app.playbackController.playFolder(id, files, 0)
    }

    private fun visibleAudioFiles(): List<com.bluerics.app.source.SmbEntry> {
        val state = _browser.value
        val audio = state.entries.filter { !it.isDirectory && com.bluerics.app.source.MusicFiles.isAudio(it.name) }
        val query = state.filter.trim()
        return if (query.isEmpty()) audio else audio.filter { it.name.contains(query, ignoreCase = true) }
    }

    /** Re-checks the Bluetooth audio device, for example after a permission was granted. */
    fun refreshBluetooth() = app.bluetoothMonitor.refresh()

    fun playPause() = app.playbackController.playPause()
    fun next() = app.playbackController.next()
    fun previous() = app.playbackController.previous()
    fun seekTo(positionMs: Long) = app.playbackController.seekTo(positionMs)

    // ---- SMB sources ----

    fun saveSource(config: SmbSourceConfig) {
        app.credentialStore.save(config)
        _browser.value = BrowserUiState(sourceId = config.id, path = config.directory)
        loadFolder(config.id, config.directory)
    }

    fun deleteSource(id: String) {
        app.credentialStore.delete(id)
        if (_browser.value.sourceId == id) _browser.value = BrowserUiState()
    }

    fun testSource(config: SmbSourceConfig) {
        _testResult.value = null
        viewModelScope.launch {
            val result = runCatching {
                val client = com.bluerics.app.source.SmbClient(
                    config.copy(password = config.password.ifEmpty { app.credentialStore.passwordFor(config.id).orEmpty() }),
                    config.password.ifEmpty { app.credentialStore.passwordFor(config.id) },
                )
                try {
                    client.list(config.directory)
                    SmbTestResult.Success
                } finally {
                    client.close()
                }
            }
            _testResult.value = result.fold(
                onSuccess = { it },
                onFailure = { SmbTestResult.Failure(it.message ?: "Cannot connect") },
            )
        }
    }

    fun clearTestResult() {
        _testResult.value = null
    }

    // ---- Lyrics ----

    fun nudgeOffset(deltaMs: Long) = app.lyricsEngine.nudgeOffset(deltaMs)
    fun resetOffset() = app.lyricsEngine.resetOffset()
    fun retryLyricsWith(provider: LyricsProviderId) = app.lyricsEngine.retryWithProvider(provider)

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

    /** Applies a search result to the current track, so it also shows on the car display. */
    fun applyCandidate(candidate: LyricsSearchCandidate) {
        viewModelScope.launch {
            _searchState.update { it.copy(message = null) }
            val doc = lyricsRepo.fetchCandidate(candidate)
            if (doc != null && doc.lines.isNotEmpty()) {
                app.lyricsEngine.applyManualLyrics(doc)
                _searchState.update { it.copy(message = "Lyrics applied to the current track.") }
            } else {
                _searchState.update {
                    it.copy(message = "Could not load lyrics from ${candidate.provider.displayName}.")
                }
            }
        }
    }

    fun clearLyricsCache() {
        viewModelScope.launch {
            lyricsRepo.clearCache()
            _cacheCount.value = lyricsRepo.cachedCount()
        }
    }

    // ---- Settings ----

    private fun updateSettings(transform: (BluericsSettings) -> BluericsSettings) {
        viewModelScope.launch { settingsRepo.update { transform(it) } }
    }

    fun setBluetoothOnly(enabled: Boolean) = updateSettings { it.copy(bluetoothOnly = enabled) }
    fun setAvrcpFormatMode(mode: AvrcpFormatMode) = updateSettings { it.copy(avrcpFormatMode = mode) }
    fun setCycleMediaId(enabled: Boolean) = updateSettings { it.copy(cycleMediaId = enabled) }
    fun setShowTranslation(enabled: Boolean) = updateSettings { it.copy(showTranslationInBracket = enabled) }
    fun setMaxLineLength(maxLen: Int) = updateSettings { it.copy(maxLineLength = maxLen) }
    fun setGlobalOffsetMs(offsetMs: Long) = updateSettings { it.copy(globalOffsetMs = offsetMs) }

    fun toggleProviderEnabled(provider: LyricsProviderId) {
        updateSettings { current ->
            val next = current.enabledProviders.toMutableSet()
            if (provider in next && next.size > 1) next.remove(provider) else next.add(provider)
            current.copy(enabledProviders = next)
        }
    }

    fun moveProvider(provider: LyricsProviderId, delta: Int) {
        updateSettings { current ->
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

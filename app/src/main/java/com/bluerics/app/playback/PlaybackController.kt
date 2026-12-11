package com.bluerics.app.playback

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.bluerics.app.source.MusicFiles
import com.bluerics.app.source.SmbEntry
import com.bluerics.app.source.SmbUri
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

/** One track in the play queue, together with the SMB source it belongs to. */
data class QueueItem(
    val sourceId: String,
    val path: String,
    val fileName: String,
    val title: String,
    val artist: String?,
    val size: Long = 0L,
) {
    val uri: android.net.Uri get() = SmbUri.build(sourceId, path)
}

data class PlaybackUiState(
    val isPlaying: Boolean = false,
    val currentPath: String? = null,
    val queue: List<QueueItem> = emptyList(),
    val currentIndex: Int = -1,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
)

/**
 * Builds the play queue and drives [PlaybackService] through a Media3 [MediaController].
 *
 * The queue is kept here (not only in the player) so the UI can show it and so each item
 * remembers which SMB source and path it came from.
 */
class PlaybackController(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private var pendingCommand: ((MediaController) -> Unit)? = null

    private val _state = MutableStateFlow(PlaybackUiState())
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val playerListener = object : androidx.media3.common.Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.value = _state.value.copy(isPlaying = isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == androidx.media3.common.Player.STATE_ENDED) {
                _state.value = _state.value.copy(isPlaying = false)
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val reason = when (error.errorCode) {
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ->
                    "File not found on the share. It may have been moved or renamed."
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                    "Cannot reach the SMB server. Check Wi-Fi and the server address."
                androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                    "The server refused the request. Check the username and password."
                else -> error.message ?: "Playback failed"
            }
            _state.value = _state.value.copy(error = reason, isPlaying = false)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncQueueFromPlayer()
        }
    }

    /** Connects to the playback service. Safe to call on every activity start. */
    fun connect() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        scope.launch {
            runCatching {
                MediaController.Builder(context, token).buildAsync().await()
            }.onSuccess { newController ->
                controller = newController
                newController.addListener(playerListener)
                pendingCommand?.invoke(newController)
                pendingCommand = null
                syncQueueFromPlayer()
            }
        }
    }

    fun release() {
        controller?.removeListener(playerListener)
        controller?.release()
        controller = null
    }

    fun shutdown() {
        release()
        scope.cancel()
    }

    /**
     * Plays the audio files in [files] starting at [startIndex]. The whole folder becomes
     * the queue so playback continues with the next song.
     */
    fun playFolder(sourceId: String, files: List<SmbEntry>, startIndex: Int) {
        val items = files.map { entry ->
            val (artist, title) = MusicFiles.artistAndTitle(entry.name)
            QueueItem(sourceId, entry.path, entry.name, title, artist, entry.size)
        }
        withController { c ->
            val mediaItems = items.map { it.toMediaItem() }
            c.setMediaItems(mediaItems, startIndex, 0L)
            c.prepare()
            c.play()
            _state.value = _state.value.copy(queue = items, currentIndex = startIndex, error = null)
        }
    }

    fun playPause() = withController { c ->
        if (c.isPlaying) c.pause() else {
            c.prepare()
            c.play()
        }
    }

    fun next() = withController { c -> c.seekToNextMediaItem() }
    fun previous() = withController { c -> c.seekToPreviousMediaItem() }

    fun seekTo(positionMs: Long) = withController { it.seekTo(positionMs) }

    fun skipTo(index: Int) = withController { it.seekTo(index, 0L) }

    fun stop() = withController { it.stop() }

    /** Copies the current index and timing into [state] so the UI can show a progress bar. */
    fun refreshProgress() {
        val c = controller ?: return
        val duration = c.duration.takeIf { it > 0L } ?: 0L
        _state.value = _state.value.copy(
            positionMs = c.currentPosition.coerceAtLeast(0L),
            durationMs = duration,
            currentIndex = c.currentMediaItemIndex,
        )
    }

    private fun QueueItem.toMediaItem(): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist ?: "")
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .build()
        return MediaItem.Builder()
            .setUri(uri)
            .setMediaId(uri.toString())
            .setMediaMetadata(metadata)
            .build()
    }

    private fun syncQueueFromPlayer() {
        val c = controller ?: return
        val existing = _state.value.queue
        val index = c.currentMediaItemIndex
        val currentUri = c.currentMediaItem?.localConfiguration?.uri?.toString()
        val path = existing.firstOrNull { it.uri.toString() == currentUri }?.path
        _state.value = _state.value.copy(
            currentIndex = index,
            currentPath = path ?: existing.getOrNull(index)?.path,
            isPlaying = c.isPlaying,
        )
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) {
            block(c)
        } else {
            pendingCommand = block
            connect()
        }
    }
}

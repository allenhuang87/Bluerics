package com.bluerics.app.media

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.bluerics.app.model.AvrcpBroadcastPayload

/**
 * Writes the live lyric line into the current media item so Android forwards it to the car
 * head unit over Bluetooth AVRCP.
 *
 * AVRCP has no field for lyrics, so the common trick is to put the current line in the TITLE
 * field. The item is replaced in place with the same URI; playback position and buffered
 * audio are kept because the stream itself does not change.
 */
class CarLyricsPublisher(
    private val player: Player,
    private val settings: () -> com.bluerics.app.model.BluericsSettings,
) {
    private var lastLineKey: String? = null
    private var updateCount = 0L
    private var baseMediaId: String = ""

    /** Remembers the real track info when a new track starts. */
    fun onTrackStarted(original: MediaItem) {
        lastLineKey = null
        updateCount = 0L
        baseMediaId = original.mediaId
    }

    /**
     * Shows [payload] on the head unit. Nothing is sent when [payload] is null or the line
     * has not changed since the last call. Returns true when an update was pushed.
     */
    fun publish(payload: AvrcpBroadcastPayload?): Boolean {
        val lineKey = payload?.let { "${it.title}|${it.artist}|${it.album}" }
        if (payload == null || lineKey == lastLineKey) return false
        lastLineKey = lineKey

        val index = player.currentMediaItemIndex
        val original = player.currentMediaItem ?: return false
        if (index < 0) return false

        val metadata = MediaMetadata.Builder(original.mediaMetadata)
            .setTitle(payload.title)
            .setArtist(payload.artist)
            .setAlbumTitle(payload.album)
            .build()

        // A changing media id makes strict head units treat the line as a new track and
        // re-read the metadata right away.
        val mediaId = if (settings().cycleMediaId) "$baseMediaId#${updateCount++}" else baseMediaId

        val updated = original.buildUpon()
            .setMediaId(mediaId)
            .setMediaMetadata(metadata)
            .build()
        player.replaceMediaItem(index, updated)
        return true
    }

    /** Restores the real title and artist of the current track. */
    fun restore(original: MediaItem) {
        lastLineKey = null
        val index = player.currentMediaItemIndex
        if (index < 0) return
        player.replaceMediaItem(index, original)
    }
}

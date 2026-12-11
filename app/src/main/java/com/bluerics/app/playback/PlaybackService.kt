package com.bluerics.app.playback

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.bluerics.app.BluericsApplication
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Media3 playback service that streams tracks from the configured SMB share.
 *
 * It owns the [MediaLibrarySession] whose metadata the system forwards to the car head unit
 * over Bluetooth AVRCP. [com.bluerics.app.media.LyricsEngine] pushes the current lyric line
 * into that metadata.
 */
class PlaybackService : MediaLibraryService() {

    var session: MediaLibrarySession? = null
        private set

    val player: ExoPlayer?
        get() = session?.player as? ExoPlayer

    override fun onCreate() {
        super.onCreate()
        val app = applicationContext as BluericsApplication

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(app.smbDataSourceFactory))
            .setLoadControl(buildLoadControl())
            .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        session = MediaLibrarySession.Builder(this, exoPlayer, LibraryCallback())
            .setSessionActivity(app.mainActivityPendingIntent)
            .build()

        app.onPlaybackServiceReady(this)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = player
        if (currentPlayer == null || !currentPlayer.playWhenReady || currentPlayer.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        val app = applicationContext as? BluericsApplication
        app?.onPlaybackServiceDestroyed(this)
        session?.release()
        session = null
        super.onDestroy()
    }

    /**
     * Tracks are addressed by a custom "smbmusic://" URI. The controller already sends fully
     * resolved items, so the items are passed through unchanged. Media3 calls this callback
     * because a MediaSession must not play a URI it received without checking it first.
     */
    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(mediaItems)
    }

    private fun buildLoadControl(): DefaultLoadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(
            /* minBufferMs = */ 60_000,
            /* maxBufferMs = */ 300_000,
            /* bufferForPlaybackMs = */ 2_000,
            /* bufferForRebufferMs = */ 5_000,
        )
        .build()
}

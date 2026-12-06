package com.bluerics.app.media

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.bluerics.app.MainActivity
import com.bluerics.app.model.AvrcpBroadcastPayload
import com.bluerics.app.model.BluericsSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Proxy MediaSession broadcaster that pushes live lyric lines through Android's System Media Player
 * and Bluetooth AVRCP metadata pipeline (GetElementAttributes / TrackChanged), while transparently
 * forwarding steering-wheel / headset / Media Player transport controls back to the source music app.
 */
class AvrcpLyricsBroadcaster(
    private val context: Context,
    private val transportDelegate: TransportDelegate,
) {
    interface TransportDelegate {
        fun onPlay()
        fun onPause()
        fun onSkipToNext()
        fun onSkipToPrevious()
        fun onSeekTo(posMs: Long)
        fun onStop()
    }

    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioLock = Any()

    private var mediaSession: MediaSessionCompat? = null
    private var silentTrack: AudioTrack? = null
    private var isProxyActive = false
    private var lastReassertElapsedMs = 0L
    private var lastPublishedKey: String? = null
    private var broadcastCount = 0L

    @Suppress("DEPRECATION")
    fun ensureInitialized(): MediaSessionCompat {
        mediaSession?.let { return it }

        val sessionActivity = PendingIntent.getActivity(
            context,
            100,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val session = MediaSessionCompat(context, "BluericsAVRCP").apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setSessionActivity(sessionActivity)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = transportDelegate.onPlay()
                override fun onPause() = transportDelegate.onPause()
                override fun onSkipToNext() = transportDelegate.onSkipToNext()
                override fun onSkipToPrevious() = transportDelegate.onSkipToPrevious()
                override fun onSeekTo(pos: Long) = transportDelegate.onSeekTo(pos)
                override fun onStop() = transportDelegate.onStop()
            })
            setMetadata(
                MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, "bluerics:idle")
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, "Bluerics Bluetooth Lyrics")
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Ready for Spotify, YT Music & more")
                    .build()
            )
            setPlaybackState(buildPlaybackState(isPlaying = false, positionMs = 0L, speed = 0f))
        }
        mediaSession = session
        return session
    }

    val sessionToken: MediaSessionCompat.Token
        get() = ensureInitialized().sessionToken

    val isActive: Boolean
        get() = isProxyActive

    /**
     * Publishes formatted AVRCP metadata, keeps our proxy MediaSession active, and optionally holds
     * a zero-volume static looping silent AudioTrack (WITHOUT requesting audio focus) so Android 12-15
     * MediaSessionService & Bluetooth AVRCP MediaPlayerList prioritize Bluerics as the active player.
     */
    fun publish(
        payload: AvrcpBroadcastPayload,
        durationMs: Long,
        positionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
        albumArt: Bitmap?,
        settings: BluericsSettings,
        forceClaimPriority: Boolean = false,
    ): AvrcpBroadcastPayload {
        val session = ensureInitialized()
        val wasInactive = !isProxyActive
        if (!session.isActive) {
            session.isActive = true
        }
        isProxyActive = true

        if (settings.silentAudioPulse && isPlaying) {
            ensureSilentAudioHold(reassert = wasInactive || forceClaimPriority)
        } else {
            stopSilentAudioHold()
        }

        val dedupeKey = "${payload.mediaId}|${payload.title}|${payload.artist}|${payload.album}|$isPlaying"
        val metadataChanged = dedupeKey != lastPublishedKey || wasInactive || forceClaimPriority

        if (metadataChanged) {
            broadcastCount++
            lastPublishedKey = dedupeKey

            val metaBuilder = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, payload.mediaId)
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, payload.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, payload.artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, payload.album)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, payload.title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, payload.artist)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION, payload.album)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs.coerceAtLeast(0L))

            if (albumArt != null && !albumArt.isRecycled) {
                metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, albumArt)
                metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, albumArt)
            }

            val metadata = metaBuilder.build()
            session.setMetadata(metadata)

            // Also publish a 1-item NowPlaying queue with incrementing activeQueueItemId when
            // cycleMediaId is enabled so AVRCP 1.4-1.6 car stereos reliably fire TRACK_CHANGED.
            val activeQueueId = if (settings.cycleMediaId) broadcastCount else 1L
            val descBuilder = MediaDescriptionCompat.Builder()
                .setMediaId(payload.mediaId)
                .setTitle(payload.title)
                .setSubtitle(payload.artist)
                .setDescription(payload.album)
            if (albumArt != null && !albumArt.isRecycled) {
                descBuilder.setIconBitmap(albumArt)
            }
            session.setQueue(listOf(MediaSessionCompat.QueueItem(descBuilder.build(), activeQueueId)))
            session.setPlaybackState(buildPlaybackState(isPlaying, positionMs, playbackSpeed, activeQueueId))

            if (settings.sendLegacyBroadcast) {
                sendLegacyAvrcpIntent(payload, durationMs, positionMs, isPlaying)
            }
        }

        return payload.copy(
            isBroadcasting = true,
            updateCount = broadcastCount,
        )
    }

    /**
     * Cleanly deactivates the proxy session and stops the silent audio hold so the source player
     * immediately resumes native AVRCP ownership when music pauses or Bluetooth disconnects.
     */
    fun deactivate(): AvrcpBroadcastPayload {
        stopSilentAudioHold()
        if (isProxyActive) {
            isProxyActive = false
            lastPublishedKey = null
            mediaSession?.apply {
                setPlaybackState(buildPlaybackState(isPlaying = false, positionMs = 0L, speed = 0f))
                isActive = false
            }
        }
        return AvrcpBroadcastPayload(isBroadcasting = false, updateCount = broadcastCount)
    }

    fun release() {
        deactivate()
        mediaSession?.release()
        mediaSession = null
        audioScope.cancel()
    }

    private fun buildPlaybackState(
        isPlaying: Boolean,
        positionMs: Long,
        speed: Float,
        activeQueueItemId: Long = MediaSessionCompat.QueueItem.UNKNOWN_ID.toLong(),
    ): PlaybackStateCompat {
        val state = if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP

        return PlaybackStateCompat.Builder()
            .setActions(actions)
            .setActiveQueueItemId(activeQueueItemId)
            .setState(
                state,
                positionMs.coerceAtLeast(0L),
                if (isPlaying) speed.coerceAtLeast(0.1f) else 0f,
                SystemClock.elapsedRealtime(),
            )
            .build()
    }

    /**
     * Holds an infinitely looping MODE_STATIC 1-second digital-silence AudioTrack (USAGE_MEDIA)
     * WITHOUT calling AudioManager.requestAudioFocus().
     *
     * Why: Android 12-15 MediaSessionService & Bluetooth MediaPlayerList promote whichever active
     * MediaSession most recently started USAGE_MEDIA audio playback. Because we never request audio
     * focus, Spotify / YouTube Music continues playing completely uninterrupted while Android routes
     * Media Player & Bluetooth AVRCP metadata to Bluerics.
     */
    private fun ensureSilentAudioHold(reassert: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val shouldReassert = reassert && (now - lastReassertElapsedMs >= 1_500L)

        audioScope.launch {
            synchronized(audioLock) {
                try {
                    val existing = silentTrack
                    if (existing != null && existing.state == AudioTrack.STATE_INITIALIZED) {
                        if (existing.playState != AudioTrack.PLAYSTATE_PLAYING) {
                            existing.play()
                            lastReassertElapsedMs = SystemClock.elapsedRealtime()
                        } else if (shouldReassert) {
                            // Brief pause -> play re-emits AudioPlaybackConfiguration STARTED so
                            // MediaSessionService refreshes Bluerics as the active media button session
                            existing.pause()
                            existing.play()
                            lastReassertElapsedMs = SystemClock.elapsedRealtime()
                        }
                        return@synchronized
                    }

                    runCatching { existing?.release() }
                    silentTrack = null

                    val sampleRate = 16_000
                    val minBytes = AudioTrack.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast(3_200)
                    val bufferBytes = maxOf(sampleRate * 2, ((minBytes + 1) / 2) * 2)
                    val frameCount = bufferBytes / 2
                    val silence = ByteArray(bufferBytes) // pure digital silence (all zeros)

                    val track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setSampleRate(sampleRate)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .setBufferSizeInBytes(bufferBytes)
                        .build()

                    // NOTE: For MODE_STATIC, AudioTrack starts in STATE_NO_STATIC_DATA (not
                    // STATE_INITIALIZED) until write() populates the buffer!
                    if (track.state != AudioTrack.STATE_UNINITIALIZED) {
                        val written = track.write(silence, 0, silence.size)
                        if (written > 0 && track.state == AudioTrack.STATE_INITIALIZED) {
                            track.setLoopPoints(0, frameCount, -1)
                            track.play()
                            silentTrack = track
                            lastReassertElapsedMs = SystemClock.elapsedRealtime()
                        } else {
                            track.release()
                        }
                    } else {
                        track.release()
                    }
                } catch (_: Exception) {
                    // Non-fatal; MediaSession itself still functions
                }
            }
        }
    }

    private fun stopSilentAudioHold() {
        audioScope.launch {
            synchronized(audioLock) {
                silentTrack?.let { track ->
                    runCatching {
                        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            track.stop()
                        }
                        track.release()
                    }
                }
                silentTrack = null
            }
        }
    }

    private fun sendLegacyAvrcpIntent(
        payload: AvrcpBroadcastPayload,
        durationMs: Long,
        positionMs: Long,
        isPlaying: Boolean,
    ) {
        runCatching {
            val metaIntent = Intent("com.android.music.metachanged").apply {
                putExtra("track", payload.title)
                putExtra("artist", payload.artist)
                putExtra("album", payload.album)
                putExtra("duration", durationMs)
                putExtra("position", positionMs)
                putExtra("playing", isPlaying)
            }
            context.sendBroadcast(metaIntent)

            val stateIntent = Intent("com.android.music.playstatechanged").apply {
                putExtra("track", payload.title)
                putExtra("artist", payload.artist)
                putExtra("album", payload.album)
                putExtra("duration", durationMs)
                putExtra("position", positionMs)
                putExtra("playing", isPlaying)
            }
            context.sendBroadcast(stateIntent)
        }
    }
}

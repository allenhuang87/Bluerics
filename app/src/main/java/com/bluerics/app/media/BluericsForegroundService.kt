package com.bluerics.app.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.bluerics.app.BluericsApplication
import com.bluerics.app.MainActivity
import com.bluerics.app.R
import com.bluerics.app.model.BluericsLiveState
import com.bluerics.app.model.SyncStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service hosting [AvrcpLyricsBroadcaster] and posting a dedicated `MediaStyle`
 * notification linked to our proxy `MediaSessionCompat.Token` whenever lyrics are broadcasting.
 *
 * Using separate notification IDs for Standby vs active MediaStyle ensures Android 11-15 &
 * Samsung One UI SystemUI always promote Bluerics cleanly into the System Media Player
 * (Quick Settings, Lock screen, Now Bar) without leaving a duplicate plain notification.
 */
class BluericsForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var broadcaster: AvrcpLyricsBroadcaster
    private var lastNotificationSummary: String = ""
    private var currentForegroundId: Int = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        val app = applicationContext as BluericsApplication
        broadcaster = AvrcpLyricsBroadcaster(this, app.engine.transportDelegate)
        broadcaster.ensureInitialized()
        app.engine.attachBroadcaster(broadcaster)

        updateNotificationForState(app.engine.liveState.value, app.engine.albumArt.value, forceForeground = true)

        serviceScope.launch {
            app.engine.liveState.collectLatest { state ->
                val art = app.engine.albumArt.value
                val summary = listOf(
                    state.status,
                    state.isPlaying,
                    state.track?.title,
                    state.avrcpPayload.isBroadcasting,
                    state.avrcpPayload.title,
                    state.avrcpPayload.artist,
                    state.bluetoothState.deviceName,
                    state.activeOffsetMs,
                    art?.generationId,
                ).joinToString("|")

                if (summary != lastNotificationSummary) {
                    lastNotificationSummary = summary
                    updateNotificationForState(state, art, forceForeground = false)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as BluericsApplication
        when (intent?.action) {
            ACTION_PREV -> app.engine.transportDelegate.onSkipToPrevious()
            ACTION_PLAY_PAUSE -> {
                if (app.engine.liveState.value.isPlaying) {
                    app.engine.transportDelegate.onPause()
                } else {
                    app.engine.transportDelegate.onPlay()
                }
            }
            ACTION_NEXT -> app.engine.transportDelegate.onSkipToNext()
            ACTION_OFFSET_MINUS -> app.engine.nudgeTrackOffset(-200L)
            ACTION_OFFSET_PLUS -> app.engine.nudgeTrackOffset(+200L)
            ACTION_STOP -> {
                app.engine.stopSimulation()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(STANDBY_NOTIFICATION_ID)
        nm.cancel(MEDIA_NOTIFICATION_ID)

        val app = applicationContext as BluericsApplication
        app.engine.detachBroadcaster(broadcaster)
        broadcaster.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun updateNotificationForState(
        state: BluericsLiveState,
        albumArt: Bitmap?,
        forceForeground: Boolean,
    ) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val isBroadcasting = state.avrcpPayload.isBroadcasting && broadcaster.isActive
        val targetId = if (isBroadcasting) MEDIA_NOTIFICATION_ID else STANDBY_NOTIFICATION_ID
        val notification = if (isBroadcasting) {
            buildMediaPlayerNotification(state, albumArt)
        } else {
            buildStandbyNotification(state, albumArt)
        }

        val switchingSlot = targetId != currentForegroundId
        if (forceForeground || switchingSlot) {
            val previousId = currentForegroundId
            startForegroundCompat(targetId, notification)
            currentForegroundId = targetId
            if (previousId != 0 && previousId != targetId) {
                nm.cancel(previousId)
            }
        } else {
            nm.notify(targetId, notification)
        }
    }

    private fun startForegroundCompat(notificationId: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(notificationId, notification)
        }
    }

    private fun buildMediaPlayerNotification(state: BluericsLiveState, albumArt: Bitmap?): Notification {
        val title = state.avrcpPayload.title.ifBlank { state.track?.title ?: "Bluerics Bluetooth Lyrics" }
        val subtitle = state.avrcpPayload.artist.ifBlank { state.track?.artist ?: "" }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bluerics)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSubText(state.bluetoothState.deviceName ?: if (state.isSimulated) "Simulator" else "Bluetooth Lyrics")
            .setContentIntent(openAppPendingIntent())
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Previous", serviceActionIntent(10, ACTION_PREV))
            .addAction(
                if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (state.isPlaying) "Pause" else "Play",
                serviceActionIntent(11, ACTION_PLAY_PAUSE),
            )
            .addAction(android.R.drawable.ic_media_next, "Next", serviceActionIntent(12, ACTION_NEXT))
            .setStyle(
                MediaStyle()
                    .setMediaSession(broadcaster.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )

        if (albumArt != null && !albumArt.isRecycled) {
            builder.setLargeIcon(albumArt)
        }

        return builder.build()
    }

    private fun buildStandbyNotification(state: BluericsLiveState, albumArt: Bitmap?): Notification {
        val title = state.track?.title ?: "Bluerics Bluetooth Lyrics"
        val subtitle = when (state.status) {
            SyncStatus.WAITING_FOR_BLUETOOTH -> "Waiting for Bluetooth audio • ${state.track?.title.orEmpty()}"
            else -> state.status.label
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bluerics)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, "-200ms", serviceActionIntent(1, ACTION_OFFSET_MINUS))
            .addAction(0, "+200ms", serviceActionIntent(2, ACTION_OFFSET_PLUS))
            .addAction(0, "Stop", serviceActionIntent(3, ACTION_STOP))

        if (albumArt != null && !albumArt.isRecycled) {
            builder.setLargeIcon(albumArt)
        }

        return builder.build()
    }

    private fun openAppPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun serviceActionIntent(requestCode: Int, action: String): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, BluericsForegroundService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bluetooth Lyrics Media Player",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Displays live Bluetooth AVRCP lyrics in Android's Media Player"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "bluerics_media_player"
        private const val STANDBY_NOTIFICATION_ID = 4201
        private const val MEDIA_NOTIFICATION_ID = 4202
        private const val ACTION_PREV = "com.bluerics.app.ACTION_PREV"
        private const val ACTION_PLAY_PAUSE = "com.bluerics.app.ACTION_PLAY_PAUSE"
        private const val ACTION_NEXT = "com.bluerics.app.ACTION_NEXT"
        private const val ACTION_OFFSET_MINUS = "com.bluerics.app.ACTION_OFFSET_MINUS"
        private const val ACTION_OFFSET_PLUS = "com.bluerics.app.ACTION_OFFSET_PLUS"
        private const val ACTION_STOP = "com.bluerics.app.ACTION_STOP"

        fun start(context: Context) {
            val intent = Intent(context, BluericsForegroundService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BluericsForegroundService::class.java))
        }
    }
}

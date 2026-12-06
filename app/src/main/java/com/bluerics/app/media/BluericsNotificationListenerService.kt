package com.bluerics.app.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.bluerics.app.BluericsApplication
import com.bluerics.app.model.KnownMusicApps
import com.bluerics.app.model.SourcePlaybackSnapshot
import com.bluerics.app.model.TrackInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Observes active system MediaSessions (Spotify, YouTube Music, Apple Music, etc.)
 * via [MediaSessionManager] using Notification Listener privileges, while excluding Bluerics's
 * own proxy MediaSession to prevent feedback loops.
 */
class BluericsNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSessionManager: MediaSessionManager? = null
    private val trackedControllers = mutableMapOf<String, TrackedController>()
    private var listenerRegistered = false

    private data class TrackedController(
        val controller: MediaController,
        val callback: MediaController.Callback,
        var lastUpdatedElapsedMs: Long = SystemClock.elapsedRealtime(),
    )

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        syncControllers(controllers.orEmpty())
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        mediaSessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager

        val app = applicationContext as BluericsApplication
        serviceScope.launch {
            app.settingsRepository.settingsFlow.collectLatest {
                refreshSessionsNow()
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        val app = applicationContext as BluericsApplication
        app.engine.setNotificationListenerConnected(true)
        registerSessionListener()
        refreshSessionsNow()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        val app = applicationContext as BluericsApplication
        app.engine.setNotificationListenerConnected(false)
        unregisterSessionListener()
        clearTrackedControllers()
        app.engine.onSourcePlaybackUpdated(SourcePlaybackSnapshot(), null, null)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // MediaSessionManager callbacks handle updates reactively; nothing needed here
    }

    override fun onDestroy() {
        unregisterSessionListener()
        clearTrackedControllers()
        serviceScope.cancel()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun refreshSessionsNow() {
        val manager = mediaSessionManager ?: return
        val component = ComponentName(this, BluericsNotificationListenerService::class.java)
        val sessions = runCatching { manager.getActiveSessions(component) }.getOrDefault(emptyList())
        syncControllers(sessions)
    }

    private fun registerSessionListener() {
        if (listenerRegistered) return
        val manager = mediaSessionManager ?: return
        val component = ComponentName(this, BluericsNotificationListenerService::class.java)
        runCatching {
            manager.addOnActiveSessionsChangedListener(activeSessionsListener, component)
            listenerRegistered = true
        }
    }

    private fun unregisterSessionListener() {
        if (!listenerRegistered) return
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(activeSessionsListener)
        }
        listenerRegistered = false
    }

    private fun syncControllers(controllers: List<MediaController>) {
        val app = applicationContext as BluericsApplication
        val settings = app.engine.currentSettings()

        val validControllers = controllers.filter { controller ->
            val pkg = controller.packageName
            if (pkg == packageName || pkg in KnownMusicApps.ignoredPackages) return@filter false
            if (settings.monitorAllMusicApps) {
                true
            } else {
                pkg in settings.allowedPackages
            }
        }

        val incomingKeys = validControllers.map { controllerKey(it) }.toSet()

        // Remove stale controllers
        val toRemove = trackedControllers.keys.filter { it !in incomingKeys }
        for (key in toRemove) {
            trackedControllers.remove(key)?.let { entry ->
                runCatching { entry.controller.unregisterCallback(entry.callback) }
            }
        }

        // Register callbacks for newly discovered controllers
        for (controller in validControllers) {
            val key = controllerKey(controller)
            if (key !in trackedControllers) {
                val callback = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        trackedControllers[key]?.lastUpdatedElapsedMs = SystemClock.elapsedRealtime()
                        emitBestSession()
                    }

                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        trackedControllers[key]?.lastUpdatedElapsedMs = SystemClock.elapsedRealtime()
                        emitBestSession()
                    }

                    override fun onSessionDestroyed() {
                        trackedControllers.remove(key)
                        emitBestSession()
                    }
                }
                runCatching {
                    controller.registerCallback(callback)
                    trackedControllers[key] = TrackedController(controller, callback)
                }
            }
        }

        emitBestSession()
    }

    private fun emitBestSession() {
        val app = applicationContext as BluericsApplication
        val entries = trackedControllers.values.toList()

        // Prefer actively playing or buffering session with valid title; fall back to most recently updated
        val selected = entries
            .filter { extractTrackInfo(it.controller) != null }
            .sortedWith(
                compareByDescending<TrackedController> { isPlayingState(it.controller.playbackState?.state) }
                    .thenByDescending { it.controller.playbackState?.state == PlaybackState.STATE_BUFFERING }
                    .thenByDescending { it.lastUpdatedElapsedMs }
            )
            .firstOrNull()

        if (selected == null) {
            app.engine.onSourcePlaybackUpdated(SourcePlaybackSnapshot(), null, null)
            return
        }

        val controller = selected.controller
        val track = extractTrackInfo(controller) ?: return
        val pbState = controller.playbackState
        val isPlaying = isPlayingState(pbState?.state)
        val basePos = pbState?.position?.coerceAtLeast(0L) ?: 0L
        val lastUpdate = pbState?.lastPositionUpdateTime
            ?.takeIf { it > 0L }
            ?: SystemClock.elapsedRealtime()
        val speed = pbState?.playbackSpeed?.takeIf { it > 0f } ?: 1.0f

        val metadata = controller.metadata
        val art: Bitmap? = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)

        val snapshot = SourcePlaybackSnapshot(
            track = track,
            isPlaying = isPlaying,
            basePositionMs = basePos,
            lastPositionUpdateElapsedMs = lastUpdate,
            playbackSpeed = speed,
            isSimulated = false,
        )

        app.engine.onSourcePlaybackUpdated(
            snapshot = snapshot,
            albumArt = art,
            controller = controller,
        )

        // Ensure foreground service runs while music is playing and Bluerics is enabled
        if (isPlaying && app.engine.currentSettings().serviceEnabled) {
            BluericsForegroundService.start(applicationContext)
        }
    }

    private fun extractTrackInfo(controller: MediaController): TrackInfo? {
        val meta = controller.metadata ?: return null
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: return null
        if (title.isBlank()) return null

        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""

        val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
        val duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val pkg = controller.packageName
        val appName = resolveAppLabel(pkg)

        return TrackInfo(
            title = title.trim(),
            artist = artist.trim(),
            album = album.trim(),
            durationMs = duration,
            packageName = pkg,
            appName = appName,
        )
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val appInfo = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        }.getOrElse { KnownMusicApps.displayNameFor(pkg) }
    }

    private fun isPlayingState(state: Int?): Boolean = state == PlaybackState.STATE_PLAYING

    private fun controllerKey(controller: MediaController): String =
        "${controller.packageName}:${controller.sessionToken.hashCode()}"

    private fun clearTrackedControllers() {
        trackedControllers.values.forEach { entry ->
            runCatching { entry.controller.unregisterCallback(entry.callback) }
        }
        trackedControllers.clear()
    }

    companion object {
        @Volatile
        private var instance: BluericsNotificationListenerService? = null

        fun requestRefresh() {
            instance?.refreshSessionsNow()
        }

        fun isNotificationAccessEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, BluericsNotificationListenerService::class.java)
            val flattened = target.flattenToString()
            val shortFlattened = target.flattenToShortString()
            return flat.split(":").any { token ->
                token.equals(flattened, ignoreCase = true) ||
                    token.equals(shortFlattened, ignoreCase = true)
            }
        }

        fun openNotificationAccessSettingsIntent(): android.content.Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            } else {
                android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
            }
        }
    }
}

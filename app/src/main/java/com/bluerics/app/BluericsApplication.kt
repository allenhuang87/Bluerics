package com.bluerics.app

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.bluerics.app.data.LyricsDiskCache
import com.bluerics.app.data.SettingsRepository
import com.bluerics.app.media.BluetoothAudioMonitor
import com.bluerics.app.media.CarLyricsPublisher
import com.bluerics.app.media.LyricsEngine
import com.bluerics.app.playback.PlaybackController
import com.bluerics.app.playback.PlaybackService
import com.bluerics.app.provider.KuGouProvider
import com.bluerics.app.provider.LrcLibProvider
import com.bluerics.app.provider.LrcRedProvider
import com.bluerics.app.provider.LyricsRepository
import com.bluerics.app.source.MusicFiles
import com.bluerics.app.source.SmbClient
import com.bluerics.app.source.SmbCredentialStore
import com.bluerics.app.source.SmbDataSourceFactory
import com.bluerics.app.source.SmbEntry
import com.bluerics.app.source.SmbFileReader
import com.bluerics.app.source.SmbSourceConfig
import com.bluerics.app.source.SmbUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class BluericsApplication : Application() {

    lateinit var okHttpClient: OkHttpClient
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var lyricsRepository: LyricsRepository
        private set

    lateinit var credentialStore: SmbCredentialStore
        private set

    lateinit var smbDataSourceFactory: SmbDataSourceFactory
        private set

    lateinit var playbackController: PlaybackController
        private set

    lateinit var lyricsEngine: LyricsEngine
        private set

    lateinit var bluetoothMonitor: BluetoothAudioMonitor
        private set

    lateinit var mainActivityPendingIntent: PendingIntent
        private set

    /** Folder contents seen so far, keyed by "sourceId:path". Used to find sibling .lrc files. */
    private val listingCache = ConcurrentHashMap<String, List<SmbEntry>>()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val readers = ConcurrentHashMap<String, SmbClient>()

    private var servicePlayer: Player? = null
    private var carPublisher: CarLyricsPublisher? = null
    private var tickerJob: Job? = null

    /** The original media item of the current track, before any lyric line was written into it. */
    private var originalItem: MediaItem? = null

    override fun onCreate() {
        super.onCreate()

        okHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        settingsRepository = SettingsRepository(this)
        credentialStore = SmbCredentialStore(this).also { it.load() }

        lyricsRepository = LyricsRepository(
            providersList = listOf(
                LrcRedProvider(okHttpClient),
                LrcLibProvider(okHttpClient),
                KuGouProvider(okHttpClient),
            ),
            diskCache = LyricsDiskCache(cacheDir),
        )

        bluetoothMonitor = BluetoothAudioMonitor(this).also { it.start() }

        mainActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        smbDataSourceFactory = SmbDataSourceFactory {
            readerFor(activeSourceId) ?: throw IllegalStateException("No SMB source is selected")
        }
        playbackController = PlaybackController(this)
        lyricsEngine = LyricsEngine(lyricsRepository, settingsRepository) { readerFor(it) }

        appScope.launch { credentialStore.sources.collect { onSourcesChanged(it) } }
    }

    /** The source of the track that is currently being loaded or played. */
    @Volatile
    var activeSourceId: String = ""
        private set

    /** Selects the source that the data source should read from. */
    fun setActiveSource(sourceId: String) {
        activeSourceId = sourceId
    }

    fun readerFor(sourceId: String): SmbFileReader? {
        val config = credentialStore.sourceById(sourceId) ?: return null
        return readers.getOrPut(sourceId) {
            SmbClient(config, credentialStore.passwordFor(sourceId))
        }
    }

    /** Lists a folder on [sourceId] and caches the result so sibling .lrc files can be found. */
    fun listFolder(sourceId: String, path: String, onDone: (Result<List<SmbEntry>>) -> Unit) {
        appScope.launch {
            val result = runCatching {
                val reader = readerFor(sourceId) ?: throw IllegalStateException("Source not found")
                val listing = reader.list(path)
                listing.folders + listing.files
            }
            listingCache["$sourceId:$path"] = result.getOrNull().orEmpty()
            withContext(Dispatchers.Main) { onDone(result) }
        }
    }

    private suspend fun onSourcesChanged(sources: List<SmbSourceConfig>) {
        // Close readers whose source was removed or edited.
        val ids = sources.map { it.id }.toSet()
        readers.filterKeys { it !in ids }.forEach { (id, reader) ->
            runCatching { reader.close() }
            readers.remove(id)
        }
    }

    /** Called by [PlaybackService] once its player exists. */
    fun onPlaybackServiceReady(service: PlaybackService) {
        val player = service.player ?: return
        servicePlayer = player
        carPublisher = CarLyricsPublisher(player) { lyricsEngine.currentSettings() }

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                onCurrentTrackChanged(mediaItem)
            }
        })
        onCurrentTrackChanged(player.currentMediaItem)

        tickerJob?.cancel()
        tickerJob = appScope.launch {
            var wasPushing = false
            while (isActive) {
                val p = servicePlayer
                val publisher = carPublisher
                if (p != null && publisher != null) {
                    val pushing = withContext(Dispatchers.Main) { tick(p, publisher) }
                    if (!pushing && wasPushing) {
                        // Lyrics stopped (pause, Bluetooth off, song without lyrics):
                        // put the real title back on the head unit.
                        originalItem?.let { withContext(Dispatchers.Main) { publisher.restore(it) } }
                    }
                    wasPushing = pushing
                }
                delay(250L)
            }
        }
    }

    fun onPlaybackServiceDestroyed(service: PlaybackService) {
        tickerJob?.cancel()
        tickerJob = null
        servicePlayer = null
        carPublisher = null
        originalItem = null
    }

    /**
     * Runs one step of the lyrics ticker. Returns true while a lyric line is being shown
     * on the head unit.
     */
    private fun tick(player: Player, publisher: CarLyricsPublisher): Boolean {
        val settings = lyricsEngine.currentSettings()
        if (!settings.serviceEnabled || !player.isPlaying) return false
        // With "Bluetooth only", wait for a Bluetooth audio device before sending lyrics.
        if (settings.bluetoothOnly && !bluetoothMonitor.state.value.isConnected) return false

        val changed = lyricsEngine.onPositionUpdate(player.currentPosition)
        val payload = lyricsEngine.carMetadata() ?: return false
        if (changed) publisher.publish(payload)
        return true
    }

    private fun onCurrentTrackChanged(mediaItem: MediaItem?) {
        if (mediaItem == null) return
        val parsed = SmbUri.parse(mediaItem.localConfiguration?.uri ?: return) ?: return
        setActiveSource(parsed.sourceId)

        // Keep the item as it was before any lyric line replaced its title.
        originalItem = mediaItem.buildUpon()
            .setMediaId(mediaIdWithoutLine(mediaItem.mediaId))
            .build()
        carPublisher?.onTrackStarted(originalItem!!)

        val fileName = parsed.path.substringAfterLast('/')
        val info = com.bluerics.app.model.TrackInfo(
            title = mediaItem.mediaMetadata.title?.toString().orEmpty().ifBlank { fileName },
            artist = mediaItem.mediaMetadata.artist?.toString().orEmpty(),
            durationMs = servicePlayer?.duration?.takeIf { it > 0L } ?: 0L,
        )
        // A .lrc with the same name as the song, in the same folder.
        val folder = parsed.path.substringBeforeLast('/', "")
        val lrcPath = listingCache["${parsed.sourceId}:$folder"]
            ?.firstOrNull { entry -> !entry.isDirectory && entry.name in MusicFiles.lyricsFileNames(fileName) }
            ?.path
        lyricsEngine.onTrackChanged(info, parsed.sourceId, lrcPath)
    }

    /** Media ids get a "#<n>" suffix while lyrics are pushed; strip it to get the original back. */
    private fun mediaIdWithoutLine(mediaId: String): String =
        if (mediaId.startsWith(SmbUri.SCHEME)) mediaId.substringBeforeLast('#') else mediaId
}

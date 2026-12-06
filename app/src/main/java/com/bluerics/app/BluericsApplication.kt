package com.bluerics.app

import android.app.Application
import com.bluerics.app.data.LyricsDiskCache
import com.bluerics.app.data.SettingsRepository
import com.bluerics.app.media.BluetoothAudioMonitor
import com.bluerics.app.media.BluericsEngine
import com.bluerics.app.provider.KuGouProvider
import com.bluerics.app.provider.LrcLibProvider
import com.bluerics.app.provider.LrcRedProvider
import com.bluerics.app.provider.LyricsRepository
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class BluericsApplication : Application() {

    lateinit var okHttpClient: OkHttpClient
        private set

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var lyricsRepository: LyricsRepository
        private set

    lateinit var engine: BluericsEngine
        private set

    override fun onCreate() {
        super.onCreate()

        okHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        settingsRepository = SettingsRepository(this)

        val diskCache = LyricsDiskCache(cacheDir)
        lyricsRepository = LyricsRepository(
            providersList = listOf(
                LrcRedProvider(okHttpClient),
                LrcLibProvider(okHttpClient),
                KuGouProvider(okHttpClient),
            ),
            diskCache = diskCache,
        )

        val btMonitor = BluetoothAudioMonitor(this)
        engine = BluericsEngine(
            context = this,
            lyricsRepository = lyricsRepository,
            settingsRepository = settingsRepository,
            bluetoothMonitor = btMonitor,
        )
    }
}

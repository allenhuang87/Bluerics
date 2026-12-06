package com.bluerics.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bluerics.app.model.AvrcpFormatMode
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.KnownMusicApps
import com.bluerics.app.model.LyricsProviderId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.bluericsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bluerics_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val SERVICE_ENABLED = booleanPreferencesKey("service_enabled")
        val BLUETOOTH_ONLY = booleanPreferencesKey("bluetooth_only")
        val AVRCP_FORMAT_MODE = stringPreferencesKey("avrcp_format_mode")
        val PROVIDER_ORDER = stringPreferencesKey("provider_order")
        val ENABLED_PROVIDERS = stringSetPreferencesKey("enabled_providers")
        val GLOBAL_OFFSET_MS = longPreferencesKey("global_offset_ms")
        val CYCLE_MEDIA_ID = booleanPreferencesKey("cycle_media_id")
        val SILENT_AUDIO_PULSE = booleanPreferencesKey("silent_audio_pulse")
        val SEND_LEGACY_BROADCAST = booleanPreferencesKey("send_legacy_broadcast")
        val SHOW_TRANSLATION_IN_BRACKET = booleanPreferencesKey("show_translation_in_bracket")
        val MAX_LINE_LENGTH = intPreferencesKey("max_line_length")
        val MONITOR_ALL_MUSIC_APPS = booleanPreferencesKey("monitor_all_music_apps")
        val ALLOWED_PACKAGES = stringSetPreferencesKey("allowed_packages")
    }

    val settingsFlow: Flow<BluericsSettings> = context.bluericsDataStore.data.map { prefs ->
        val enabledRaw = prefs[Keys.ENABLED_PROVIDERS]
        val enabledSet = if (enabledRaw == null) {
            LyricsProviderId.entries.toSet()
        } else {
            enabledRaw.mapNotNull { name -> LyricsProviderId.entries.firstOrNull { it.name == name } }.toSet()
        }

        BluericsSettings(
            serviceEnabled = prefs[Keys.SERVICE_ENABLED] ?: true,
            bluetoothOnly = prefs[Keys.BLUETOOTH_ONLY] ?: true,
            avrcpFormatMode = AvrcpFormatMode.fromName(prefs[Keys.AVRCP_FORMAT_MODE]),
            providerOrder = LyricsProviderId.fromStorageString(prefs[Keys.PROVIDER_ORDER]),
            enabledProviders = enabledSet,
            globalOffsetMs = prefs[Keys.GLOBAL_OFFSET_MS] ?: 0L,
            cycleMediaId = prefs[Keys.CYCLE_MEDIA_ID] ?: true,
            silentAudioPulse = prefs[Keys.SILENT_AUDIO_PULSE] ?: true,
            sendLegacyBroadcast = prefs[Keys.SEND_LEGACY_BROADCAST] ?: false,
            showTranslationInBracket = prefs[Keys.SHOW_TRANSLATION_IN_BRACKET] ?: false,
            maxLineLength = prefs[Keys.MAX_LINE_LENGTH] ?: 0,
            monitorAllMusicApps = prefs[Keys.MONITOR_ALL_MUSIC_APPS] ?: true,
            allowedPackages = prefs[Keys.ALLOWED_PACKAGES] ?: KnownMusicApps.defaultPackages,
        )
    }

    suspend fun update(transform: (BluericsSettings) -> BluericsSettings) {
        val current = settingsFlow.first()
        val updated = transform(current)
        context.bluericsDataStore.edit { prefs ->
            prefs[Keys.SERVICE_ENABLED] = updated.serviceEnabled
            prefs[Keys.BLUETOOTH_ONLY] = updated.bluetoothOnly
            prefs[Keys.AVRCP_FORMAT_MODE] = updated.avrcpFormatMode.name
            prefs[Keys.PROVIDER_ORDER] = updated.providerOrder.joinToString(",") { it.name }
            prefs[Keys.ENABLED_PROVIDERS] = updated.enabledProviders.map { it.name }.toSet()
            prefs[Keys.GLOBAL_OFFSET_MS] = updated.globalOffsetMs.coerceIn(-5000L, 5000L)
            prefs[Keys.CYCLE_MEDIA_ID] = updated.cycleMediaId
            prefs[Keys.SILENT_AUDIO_PULSE] = updated.silentAudioPulse
            prefs[Keys.SEND_LEGACY_BROADCAST] = updated.sendLegacyBroadcast
            prefs[Keys.SHOW_TRANSLATION_IN_BRACKET] = updated.showTranslationInBracket
            prefs[Keys.MAX_LINE_LENGTH] = updated.maxLineLength.coerceIn(0, 120)
            prefs[Keys.MONITOR_ALL_MUSIC_APPS] = updated.monitorAllMusicApps
            prefs[Keys.ALLOWED_PACKAGES] = updated.allowedPackages
        }
    }

    suspend fun getTrackOffsetMs(trackCacheKey: String): Long {
        val key = longPreferencesKey("track_offset_${trackCacheKey.hashCode()}")
        return context.bluericsDataStore.data.first()[key] ?: 0L
    }

    suspend fun setTrackOffsetMs(trackCacheKey: String, offsetMs: Long) {
        val key = longPreferencesKey("track_offset_${trackCacheKey.hashCode()}")
        context.bluericsDataStore.edit { prefs ->
            prefs[key] = offsetMs.coerceIn(-5000L, 5000L)
        }
    }
}

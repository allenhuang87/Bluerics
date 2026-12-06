package com.bluerics.app.model

import kotlinx.serialization.Serializable

@Serializable
enum class LyricsProviderId(
    val displayName: String,
    val shortLabel: String,
    val attributionUrl: String,
    val description: String,
) {
    LRC_RED(
        displayName = "lrc.red",
        shortLabel = "lrc.red",
        attributionUrl = "https://lrc.red",
        description = "High-precision word & line synced lyrics (ELRC / TTML)"
    ),
    LRCLIB(
        displayName = "LRCLIB",
        shortLabel = "LRCLIB",
        attributionUrl = "https://lrclib.net",
        description = "Open-source community synced LRC database"
    ),
    KUGOU(
        displayName = "KuGou",
        shortLabel = "KuGou",
        attributionUrl = "https://www.kugou.com",
        description = "Extensive Asian & global catalog (LRC / KRC)"
    );

    companion object {
        val defaultOrder: List<LyricsProviderId> = listOf(LRC_RED, LRCLIB, KUGOU)

        fun fromStorageString(raw: String?): List<LyricsProviderId> {
            if (raw.isNullOrBlank()) return defaultOrder
            val parsed = raw.split(",")
                .mapNotNull { token -> entries.firstOrNull { it.name == token.trim() } }
                .distinct()
            return if (parsed.isEmpty()) defaultOrder else parsed + defaultOrder.filterNot { it in parsed }
        }
    }
}

enum class AvrcpFormatMode(
    val displayName: String,
    val previewDescription: String,
) {
    LYRIC_IN_TITLE_TRACK_IN_ARTIST(
        displayName = "Lyric in Title • Song in Artist",
        previewDescription = "Title = Lyric | Artist = Song - Artist | Album = Album (Classic Car BT Lyrics)"
    ),
    LYRIC_IN_TITLE_TRACK_IN_ALBUM(
        displayName = "Lyric in Title • Song in Album",
        previewDescription = "Title = Lyric | Artist = Artist | Album = Song"
    ),
    DUAL_LINE_LYRICS(
        displayName = "Two-Line Scrolling Lyrics",
        previewDescription = "Title = Current Lyric | Artist = Next Lyric | Album = Song - Artist"
    ),
    LYRIC_ONLY_TITLE(
        displayName = "Lyric in Title Only",
        previewDescription = "Title = Lyric | Artist = Artist | Album = Album"
    );

    companion object {
        fun fromName(name: String?): AvrcpFormatMode =
            entries.firstOrNull { it.name == name } ?: LYRIC_IN_TITLE_TRACK_IN_ARTIST
    }
}

data class TrackInfo(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val packageName: String = "",
    val appName: String = "",
) {
    val isValid: Boolean get() = title.isNotBlank()

    val cacheKey: String
        get() = "${artist.trim().lowercase()}|${title.trim().lowercase()}|${durationMs / 1000L}"

    val displaySubtitle: String
        get() = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" • ")
}

@Serializable
data class LyricWord(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

@Serializable
data class LyricLine(
    val startMs: Long,
    val endMs: Long? = null,
    val text: String,
    val translation: String? = null,
    val words: List<LyricWord> = emptyList(),
)

@Serializable
data class LyricsDocument(
    val provider: LyricsProviderId,
    val trackTitle: String,
    val artistName: String,
    val albumName: String? = null,
    val durationMs: Long? = null,
    val sourceUrl: String,
    val isSynced: Boolean,
    val lines: List<LyricLine>,
    val instrumental: Boolean = false,
) {
    /**
     * Binary search for the active lyric line at [positionMs].
     * Returns -1 if before the first timestamped line or if unsynced/empty.
     */
    fun findActiveLineIndex(positionMs: Long): Int {
        if (!isSynced || lines.isEmpty()) return -1
        if (positionMs < lines.first().startMs) return -1

        var low = 0
        var high = lines.lastIndex
        var result = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].startMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    fun nextNonBlankLine(afterIndex: Int): LyricLine? {
        if (afterIndex < 0) return lines.firstOrNull { it.text.isNotBlank() }
        for (i in (afterIndex + 1) until lines.size) {
            if (lines[i].text.isNotBlank()) return lines[i]
        }
        return null
    }
}

data class AvrcpBroadcastPayload(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val mediaId: String = "",
    val lineIndex: Int = -1,
    val isBroadcasting: Boolean = false,
    val updateCount: Long = 0L,
)

data class BluetoothAudioState(
    val isConnected: Boolean = false,
    val deviceName: String? = null,
    val transportType: String? = null,
)

enum class SyncStatus(val label: String) {
    IDLE("Idle — Play music to start"),
    PERMISSION_REQUIRED("Grant Notification Access to detect music"),
    WAITING_FOR_BLUETOOTH("Waiting for Bluetooth audio device"),
    LOADING_LYRICS("Fetching synced lyrics…"),
    BROADCASTING("Broadcasting Bluetooth Lyrics"),
    NO_LYRICS("No synced lyrics found"),
    INSTRUMENTAL("Instrumental track"),
    PAUSED("Paused"),
}

data class SourcePlaybackSnapshot(
    val track: TrackInfo? = null,
    val isPlaying: Boolean = false,
    val basePositionMs: Long = 0L,
    val lastPositionUpdateElapsedMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isSimulated: Boolean = false,
) {
    fun currentPositionMs(nowElapsedMs: Long): Long {
        if (!isPlaying) return basePositionMs.coerceAtLeast(0L)
        val delta = ((nowElapsedMs - lastPositionUpdateElapsedMs).coerceAtLeast(0L) * playbackSpeed).toLong()
        val raw = (basePositionMs + delta).coerceAtLeast(0L)
        val maxDuration = track?.durationMs ?: 0L
        return if (maxDuration > 0L) raw.coerceAtMost(maxDuration) else raw
    }
}

data class BluericsSettings(
    val serviceEnabled: Boolean = true,
    val bluetoothOnly: Boolean = true,
    val avrcpFormatMode: AvrcpFormatMode = AvrcpFormatMode.LYRIC_IN_TITLE_TRACK_IN_ARTIST,
    val providerOrder: List<LyricsProviderId> = LyricsProviderId.defaultOrder,
    val enabledProviders: Set<LyricsProviderId> = LyricsProviderId.entries.toSet(),
    val globalOffsetMs: Long = 0L,
    val cycleMediaId: Boolean = true,
    val silentAudioPulse: Boolean = true,
    val sendLegacyBroadcast: Boolean = false,
    val showTranslationInBracket: Boolean = false,
    val maxLineLength: Int = 0, // 0 = unlimited
    val monitorAllMusicApps: Boolean = true,
    val allowedPackages: Set<String> = KnownMusicApps.defaultPackages,
)

data class BluericsLiveState(
    val status: SyncStatus = SyncStatus.IDLE,
    val track: TrackInfo? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lyrics: LyricsDocument? = null,
    val activeLineIndex: Int = -1,
    val bluetoothState: BluetoothAudioState = BluetoothAudioState(),
    val avrcpPayload: AvrcpBroadcastPayload = AvrcpBroadcastPayload(),
    val activeOffsetMs: Long = 0L,
    val lastError: String? = null,
    val isSimulated: Boolean = false,
    val triedProviders: List<LyricsProviderId> = emptyList(),
)

object KnownMusicApps {
    data class AppPreset(val packageName: String, val displayName: String)

    val presets: List<AppPreset> = listOf(
        AppPreset("com.spotify.music", "Spotify"),
        AppPreset("com.spotify.lite", "Spotify Lite"),
        AppPreset("com.google.android.apps.youtube.music", "YouTube Music"),
        AppPreset("app.revanced.android.apps.youtube.music", "YT Music ReVanced"),
        AppPreset("com.apple.android.music", "Apple Music"),
        AppPreset("com.aspiro.tidal", "TIDAL"),
        AppPreset("deezer.android.app", "Deezer"),
        AppPreset("com.amazon.mp3", "Amazon Music"),
        AppPreset("com.soundcloud.android", "SoundCloud"),
        AppPreset("com.maxmpz.audioplayer", "Poweramp"),
        AppPreset("in.krosbits.musicolet", "Musicolet"),
        AppPreset("app.symfonik.music.player", "Symfonium"),
        AppPreset("tv.plex.labs.plexamp", "Plexamp"),
        AppPreset("com.netease.cloudmusic", "NetEase Cloud Music"),
        AppPreset("com.tencent.qqmusic", "QQ Music"),
        AppPreset("com.kugou.android", "KuGou Music"),
        AppPreset("com.bandcamp.android", "Bandcamp"),
    )

    val defaultPackages: Set<String> = presets.map { it.packageName }.toSet()

    // Non-music apps ignored even when "Monitor all music apps" is enabled
    val ignoredPackages: Set<String> = setOf(
        "com.bluerics.app",
        "com.android.systemui",
        "com.google.android.dialer",
        "com.android.incallui",
        "com.whatsapp",
        "org.telegram.messenger",
        "com.discord",
    )

    fun displayNameFor(packageName: String): String =
        presets.firstOrNull { it.packageName == packageName }?.displayName
            ?: packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
}

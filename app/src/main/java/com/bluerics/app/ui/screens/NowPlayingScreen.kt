package com.bluerics.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bluerics.app.media.LyricsState
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.SyncStatus
import com.bluerics.app.playback.PlaybackUiState

/** Shows the current track, the playback controls and the lyrics. */
@Composable
fun NowPlayingScreen(
    lyrics: LyricsState,
    playback: PlaybackUiState,
    bluetoothConnected: Boolean,
    bluetoothName: String?,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onNudgeOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onRetryProvider: (LyricsProviderId) -> Unit,
) {
    val listState = rememberLazyListState()

    LaunchedEffect(lyrics.activeLineIndex) {
        val idx = lyrics.activeLineIndex
        if (idx >= 0) {
            runCatching { listState.animateScrollToItem((idx - 1).coerceAtLeast(0)) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(8.dp))

        CarPreviewCard(
            lyrics = lyrics,
            playback = playback,
            bluetoothConnected = bluetoothConnected,
            bluetoothName = bluetoothName,
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = playback.queue.getOrNull(playback.currentIndex)?.title ?: "Nothing playing",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        playback.queue.getOrNull(playback.currentIndex)?.artist?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(Modifier.height(8.dp))

        val progress = if (playback.durationMs > 0L) {
            (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
        var dragging by remember { mutableStateOf<Float?>(null) }
        Slider(
            value = dragging ?: progress,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                val value = dragging
                if (value != null && playback.durationMs > 0L) onSeekTo((value * playback.durationMs).toLong())
                dragging = null
            },
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatMs(playback.positionMs), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
            Text(formatMs(playback.durationMs), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevious) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(36.dp)) }
            Spacer(Modifier.width(16.dp))
            IconButton(
                onClick = onPlayPause,
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            ) {
                Icon(
                    if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    "Play or pause",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(36.dp),
                )
            }
            Spacer(Modifier.width(16.dp))
            IconButton(onClick = onNext) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(36.dp)) }
        }

        playback.error?.let { message ->
            Spacer(Modifier.height(6.dp))
            Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(6.dp))

        if (lyrics.track != null) {
            OffsetRow(lyrics, onNudgeOffset, onResetOffset, onRetryProvider)
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            val doc = lyrics.lyrics
            when {
                lyrics.status == SyncStatus.LOADING_LYRICS -> CenteredMessage("Searching lyrics…")
                lyrics.status == SyncStatus.INSTRUMENTAL -> CenteredMessage("Instrumental track")
                doc != null && doc.lines.isNotEmpty() -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(doc.lines) { index, line ->
                            val active = index == lyrics.activeLineIndex
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else Color.Transparent)
                                    .clickable(enabled = doc.isSynced) { onSeekTo(line.startMs) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = line.text.ifBlank { "♪" },
                                    style = if (active) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                    color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (!line.translation.isNullOrBlank()) {
                                    Text(
                                        line.translation,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                else -> CenteredMessage(lyrics.lastError ?: "Play a song to see its lyrics")
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CarPreviewCard(
    lyrics: LyricsState,
    playback: PlaybackUiState,
    bluetoothConnected: Boolean,
    bluetoothName: String?,
) {
    Card(shape = RoundedCornerShape(18.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0E1B3A))
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.DirectionsCar, null, tint = Color(0xFF93C5FD), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("CAR DISPLAY", color = Color(0xFF93C5FD), style = MaterialTheme.typography.labelSmall)
                Spacer(Modifier.weight(1f))
                Icon(
                    if (bluetoothConnected) Icons.Rounded.BluetoothConnected else Icons.Rounded.Bluetooth,
                    null,
                    tint = if (bluetoothConnected) Color(0xFF6EE7B7) else Color(0xFF94A3B8),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = bluetoothName ?: if (bluetoothConnected) "Connected" else "No Bluetooth",
                    color = Color(0xFFCBD5E1),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (lyrics.isPushingToCar) lyrics.carTitle else (playback.queue.getOrNull(playback.currentIndex)?.title ?: "Waiting for music…"),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = lyrics.carArtist.ifBlank { playback.queue.getOrNull(playback.currentIndex)?.artist.orEmpty() },
                color = Color(0xFFBFDBFE),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (lyrics.isPushingToCar && lyrics.carAlbum.isNotBlank()) {
                Text(lyrics.carAlbum, color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun OffsetRow(
    lyrics: LyricsState,
    onNudge: (Long) -> Unit,
    onReset: () -> Unit,
    onRetryProvider: (LyricsProviderId) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Sync offset", style = MaterialTheme.typography.labelMedium)
                TextButtonless("-100ms") { onNudge(-100L) }
                Text(
                    "${if (lyrics.trackOffsetMs > 0) "+" else ""}${lyrics.trackOffsetMs}ms",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                )
                TextButtonless("+100ms") { onNudge(100L) }
                TextButtonless("Reset") { onReset() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LyricsProviderId.entries.forEach { provider ->
                    FilterChip(
                        selected = lyrics.lyrics?.provider == provider,
                        onClick = { onRetryProvider(provider) },
                        label = { Text(provider.shortLabel, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TextButtonless(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
}

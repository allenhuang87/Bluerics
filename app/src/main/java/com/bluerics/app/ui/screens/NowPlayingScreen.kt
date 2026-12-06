package com.bluerics.app.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bluerics.app.model.AvrcpBroadcastPayload
import com.bluerics.app.model.BluericsLiveState
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.LyricLine
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.model.SyncStatus
import com.bluerics.app.ui.PermissionSnapshot

@Composable
fun NowPlayingScreen(
    liveState: BluericsLiveState,
    settings: BluericsSettings,
    albumArt: Bitmap?,
    permissions: PermissionSnapshot,
    onOpenNotificationAccess: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onRequestBluetoothConnect: () -> Unit,
    onToggleService: (Boolean) -> Unit,
    onToggleBluetoothOnly: (Boolean) -> Unit,
    onSwitchProvider: (LyricsProviderId) -> Unit,
    onNudgeOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleSimPlayPause: () -> Unit,
    onStopSimulation: () -> Unit,
    onStartDemo: () -> Unit,
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()

    // Smoothly auto-scroll lyrics list whenever active line changes
    LaunchedEffect(liveState.activeLineIndex, liveState.lyrics?.sourceUrl) {
        val idx = liveState.activeLineIndex
        if (idx >= 0 && liveState.lyrics != null && idx < liveState.lyrics.lines.size) {
            val targetIndex = (idx - 1).coerceAtLeast(0)
            runCatching { listState.animateScrollToItem(targetIndex) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        // 1. Permission setup card (collapses automatically once granted)
        if (!permissions.hasNotificationAccess || !permissions.hasPostNotifications || !permissions.hasBluetoothConnect) {
            PermissionBannerCard(
                permissions = permissions,
                onOpenNotificationAccess = onOpenNotificationAccess,
                onRequestPostNotifications = onRequestPostNotifications,
                onRequestBluetoothConnect = onRequestBluetoothConnect,
            )
            Spacer(modifier = Modifier.height(10.dp))
        }

        // 2. Master Status & Bluetooth Banner
        MasterStatusCard(
            liveState = liveState,
            settings = settings,
            onToggleService = onToggleService,
            onToggleBluetoothOnly = onToggleBluetoothOnly,
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 3. Simulated Car Head Unit AVRCP Display Card
        CarHeadUnitPreviewCard(
            liveState = liveState,
            albumArt = albumArt,
            onToggleSimPlayPause = onToggleSimPlayPause,
            onStopSimulation = onStopSimulation,
            onStartDemo = onStartDemo,
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 4. Provider switcher + Sync offset bar (when a track is active)
        if (liveState.track != null) {
            ProviderAndOffsetRow(
                liveState = liveState,
                onSwitchProvider = onSwitchProvider,
                onNudgeOffset = onNudgeOffset,
                onResetOffset = onResetOffset,
                onOpenAttribution = { url ->
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                },
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        // 5. Synced Lyrics Viewer
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
        ) {
            val lyrics = liveState.lyrics
            when {
                liveState.status == SyncStatus.LOADING_LYRICS -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Searching lrc.red • LRCLIB • KuGou…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                lyrics != null && lyrics.instrumental -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Instrumental Track",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                lyrics != null && lyrics.lines.isNotEmpty() -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(lyrics.lines) { index, line ->
                            val isActive = index == liveState.activeLineIndex
                            LyricLineRow(
                                line = line,
                                isActive = isActive,
                                isSynced = lyrics.isSynced,
                                effectivePositionMs = (liveState.positionMs + liveState.activeOffsetMs).coerceAtLeast(0L),
                                onClick = { if (lyrics.isSynced) onSeekTo(line.startMs) },
                            )
                        }
                    }
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Rounded.Bluetooth,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = if (liveState.track == null) {
                                    "Play a song on Spotify, YouTube Music, or any player"
                                } else {
                                    liveState.lastError ?: "No synced lyrics found for this track"
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Bluerics intercepts active MediaSessions and streams live lyrics over Bluetooth AVRCP.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            FilledTonalButton(onClick = onStartDemo) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Run Built-in AVRCP Demo")
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun PermissionBannerCard(
    permissions: PermissionSnapshot,
    onOpenNotificationAccess: () -> Unit,
    onRequestPostNotifications: () -> Unit,
    onRequestBluetoothConnect: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f),
        ),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Setup Required",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            if (!permissions.hasNotificationAccess) {
                Text(
                    text = "Grant Notification Access so Bluerics can read Now Playing info from Spotify, YouTube Music, and other music apps.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!permissions.hasNotificationAccess) {
                    Button(
                        onClick = onOpenNotificationAccess,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Notification Access", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (!permissions.hasPostNotifications) {
                    OutlinedButton(
                        onClick = onRequestPostNotifications,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text("Notifications", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (!permissions.hasBluetoothConnect) {
                    OutlinedButton(
                        onClick = onRequestBluetoothConnect,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text("BT Name", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun MasterStatusCard(
    liveState: BluericsLiveState,
    settings: BluericsSettings,
    onToggleService: (Boolean) -> Unit,
    onToggleBluetoothOnly: (Boolean) -> Unit,
) {
    val btConnected = liveState.bluetoothState.isConnected
    val accentColor by animateColorAsState(
        targetValue = when {
            liveState.status == SyncStatus.BROADCASTING -> MaterialTheme.colorScheme.secondary
            btConnected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "statusAccent",
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when {
                        btConnected -> Icons.Rounded.BluetoothConnected
                        !settings.serviceEnabled -> Icons.Rounded.BluetoothDisabled
                        else -> Icons.Rounded.Bluetooth
                    },
                    contentDescription = null,
                    tint = accentColor,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (btConnected) {
                        liveState.bluetoothState.deviceName ?: "Bluetooth Connected"
                    } else if (!settings.bluetoothOnly) {
                        "Always-On Test Mode (No BT required)"
                    } else {
                        "No Bluetooth Audio Connected"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(liveState.status.label)
                        liveState.bluetoothState.transportType?.let { append(" • $it") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!btConnected) {
                FilterChip(
                    selected = !settings.bluetoothOnly,
                    onClick = { onToggleBluetoothOnly(!settings.bluetoothOnly) },
                    label = {
                        Text(
                            text = if (settings.bluetoothOnly) "BT Only" else "Always On",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Switch(
                checked = settings.serviceEnabled,
                onCheckedChange = onToggleService,
            )
        }
    }
}

@Composable
private fun CarHeadUnitPreviewCard(
    liveState: BluericsLiveState,
    albumArt: Bitmap?,
    onToggleSimPlayPause: () -> Unit,
    onStopSimulation: () -> Unit,
    onStartDemo: () -> Unit,
) {
    val payload: AvrcpBroadcastPayload = liveState.avrcpPayload
    val track = liveState.track
    val progress = if (liveState.durationMs > 0L) {
        (liveState.positionMs.toFloat() / liveState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val gradient = Brush.linearGradient(
        colors = listOf(Color(0xFF0E1B3A), Color(0xFF152955), Color(0xFF0D172E))
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .border(
                width = 1.dp,
                color = if (payload.isBroadcasting) Color(0xFF34D399).copy(alpha = 0.5f)
                else Color(0xFF334155).copy(alpha = 0.6f),
                shape = RoundedCornerShape(22.dp),
            ),
        color = Color.Transparent,
    ) {
        Column(
            modifier = Modifier
                .background(gradient)
                .padding(16.dp),
        ) {
            // Top bar: Car AVRCP label + live indicator + source app pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.DirectionsCar,
                        contentDescription = null,
                        tint = Color(0xFF93C5FD),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "CAR AVRCP DISPLAY",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF93C5FD),
                        letterSpacing = 1.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (track != null && track.appName.isNotBlank()) {
                        Surface(
                            color = Color.White.copy(alpha = 0.1f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = track.appName,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFE2E8F0),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Surface(
                        color = if (payload.isBroadcasting) Color(0xFF059669).copy(alpha = 0.25f)
                        else Color.White.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = if (payload.isBroadcasting) "LIVE #${payload.updateCount}" else "STANDBY",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (payload.isBroadcasting) Color(0xFF6EE7B7) else Color(0xFF94A3B8),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                // Album art or Bluetooth music badge
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    val bitmap = remember(albumArt) { albumArt?.asImageBitmap() }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "Album art",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = Color(0xFF60A5FA),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    // AVRCP TITLE (Live Lyric Line!)
                    Text(
                        text = when {
                            payload.isBroadcasting && payload.title.isNotBlank() -> payload.title
                            track != null -> track.title
                            else -> "Waiting for music…"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    // AVRCP ARTIST
                    Text(
                        text = when {
                            payload.isBroadcasting && payload.artist.isNotBlank() -> payload.artist
                            track != null -> track.artist.ifBlank { "Unknown Artist" }
                            else -> "Start Spotify, YouTube Music, or Demo"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFBFDBFE),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // AVRCP ALBUM
                    val albumLine = if (payload.isBroadcasting) payload.album else track?.album.orEmpty()
                    if (albumLine.isNotBlank()) {
                        Text(
                            text = albumLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (liveState.isSimulated) {
                    Row {
                        FilledTonalIconButton(
                            onClick = onToggleSimPlayPause,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (liveState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = "Toggle simulator",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        FilledTonalIconButton(
                            onClick = onStopSimulation,
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop simulator",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (track != null) {
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = Color(0xFF60A5FA),
                    trackColor = Color.White.copy(alpha = 0.14f),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatMs(liveState.positionMs),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF94A3B8),
                    )
                    Text(
                        text = if (liveState.durationMs > 0L) formatMs(liveState.durationMs) else "--:--",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFF94A3B8),
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    AssistChip(
                        onClick = onStartDemo,
                        label = { Text("Quick AVRCP Test", color = Color(0xFFDBEAFE)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProviderAndOffsetRow(
    liveState: BluericsLiveState,
    onSwitchProvider: (LyricsProviderId) -> Unit,
    onNudgeOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onOpenAttribution: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Provider switch pills + attribution link
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LyricsProviderId.entries.forEach { provider ->
                    val selected = liveState.lyrics?.provider == provider
                    FilterChip(
                        selected = selected,
                        onClick = { onSwitchProvider(provider) },
                        label = { Text(provider.shortLabel, style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = if (selected) {
                            { Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(14.dp)) }
                        } else null,
                    )
                }
            }

            liveState.lyrics?.let { doc ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenAttribution(doc.sourceUrl) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "via ${doc.provider.displayName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Open provider",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }

        // Bluetooth latency sync offset bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Sync Offset",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OffsetChip("-500") { onNudgeOffset(-500L) }
                    OffsetChip("-100") { onNudgeOffset(-100L) }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onResetOffset() },
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        val sign = if (liveState.activeOffsetMs > 0) "+" else ""
                        Text(
                            text = "${sign}${liveState.activeOffsetMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                    OffsetChip("+100") { onNudgeOffset(+100L) }
                    OffsetChip("+500") { onNudgeOffset(+500L) }
                }
            }
        }
    }
}

@Composable
private fun OffsetChip(label: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun LyricLineRow(
    line: LyricLine,
    isActive: Boolean,
    isSynced: Boolean,
    effectivePositionMs: Long,
    onClick: () -> Unit,
) {
    val bgColor by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            Color.Transparent
        },
        label = "lyricRowBg",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .clickable(enabled = isSynced, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (isSynced) {
                Text(
                    text = formatMs(line.startMs),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (isActive) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier
                        .width(46.dp)
                        .padding(top = 3.dp),
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                if (isActive && line.words.isNotEmpty()) {
                    // Word-by-word karaoke highlight when lrc.red ELRC/TTML or KuGou KRC word timings exist
                    val highlightColor = MaterialTheme.colorScheme.primary
                    val dimColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    val annotated = buildAnnotatedString {
                        for (word in line.words) {
                            val sung = effectivePositionMs >= word.startMs
                            withStyle(
                                SpanStyle(
                                    color = if (sung) highlightColor else dimColor,
                                    fontWeight = if (sung) FontWeight.Bold else FontWeight.Medium,
                                )
                            ) {
                                append(word.text)
                            }
                        }
                    }
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                } else {
                    Text(
                        text = line.text.ifBlank { "♪" },
                        style = if (isActive) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                        color = if (isActive) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (!line.translation.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = line.translation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    )
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%02d:%02d".format(min, sec)
}

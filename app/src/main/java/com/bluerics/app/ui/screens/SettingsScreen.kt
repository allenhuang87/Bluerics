package com.bluerics.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bluerics.app.model.AvrcpFormatMode
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.KnownMusicApps
import com.bluerics.app.model.LyricsProviderId
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: BluericsSettings,
    cachedCount: Int,
    onBluetoothOnlyChange: (Boolean) -> Unit,
    onFormatModeChange: (AvrcpFormatMode) -> Unit,
    onCycleMediaIdChange: (Boolean) -> Unit,
    onSilentAudioPulseChange: (Boolean) -> Unit,
    onLegacyBroadcastChange: (Boolean) -> Unit,
    onShowTranslationChange: (Boolean) -> Unit,
    onMaxLineLengthChange: (Int) -> Unit,
    onGlobalOffsetChange: (Long) -> Unit,
    onToggleProvider: (LyricsProviderId) -> Unit,
    onMoveProvider: (LyricsProviderId, Int) -> Unit,
    onClearCache: () -> Unit,
    onMonitorAllAppsChange: (Boolean) -> Unit,
    onToggleAllowedPackage: (String) -> Unit,
) {
    val context = LocalContext.current
    val installedSet = remember {
        val pm = context.packageManager
        KnownMusicApps.presets.mapNotNull { preset ->
            val installed = runCatching { pm.getPackageInfo(preset.packageName, 0) }.isSuccess
            if (installed) preset.packageName else null
        }.toSet()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
        }

        // 1. Bluetooth AVRCP Engine
        item {
            SettingsSectionCard(title = "Bluetooth AVRCP Engine") {
                ToggleRow(
                    title = "Bluetooth Audio Only",
                    subtitle = "Only activate proxy AVRCP lyrics when a Bluetooth A2DP / LE Audio car stereo or headset is connected",
                    checked = settings.bluetoothOnly,
                    onCheckedChange = onBluetoothOnlyChange,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                ToggleRow(
                    title = "Cycle Media ID per Lyric Line",
                    subtitle = "Changes METADATA_KEY_MEDIA_ID on each line so strict car head units immediately trigger AVRCP GetElementAttributes",
                    checked = settings.cycleMediaId,
                    onCheckedChange = onCycleMediaIdChange,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                ToggleRow(
                    title = "Silent Audio Priority Hold",
                    subtitle = "Holds a silent media AudioTrack (without stealing audio focus) so Android 12–15 Media Player & Bluetooth AVRCP stay locked onto Bluerics while Spotify plays",
                    checked = settings.silentAudioPulse,
                    onCheckedChange = onSilentAudioPulseChange,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                ToggleRow(
                    title = "Legacy metachanged Broadcast",
                    subtitle = "Also emit com.android.music.metachanged intents for older aftermarket head units and smartwatches",
                    checked = settings.sendLegacyBroadcast,
                    onCheckedChange = onLegacyBroadcastChange,
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                ToggleRow(
                    title = "Append Translation in Brackets",
                    subtitle = "When KuGou KRC or bilingual LRC provides a translation, show it alongside the lyric line",
                    checked = settings.showTranslationInBracket,
                    onCheckedChange = onShowTranslationChange,
                )
            }
        }

        // 2. Car Display Format Mode
        item {
            SettingsSectionCard(title = "AVRCP Metadata Layout") {
                AvrcpFormatMode.entries.forEachIndexed { idx, mode ->
                    if (idx > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onFormatModeChange(mode) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.avrcpFormatMode == mode,
                            onClick = { onFormatModeChange(mode) },
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = mode.previewDescription,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // 3. Timing & Line Length Tuning
        item {
            SettingsSectionCard(title = "Bluetooth Timing & Display Width") {
                val offsetSign = if (settings.globalOffsetMs > 0) "+" else ""
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Global Bluetooth Audio Delay", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "${offsetSign}${settings.globalOffsetMs} ms",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "Shift lyrics earlier (+) or later (-) to match your car stereo's Bluetooth A2DP latency.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = settings.globalOffsetMs.toFloat(),
                    onValueChange = { raw ->
                        val snapped = (raw / 50f).roundToInt() * 50L
                        onGlobalOffsetChange(snapped)
                    },
                    valueRange = -3000f..3000f,
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Max Lyric Length", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = if (settings.maxLineLength == 0) "Unlimited" else "${settings.maxLineLength} chars",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "Trim long lyric lines for compact single-line car stereo LCDs (0 = unlimited).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = settings.maxLineLength.toFloat(),
                    onValueChange = { raw ->
                        val snapped = (raw / 4f).roundToInt() * 4
                        onMaxLineLengthChange(if (snapped < 16) 0 else snapped)
                    },
                    valueRange = 0f..80f,
                )
            }
        }

        // 4. Lyrics Providers Priority & Attribution
        item {
            SettingsSectionCard(title = "Lyrics Providers & Priority") {
                Text(
                    text = "Bluerics queries enabled providers from top to bottom until synced lyrics are found.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))

                settings.providerOrder.forEachIndexed { index, provider ->
                    if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${index + 1}. ${provider.displayName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = "Open ${provider.displayName}",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clickable {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(provider.attributionUrl))
                                                )
                                            }
                                        },
                                )
                            }
                            Text(
                                text = provider.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        IconButton(
                            onClick = { onMoveProvider(provider, -1) },
                            enabled = index > 0,
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { onMoveProvider(provider, +1) },
                            enabled = index < settings.providerOrder.lastIndex,
                        ) {
                            Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(18.dp))
                        }
                        Switch(
                            checked = provider in settings.enabledProviders,
                            onCheckedChange = { onToggleProvider(provider) },
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text("Offline Lyrics Cache", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "$cachedCount cached tracks stored locally",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = onClearCache) {
                        Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }
        }

        // 5. Supported Music Apps
        item {
            SettingsSectionCard(title = "Monitored Music Apps") {
                ToggleRow(
                    title = "Monitor All Music & Media Apps",
                    subtitle = "Automatically supports Spotify, YouTube Music, Apple Music, Tidal, Poweramp, and any other Android MediaSession player",
                    checked = settings.monitorAllMusicApps,
                    onCheckedChange = onMonitorAllAppsChange,
                )

                if (!settings.monitorAllMusicApps) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    KnownMusicApps.presets.forEach { preset ->
                        val isInstalled = preset.packageName in installedSet
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleAllowedPackage(preset.packageName) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = preset.packageName in settings.allowedPackages,
                                onCheckedChange = { onToggleAllowedPackage(preset.packageName) },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = preset.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (isInstalled) {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(6.dp),
                                ) {
                                    Text(
                                        text = "Installed",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

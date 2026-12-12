package com.bluerics.app.ui.screens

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.bluerics.app.model.AvrcpFormatMode
import com.bluerics.app.model.BluericsSettings
import com.bluerics.app.model.LyricsProviderId
import com.bluerics.app.source.SmbSourceConfig
import com.bluerics.app.source.SmbTestResult
import kotlin.math.roundToInt

/**
 * Settings: SMB sources, car display layout, timing and lyrics providers.
 * [onSaveSource] is called with the filled form; an empty password keeps the stored one.
 */
@Composable
fun SettingsScreen(
    settings: BluericsSettings,
    sources: List<SmbSourceConfig>,
    testResult: SmbTestResult?,
    cachedCount: Int,
    onSaveSource: (SmbSourceConfig) -> Unit,
    onDeleteSource: (String) -> Unit,
    onTestSource: (SmbSourceConfig) -> Unit,
    onClearTestResult: () -> Unit,
    onOpenSource: (String) -> Unit,
    onBluetoothOnlyChange: (Boolean) -> Unit,
    onFormatModeChange: (AvrcpFormatMode) -> Unit,
    onCycleMediaIdChange: (Boolean) -> Unit,
    onShowTranslationChange: (Boolean) -> Unit,
    onMaxLineLengthChange: (Int) -> Unit,
    onGlobalOffsetChange: (Long) -> Unit,
    onToggleProvider: (LyricsProviderId) -> Unit,
    onMoveProvider: (LyricsProviderId, Int) -> Unit,
    onClearCache: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }

        item {
            SectionCard("Music sources (SMB)") {
                sources.forEach { source ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenSource(source.id) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Dns, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(source.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(source.displayAddress, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { editing = source.id }) { Icon(Icons.Rounded.Edit, "Edit source") }
                        IconButton(onClick = { onDeleteSource(source.id) }) { Icon(Icons.Rounded.DeleteOutline, "Delete source") }
                    }
                }
                if (sources.isEmpty()) {
                    Text(
                        "Add your NAS or computer share to browse its music.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { editing = SmbSourceConfig.newId() }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add SMB source")
                }
            }
        }

        editing?.let { id ->
            item {
                val existing = sources.firstOrNull { it.id == id }
                SourceForm(
                    initial = existing ?: SmbSourceConfig(
                        id = id,
                        name = "",
                        host = "",
                        share = "",
                        directory = "",
                        username = "",
                    ),
                    testResult = testResult,
                    onTest = { config ->
                        onClearTestResult()
                        onTestSource(config)
                    },
                    onSave = { config ->
                        onSaveSource(config)
                        editing = null
                    },
                    onCancel = { editing = null },
                )
            }
        }

        item {
            SectionCard("Car display") {
                ToggleRow(
                    title = "Only when Bluetooth is connected",
                    subtitle = "Send lyric lines to the car only while a Bluetooth audio device is connected",
                    checked = settings.bluetoothOnly,
                    onCheckedChange = onBluetoothOnlyChange,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                ToggleRow(
                    title = "Change track ID on every line",
                    subtitle = "Makes strict head units re-read the text immediately instead of waiting for the next song",
                    checked = settings.cycleMediaId,
                    onCheckedChange = onCycleMediaIdChange,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                translationRow(settings, onShowTranslationChange)
            }
        }

        item {
            SectionCard("Car text layout") {
                AvrcpFormatMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onFormatModeChange(mode) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = settings.avrcpFormatMode == mode, onClick = { onFormatModeChange(mode) })
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(mode.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(mode.previewDescription, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        item {
            SectionCard("Timing and line length") {
                val sign = if (settings.globalOffsetMs > 0) "+" else ""
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Global Bluetooth delay", style = MaterialTheme.typography.bodyMedium)
                    Text("$sign${settings.globalOffsetMs} ms", fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = settings.globalOffsetMs.toFloat(),
                    onValueChange = { raw -> onGlobalOffsetChange((raw / 50f).roundToInt() * 50L) },
                    valueRange = -3000f..3000f,
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Max lyric length", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (settings.maxLineLength == 0) "Unlimited" else "${settings.maxLineLength} chars",
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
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

        item {
            SectionCard("Lyrics sources") {
                Text(
                    "Providers are tried from top to bottom until synced lyrics are found.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                settings.providerOrder.forEachIndexed { index, provider ->
                    if (index > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${index + 1}. ${provider.displayName}", fontWeight = FontWeight.SemiBold)
                            Text(provider.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onMoveProvider(provider, -1) }, enabled = index > 0) {
                            Icon(Icons.Rounded.ArrowUpward, "Move up", Modifier.size(18.dp))
                        }
                        IconButton(onClick = { onMoveProvider(provider, +1) }, enabled = index < settings.providerOrder.lastIndex) {
                            Icon(Icons.Rounded.ArrowDownward, "Move down", Modifier.size(18.dp))
                        }
                        Switch(checked = provider in settings.enabledProviders, onCheckedChange = { onToggleProvider(provider) })
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 10.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("Offline lyrics cache")
                        Text("$cachedCount tracks cached", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = onClearCache) { Text("Clear") }
                }
            }
        }
    }
}

@Composable
private fun translationRow(settings: BluericsSettings, onChange: (Boolean) -> Unit) {
    ToggleRow(
        title = "Show translation in brackets",
        subtitle = "When a provider has a translation, show it after the lyric line",
        checked = settings.showTranslationInBracket,
        onCheckedChange = onChange,
    )
}

@Composable
private fun SourceForm(
    initial: SmbSourceConfig,
    testResult: SmbTestResult?,
    onTest: (SmbSourceConfig) -> Unit,
    onSave: (SmbSourceConfig) -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    var host by remember { mutableStateOf(initial.host) }
    var share by remember { mutableStateOf(initial.share) }
    var directory by remember { mutableStateOf(initial.directory) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf("") }
    var anonymous by remember { mutableStateOf(initial.anonymous) }

    fun build() = initial.copy(
        name = name.trim(),
        host = host.trim(),
        share = share.trim().trim('/'),
        directory = directory.trim().ifBlank { "/" },
        username = username.trim(),
        password = password,
        anonymous = anonymous,
    )

    SectionCard(if (initial.name.isBlank()) "Add SMB source" else "Edit SMB source") {
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = host,
            onValueChange = { host = it },
            label = { Text("Server address, e.g. 192.168.3.122") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = share, onValueChange = { share = it }, label = { Text("Share name, e.g. Music") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = directory,
            onValueChange = { directory = it },
            label = { Text("Folder inside the share, e.g. / or /华语") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = !anonymous,
            )
            Spacer(Modifier.width(8.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = anonymous, onCheckedChange = { anonymous = it })
                    Text("Anonymous", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "No username or password required",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(if (initial.name.isBlank()) "Password" else "Password (leave empty to keep)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = !anonymous,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )

        testResult?.let { result ->
            Spacer(Modifier.height(8.dp))
            val (color, text) = when (result) {
                is SmbTestResult.Success -> MaterialTheme.colorScheme.primary to "Connection OK"
                is SmbTestResult.Failure -> MaterialTheme.colorScheme.error to result.reason
            }
            Text(text, color = color, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { onTest(build()) },
                enabled = host.isNotBlank() && share.isNotBlank(),
            ) { Text("Test connection") }
            Button(
                onClick = { onSave(build()) },
                enabled = host.isNotBlank() && share.isNotBlank() && (anonymous || username.isNotBlank()),
            ) { Text("Save") }
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Tick Anonymous for a passwordless share such as 192.168.3.122. Passwords are stored encrypted on this phone.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

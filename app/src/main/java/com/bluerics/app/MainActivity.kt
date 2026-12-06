package com.bluerics.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bluerics.app.media.BluericsNotificationListenerService
import com.bluerics.app.ui.BluericsViewModel
import com.bluerics.app.ui.screens.NowPlayingScreen
import com.bluerics.app.ui.screens.SearchSimulatorScreen
import com.bluerics.app.ui.screens.SettingsScreen
import com.bluerics.app.ui.theme.BluericsTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BluericsTheme {
                BluericsAppRoot()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BluericsAppRoot(
    vm: BluericsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val liveState by vm.liveState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val albumArt by vm.albumArt.collectAsStateWithLifecycle()
    val permissions by vm.permissions.collectAsStateWithLifecycle()
    val searchState by vm.searchState.collectAsStateWithLifecycle()
    val cachedCount by vm.cachedCount.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { vm.refreshPermissionsAndState() },
    )

    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { vm.refreshPermissionsAndState() },
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.refreshPermissionsAndState()
                vm.refreshCacheCount()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Bluerics",
                        fontWeight = FontWeight.ExtraBold,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.BluetoothAudio, contentDescription = null) },
                    label = { Text("Now Playing") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    label = { Text("Search & Test") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = {
                        selectedTab = 2
                        vm.refreshCacheCount()
                    },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    label = { Text("Settings") },
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (selectedTab) {
                0 -> NowPlayingScreen(
                    liveState = liveState,
                    settings = settings,
                    albumArt = albumArt,
                    permissions = permissions,
                    onOpenNotificationAccess = {
                        runCatching {
                            context.startActivity(
                                BluericsNotificationListenerService.openNotificationAccessSettingsIntent()
                            )
                        }
                    },
                    onRequestPostNotifications = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onRequestBluetoothConnect = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        }
                    },
                    onToggleService = vm::setServiceEnabled,
                    onToggleBluetoothOnly = vm::setBluetoothOnly,
                    onSwitchProvider = vm::refetchWithProvider,
                    onNudgeOffset = vm::nudgeTrackOffset,
                    onResetOffset = vm::resetTrackOffset,
                    onSeekTo = vm::seekTo,
                    onToggleSimPlayPause = vm::toggleSimulationPlayPause,
                    onStopSimulation = vm::stopSimulation,
                    onStartDemo = { vm.startBuiltInDemo(onStarted = {}) },
                )

                1 -> SearchSimulatorScreen(
                    searchState = searchState,
                    onQueryChange = vm::updateSearchQuery,
                    onToggleProvider = vm::toggleSearchProvider,
                    onSearch = vm::executeSearch,
                    onSimulateCandidate = { cand ->
                        vm.simulateCandidate(cand) { selectedTab = 0 }
                    },
                    onStartBuiltInDemo = {
                        vm.startBuiltInDemo { selectedTab = 0 }
                    },
                )

                2 -> SettingsScreen(
                    settings = settings,
                    cachedCount = cachedCount,
                    onBluetoothOnlyChange = vm::setBluetoothOnly,
                    onFormatModeChange = vm::setAvrcpFormatMode,
                    onCycleMediaIdChange = vm::setCycleMediaId,
                    onSilentAudioPulseChange = vm::setSilentAudioPulse,
                    onLegacyBroadcastChange = vm::setSendLegacyBroadcast,
                    onShowTranslationChange = vm::setShowTranslationInBracket,
                    onMaxLineLengthChange = vm::setMaxLineLength,
                    onGlobalOffsetChange = vm::setGlobalOffsetMs,
                    onToggleProvider = vm::toggleProviderEnabled,
                    onMoveProvider = vm::moveProvider,
                    onClearCache = vm::clearLyricsCache,
                    onMonitorAllAppsChange = vm::setMonitorAllMusicApps,
                    onToggleAllowedPackage = vm::toggleAllowedPackage,
                )
            }
        }
    }
}

package com.bluerics.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bluerics.app.ui.BluericsViewModel
import com.bluerics.app.ui.screens.FolderScreen
import com.bluerics.app.ui.screens.LyricsSearchScreen
import com.bluerics.app.ui.screens.NowPlayingScreen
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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun BluericsAppRoot(
    vm: BluericsViewModel = viewModel(),
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val lyrics by vm.lyrics.collectAsStateWithLifecycle()
    val playback by vm.playback.collectAsStateWithLifecycle()
    val browser by vm.browser.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val testResult by vm.testResult.collectAsStateWithLifecycle()
    val cacheCount by vm.cacheCount.collectAsStateWithLifecycle()
    val searchState by vm.searchState.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val bluetooth by vm.bluetooth.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { vm.refreshBluetooth() },
    )
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            vm.refreshBluetooth()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Lan Lyrics", fontWeight = FontWeight.ExtraBold) },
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
                    icon = { Icon(Icons.Rounded.Folder, contentDescription = null) },
                    label = { Text("Folders") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.MusicNote, contentDescription = null) },
                    label = { Text("Now playing") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    label = { Text("Lyrics") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    label = { Text("Settings") },
                )
            }
        },
    ) { innerPadding ->
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (selectedTab) {
                0 -> FolderScreen(
                    state = browser,
                    onOpenFolder = vm::openFolder,
                    onGoUp = vm::goUp,
                    onPlay = vm::playFile,
                    onPlayAll = vm::playAll,
                    onRefresh = vm::refresh,
                    onFilterChange = vm::setFilter,
                    onAddSource = { selectedTab = 3 },
                )

                1 -> NowPlayingScreen(
                    lyrics = lyrics,
                    playback = playback,
                    bluetoothConnected = bluetooth.isConnected,
                    bluetoothName = bluetooth.deviceName,
                    onPlayPause = vm::playPause,
                    onNext = vm::next,
                    onPrevious = vm::previous,
                    onSeekTo = vm::seekTo,
                    onNudgeOffset = vm::nudgeOffset,
                    onResetOffset = vm::resetOffset,
                    onRetryProvider = vm::retryLyricsWith,
                )

                2 -> LyricsSearchScreen(
                    state = searchState,
                    onQueryChange = vm::updateSearchQuery,
                    onToggleProvider = vm::toggleSearchProvider,
                    onSearch = vm::executeSearch,
                    onApply = vm::applyCandidate,
                )

                3 -> SettingsScreen(
                    settings = settings,
                    sources = sources,
                    testResult = testResult,
                    cachedCount = cacheCount,
                    onSaveSource = vm::saveSource,
                    onDeleteSource = vm::deleteSource,
                    onTestSource = vm::testSource,
                    onClearTestResult = vm::clearTestResult,
                    onOpenSource = vm::openSource,
                    onBluetoothOnlyChange = vm::setBluetoothOnly,
                    onFormatModeChange = vm::setAvrcpFormatMode,
                    onCycleMediaIdChange = vm::setCycleMediaId,
                    onShowTranslationChange = vm::setShowTranslation,
                    onMaxLineLengthChange = vm::setMaxLineLength,
                    onGlobalOffsetChange = vm::setGlobalOffsetMs,
                    onToggleProvider = vm::toggleProviderEnabled,
                    onMoveProvider = vm::moveProvider,
                    onClearCache = vm::clearLyricsCache,
                )
            }
        }
    }
}

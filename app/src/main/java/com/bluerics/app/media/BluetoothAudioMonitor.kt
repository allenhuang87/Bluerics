package com.bluerics.app.media

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.bluerics.app.model.BluetoothAudioState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors Bluetooth A2DP and LE Audio output devices using [AudioManager.registerAudioDeviceCallback],
 * with a secondary [BluetoothManager] A2DP / LE Audio profile state check for OEMs such as Samsung
 * One UI (Separate App Sound / Dual Audio).
 */
class BluetoothAudioMonitor(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(BluetoothAudioState())
    val state: StateFlow<BluetoothAudioState> = _state.asStateFlow()

    private var started = false

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            refresh()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            refresh()
        }
    }

    fun start() {
        if (started) {
            refresh()
            return
        }
        started = true
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        refresh()
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { audioManager.unregisterAudioDeviceCallback(audioDeviceCallback) }
    }

    fun refresh() {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btDevice = outputs.firstOrNull { isBluetoothMusicSink(it) }

        if (btDevice != null) {
            val productName = btDevice.productName?.toString()?.trim().orEmpty()
                .takeIf { it.isNotBlank() && !it.equals(Build.MODEL, ignoreCase = true) }
                ?: queryConnectedProfileName().first
                ?: "Bluetooth Audio Device"

            val transportLabel = when {
                btDevice.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    btDevice.type == AudioDeviceInfo.TYPE_BLE_HEADSET -> "LE Audio Headset"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    btDevice.type == AudioDeviceInfo.TYPE_BLE_SPEAKER -> "LE Audio Speaker"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    btDevice.type == AudioDeviceInfo.TYPE_BLE_BROADCAST -> "Auracast"
                else -> "Bluetooth Audio"
            }

            _state.value = BluetoothAudioState(
                isConnected = true,
                deviceName = productName,
                transportType = transportLabel,
            )
            return
        }

        // Secondary fallback via BluetoothAdapter A2DP / LE_AUDIO connection state
        val (profileDeviceName, profileTransport) = queryConnectedProfileName()
        if (profileTransport != null) {
            _state.value = BluetoothAudioState(
                isConnected = true,
                deviceName = profileDeviceName ?: "Bluetooth Audio Device",
                transportType = profileTransport,
            )
            return
        }

        _state.value = BluetoothAudioState(isConnected = false)
    }

    private fun isBluetoothMusicSink(info: AudioDeviceInfo): Boolean {
        if (info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (info.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                info.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
            ) return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (info.type == AudioDeviceInfo.TYPE_BLE_BROADCAST) return true
        }
        return false
    }

    /**
     * Returns (deviceName, transportLabel) if A2DP or LE Audio profile is connected.
     */
    @SuppressLint("MissingPermission")
    private fun queryConnectedProfileName(): Pair<String?, String?> {
        if (!hasBluetoothPermission()) return null to null
        return try {
            val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = btManager?.adapter ?: return null to null
            if (!adapter.isEnabled) return null to null

            val a2dpConnected =
                adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
            val leConnected = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                adapter.getProfileConnectionState(BluetoothProfile.LE_AUDIO) == BluetoothProfile.STATE_CONNECTED

            if (!a2dpConnected && !leConnected) return null to null

            val transport = if (leConnected) "Bluetooth LE Audio" else "Bluetooth A2DP"
            val name = adapter.bondedDevices?.firstOrNull { !it.name.isNullOrBlank() }?.name
            name to transport
        } catch (_: Exception) {
            null to null
        }
    }

    fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
}

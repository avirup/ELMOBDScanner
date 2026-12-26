package com.avirup.elmobd.scanner

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class PairedAdapter(val name: String, val address: String, internal val device: BluetoothDevice)

// What the phone must provide before any connection can be tried.
sealed interface BluetoothState {
    data object Missing : BluetoothState
    data object NeedsPermission : BluetoothState
    data object Off : BluetoothState
    data class Ready(val paired: List<PairedAdapter>) : BluetoothState
}

class BluetoothEnvironment(private val context: Context) {
    private val current = MutableStateFlow<BluetoothState>(BluetoothState.Off)
    val state: StateFlow<BluetoothState> = current

    // Call when the screen returns, the radio changes or the permission is answered.
    fun refresh() { current.value = read() }

    @SuppressLint("MissingPermission")
    private fun read(): BluetoothState {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return BluetoothState.Missing
        if (Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            return BluetoothState.NeedsPermission
        return try {
            if (!adapter.isEnabled) BluetoothState.Off
            else BluetoothState.Ready(adapter.bondedDevices.orEmpty()
                .map { PairedAdapter(it.name ?: "Unnamed", it.address, it) }.sortedBy { it.name.lowercase() })
        } catch (_: SecurityException) {
            BluetoothState.NeedsPermission
        }
    }
}

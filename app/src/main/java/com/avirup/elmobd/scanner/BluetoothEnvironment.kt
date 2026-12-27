package com.avirup.elmobd.scanner

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Not a data class. Printing one would reveal the Bluetooth address.
class PairedAdapter(val name: String?, val address: String, internal val device: BluetoothDevice)

// What the phone must provide before any connection can be tried.
sealed interface BluetoothState {
    // Not read yet. Never shown as off.
    data object Unknown : BluetoothState
    data object Missing : BluetoothState
    data object NeedsPermission : BluetoothState
    data object Off : BluetoothState
    data class Ready(val paired: List<PairedAdapter>) : BluetoothState
}

class BluetoothEnvironment(private val context: Context) {
    private val current = MutableStateFlow<BluetoothState>(BluetoothState.Unknown)
    val state: StateFlow<BluetoothState> = current

    // Never unregistered. It lives as long as the app, so it also works without a screen.
    private val radio = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    init {
        context.registerReceiver(radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        })
    }

    // Also call when a screen or service starts, and when the permission is answered.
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
                // Low Energy devices have no serial port. An unknown type stays, because it may have one.
                .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
                .map { PairedAdapter(it.name?.takeIf(String::isNotBlank), it.address, it) }
                // Cheap adapters often share a name, so the address keeps their order steady.
                .sortedWith(compareBy({ it.name == null }, { it.name?.lowercase() }, { it.address })))
        } catch (_: SecurityException) {
            BluetoothState.NeedsPermission
        }
    }
}

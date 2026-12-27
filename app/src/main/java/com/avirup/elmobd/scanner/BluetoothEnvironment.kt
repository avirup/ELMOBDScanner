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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

// Compared by content, so reading the same list again does not redraw the screen.
data class PairedAdapter(val name: String?, val address: String, internal val device: BluetoothDevice) {
    // Printing one must never reveal the Bluetooth address.
    override fun toString() = "PairedAdapter"
}

// What the phone must provide before any connection can be tried.
sealed interface BluetoothState {
    // Not read yet, or Android refused although the app has permission. Never shown as off.
    data object Unknown : BluetoothState
    data object Missing : BluetoothState
    data object NeedsPermission : BluetoothState
    data object Off : BluetoothState
    data class Ready(val paired: List<PairedAdapter>) : BluetoothState
}

class BluetoothEnvironment(private val context: Context) {
    private val current = MutableStateFlow<BluetoothState>(BluetoothState.Unknown)
    val state: StateFlow<BluetoothState> = current

    // Holds at most one waiting request, because one new read answers all of them.
    private val requests = Channel<Unit>(Channel.CONFLATED)

    // Never unregistered. It lives as long as the app, so it also works without a screen.
    private val radio = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    init {
        context.registerReceiver(radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        })
        // Android's Bluetooth calls can block. One reader also means an old result never replaces a newer one.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            for (request in requests) {
                current.value = try {
                    read()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeException) {
                    // A failed system call must not disable future refreshes.
                    BluetoothState.Unknown
                }
            }
        }
    }

    // Also call when a screen or service starts, and when the permission is answered.
    // Returns at once. The result arrives in state.
    fun refresh() { requests.trySend(Unit) }

    private fun allowed() = Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun read(): BluetoothState {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return BluetoothState.Missing
        if (!allowed()) return BluetoothState.NeedsPermission
        return try {
            if (!adapter.isEnabled) BluetoothState.Off
            else BluetoothState.Ready(adapter.bondedDevices.orEmpty()
                // Low Energy devices have no serial port. An unknown type stays, because it may have one.
                .filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }
                .map { PairedAdapter(it.name?.takeIf(String::isNotBlank), it.address, it) }
                // Cheap adapters often share a name, so the address keeps their order steady.
                .sortedWith(compareBy({ it.name == null }, { it.name?.lowercase() }, { it.address })))
        } catch (_: SecurityException) {
            // Asking for a permission the app already has would mislead the user.
            if (allowed()) BluetoothState.Unknown else BluetoothState.NeedsPermission
        }
    }
}

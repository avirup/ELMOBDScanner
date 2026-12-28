package com.avirup.elmobd.scanner

import android.content.SharedPreferences
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.established
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// The name is kept for when Bluetooth is off and the phone cannot tell it.
data class ChosenAdapter(val address: String, val name: String?) {
    override fun toString() = "ChosenAdapter"
}

// Which adapter is used, and what leaving the app does to the connection (R11). Only for the main thread.
class PhoneConnection(private val settings: SharedPreferences, private val scanner: ScannerRepository, private val log: ConnectionLog) {
    private val current = MutableStateFlow(settings.getString("address", null)?.let { ChosenAdapter(it, settings.getString("name", null)) })
    val chosen: StateFlow<ChosenAdapter?> = current.asStateFlow()
    private var used: PairedAdapter? = null
    private var returning = false

    fun choose(adapter: PairedAdapter) {
        if (adapter.address != current.value?.address) disconnect()
        current.value = ChosenAdapter(adapter.address, adapter.name)
        settings.edit().putString("address", adapter.address).putString("name", adapter.name).apply()
    }

    fun connect(adapter: PairedAdapter) {
        used = adapter
        log.clear()
        scanner.connect({ BluetoothTransport(adapter) }, adapter.address, adapter.name)
    }

    fun disconnect() {
        returning = false
        if (used == null) return
        used = null
        scanner.disconnect()
    }

    // The driver left the app, perhaps to turn Bluetooth on again. Not for a rotation or a theme change.
    fun leave() {
        val adapter = used?.takeIf { scanner.connection.value.established }
        disconnect()
        used = adapter
        returning = adapter != null
    }

    // Opening the app fresh never connects by itself.
    fun back() {
        if (returning) used?.let(::connect)
        returning = false
    }
}

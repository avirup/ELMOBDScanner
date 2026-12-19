package com.avirup.elmobdscanner

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

data class PairedAdapter(val label: String, val device: BluetoothDevice)

// The main thread owns the session. Closing the socket cancels blocking RFCOMM I/O.
class AdapterLink(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var deadline: Runnable? = null
    private val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private var socket: BluetoothSocket? = null
    var devices by mutableStateOf(emptyList<PairedAdapter>())
        private set
    var selected by mutableStateOf<PairedAdapter?>(null)
        private set
    var active by mutableStateOf(false)
        private set
    var needsAccess by mutableStateOf(false)
        private set
    var status by mutableStateOf("Disconnected")
        private set
    var reply by mutableStateOf("")
        private set

    fun refresh() {
        if (active) return
        devices = emptyList()
        needsAccess = Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (needsAccess) {
            status = "Allow Nearby devices to list paired adapters."
            return
        }
        try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            status = when {
                adapter == null -> "Bluetooth unavailable on this phone."
                !adapter.isEnabled -> "Turn on Bluetooth in Settings."
                else -> {
                    devices = adapter.bondedDevices.map {
                        PairedAdapter("${it.name ?: "Unnamed"} · ${it.address.takeLast(5)}", it)
                    }.sortedBy { it.label }
                    selected = devices.find { it.device == selected?.device }
                    if (devices.isEmpty()) "Pair the scanner in Bluetooth settings first."
                    else if (selected == null) "Choose the scanner paired with this phone."
                    else "Disconnected"
                }
            }
        } catch (_: SecurityException) {
            needsAccess = true
            status = "Check Nearby devices permission in App settings."
        }
    }

    fun select(adapter: PairedAdapter) {
        if (active) return
        selected = adapter
        reply = ""
        status = "Ready to connect"
    }

    fun connect() {
        val device = selected?.device ?: return
        if (active) return
        reply = ""
        val link = try {
            device.createRfcommSocketToServiceRecord(spp)
        } catch (_: SecurityException) {
            refresh()
            return
        } catch (_: IOException) {
            status = "Cannot open Bluetooth Classic. Check pairing and refresh."
            return
        }
        socket = link
        active = true
        status = "Connecting via Bluetooth Classic…"
        timeout(15_000, "Connection timed out. Check power and close other scanner apps.")
        thread(name = "ELM-SPP") {
            var failure = "SPP connection failed. Check pairing and close other scanner apps."
            try {
                link.connect()
                main.post {
                    if (socket === link) {
                        status = "Connected · Waiting for ATI…"
                        timeout(5_000, "Connected but no ATI prompt. Reconnect to retry.")
                    }
                }
                failure = "Bluetooth opened but ATI failed. Check the adapter."
                val input = link.inputStream.buffered()
                link.outputStream.apply {
                    write("ATI\r".toByteArray(Charsets.US_ASCII))
                    flush()
                }
                val response = StringBuilder()
                while (true) {
                    val byte = input.read()
                    if (byte < 0 || response.length >= 1024) throw IOException()
                    if (byte == '>'.code) break
                    response.append(byte.toChar())
                }
                val lines = response.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val identity = lines.filterNot { it.equals("ATI", ignoreCase = true) }
                main.post {
                    if (socket === link) {
                        cancelTimeout()
                        reply = lines.joinToString("\n") + "\n>"
                        status = if (identity.isEmpty() || identity.any {
                            it.uppercase() in setOf("?", "ERROR", "NO DATA", "STOPPED", "OK")
                        }) "Connected · Identity unavailable" else "Connected · ATI received"
                    }
                }
                failure = "Bluetooth connection lost."
                // No polling in 1B. Wait for the peer to close or the user to disconnect.
                while (input.read() != -1) Unit
            } catch (_: IOException) {
                // Use the current operation's message below.
            } catch (_: SecurityException) {
                failure = "Bluetooth access lost. Check Nearby devices permission."
            } finally {
                main.post { if (socket === link) disconnect(failure) }
            }
        }
    }

    private fun timeout(ms: Long, message: String) {
        cancelTimeout()
        deadline = Runnable { disconnect(message) }.also { main.postDelayed(it, ms) }
    }

    private fun cancelTimeout() {
        deadline?.let { main.removeCallbacks(it) }
        deadline = null
    }

    fun disconnect(message: String = "Disconnected") {
        cancelTimeout()
        val old = socket ?: return
        socket = null
        active = false
        status = message
        runCatching { old.close() }
    }
}

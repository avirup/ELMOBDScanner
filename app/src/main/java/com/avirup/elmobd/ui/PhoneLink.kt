package com.avirup.elmobd.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.scanner.BluetoothState
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

// The phone's side of a connection. "connect" is the one Connect of every page, and does nothing until the phone is ready.
internal class PhoneLink(val state: PhoneState, val name: String?, val connect: () -> Unit)

@Composable
internal fun phoneLink(app: ScannerApp): PhoneLink {
    val bluetooth by app.bluetooth.state.collectAsStateWithLifecycle()
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    val adapter = (bluetooth as? BluetoothState.Ready)?.paired?.find { it.address == chosen?.address }
    return PhoneLink(phoneState(bluetooth, adapter != null), adapter?.name ?: chosen?.name) { adapter?.let(app.connection::connect) }
}

@Composable
private fun phoneState(state: BluetoothState, adapterFound: Boolean): PhoneState {
    // Unknown is normal for a moment. When it stays, Android refused.
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        waited = false
        if (state == BluetoothState.Unknown) {
            delay(1.seconds)
            waited = true
        }
    }
    return when (state) {
        BluetoothState.Unknown -> if (waited) PhoneState.Refused else PhoneState.Checking
        BluetoothState.Missing -> PhoneState.NoBluetooth
        BluetoothState.NeedsPermission -> PhoneState.NeedsPermission
        BluetoothState.Off -> PhoneState.Off
        is BluetoothState.Ready -> if (adapterFound) PhoneState.Ready
            else if (state.paired.isEmpty()) PhoneState.NothingPaired else PhoneState.NothingChosen
    }
}

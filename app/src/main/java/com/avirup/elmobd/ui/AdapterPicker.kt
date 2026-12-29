package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.scanner.BluetoothState

@Composable
internal fun AdapterPicker(app: ScannerApp, pages: PhonePages, back: () -> Unit) {
    val bluetooth by app.bluetooth.state.collectAsStateWithLifecycle()
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    CardPage("Choose adapter", back, footer = {
        Action("Pair another device", Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 54.dp), secondary = true, onClick = pages.bluetooth)
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            val state = bluetooth
            if (state !is BluetoothState.Ready) Note("Home shows what Bluetooth still needs.", Modifier.padding(top = 6.dp))
            else {
                CardTitle("Paired devices", above = 6.dp)
                if (state.paired.isEmpty()) Note("None yet.", Modifier.padding(horizontal = 4.dp))
                else PlainCard {
                    state.paired.forEachIndexed { index, adapter ->
                        if (index > 0) CardDivider()
                        // Cheap adapters often share a name, so the end of the address tells them apart.
                        CardChoice(adapter.name ?: "Without a name", "Address ends in ${adapter.address.takeLast(5)}", adapter.address == chosen?.address) {
                            app.connection.choose(adapter)
                            back()
                        }
                    }
                }
            }
        }
    }
}

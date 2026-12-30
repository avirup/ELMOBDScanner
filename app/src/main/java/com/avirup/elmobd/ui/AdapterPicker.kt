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
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.scanner.BluetoothState
import com.avirup.elmobd.ui.design.Layout

@Composable
internal fun AdapterPicker(app: ScannerApp, pages: PhonePages, back: () -> Unit) {
    val bluetooth by app.bluetooth.state.collectAsStateWithLifecycle()
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    CardPage("Choose adapter", back, footer = {
        Action("Open Bluetooth settings", Modifier.fillMaxWidth().padding(vertical = Layout.gap).heightIn(min = Layout.action),
            secondary = true, icon = R.drawable.ic_bluetooth, onClick = pages.bluetooth)
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            val state = bluetooth
            if (state !is BluetoothState.Ready) Note("Home shows what Bluetooth still needs.", Modifier.padding(top = 6.dp))
            else {
                val adapters = state.paired.filter { likelyObd(it.name) }
                val counts = adapters.groupingBy { it.name?.trim()?.lowercase() }.eachCount()
                CardTitle("Paired OBD adapters", above = Layout.related)
                if (adapters.isEmpty()) Note("No likely OBD adapters found.")
                else PlainCard {
                    adapters.forEachIndexed { index, adapter ->
                        if (index > 0) CardDivider()
                        // Cheap adapters often share a name, so the end of the address tells them apart.
                        val name = adapter.name.orEmpty().trim()
                        val duplicate = counts[name.lowercase()] != 1
                        val note = if (duplicate) "Address ends in ${adapter.address.takeLast(5)}" else null
                        CardChoice(name, note, adapter.address == chosen?.address) {
                            app.connection.choose(adapter)
                            back()
                        }
                    }
                }
                Note("We use Bluetooth names to identify likely OBD adapters. Adapters with other names may be missing.",
                    Modifier.padding(vertical = Layout.inset))
            }
            Note("Android Bluetooth settings show all nearby devices. Pair your adapter there, then return here.")
        }
    }
}

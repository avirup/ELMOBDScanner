package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.scanner.BluetoothState
import com.avirup.elmobd.ui.design.Layout

internal fun adapterNameCounts(names: List<String>) =
    names.groupingBy { it }.eachCountTo(sortedMapOf<String, Int>(String.CASE_INSENSITIVE_ORDER))

@Composable
internal fun AdapterPicker(app: ScannerApp, pages: PhonePages, back: () -> Unit) {
    val bluetooth by app.bluetooth.state.collectAsStateWithLifecycle()
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    var all by rememberSaveable { mutableStateOf(false) }
    CardPage("Choose adapter", back, footer = {
        Action("Open Bluetooth settings", Modifier.fillMaxWidth().padding(vertical = Layout.gap).heightIn(min = Layout.action),
            secondary = true, icon = R.drawable.ic_bluetooth, onClick = pages.bluetooth)
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            val state = bluetooth
            if (state !is BluetoothState.Ready) Note("Home shows what Bluetooth still needs.", Modifier.padding(top = Layout.related))
            else {
                val adapters = state.paired.filter { listed(it.name, it.address == chosen?.address, all) }
                val names = adapters.map { it.name?.trim()?.takeIf(String::isNotEmpty) ?: "Without a name" }
                val counts = adapterNameCounts(names)
                CardTitle(if (all) "Paired devices" else "Paired OBD adapters", above = Layout.related)
                if (adapters.isEmpty()) Note(if (state.paired.isEmpty()) "Nothing is paired yet." else "No paired device has the name of an OBD adapter.")
                else PlainCard(Modifier.selectableGroup()) {
                    adapters.forEachIndexed { index, adapter ->
                        if (index > 0) CardDivider()
                        // Cheap adapters often share a name, so the end of the address tells them apart.
                        val shared = counts.getValue(names[index]) > 1
                        val note = if (shared || adapter.name.isNullOrBlank()) "Address ends in ${adapter.address.takeLast(5)}" else null
                        CardChoice(names[index], note, adapter.address == chosen?.address) {
                            app.connection.choose(adapter)
                            back()
                        }
                    }
                }
                if (adapters.size < state.paired.size) {
                    Note("The list uses Bluetooth names and may miss some adapters.", Modifier.padding(top = Layout.inset))
                    Action("Show all paired devices", Modifier.fillMaxWidth().padding(top = Layout.related).heightIn(min = Layout.action),
                        secondary = true) { all = true }
                }
                Spacer(Modifier.height(Layout.inset))
            }
            Note("Android Bluetooth settings show all nearby devices. Pair your adapter there, then return here.")
        }
    }
}

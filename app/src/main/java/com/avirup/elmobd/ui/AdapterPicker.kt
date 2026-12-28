package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.scanner.BluetoothState

@Composable
internal fun AdapterPicker(app: ScannerApp, pages: PhonePages, back: () -> Unit) {
    val bluetooth by app.bluetooth.state.collectAsStateWithLifecycle()
    val chosen by app.connection.chosen.collectAsStateWithLifecycle()
    Page("Choose adapter", back) {
        when (val state = bluetooth) {
            is BluetoothState.Ready -> {
                item { Section("Paired devices") }
                if (state.paired.isEmpty()) item { Note("None yet.") }
                items(state.paired, key = { it.address }) { adapter ->
                    val mine = adapter.address == chosen?.address
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(mine, role = Role.RadioButton) {
                        app.connection.choose(adapter)
                        back()
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(mine, onClick = null)
                        // Cheap adapters often share a name, so the end of the address tells them apart.
                        Text("${adapter.name ?: "Without a name"} · ${adapter.address.takeLast(5)}", Modifier.padding(start = 12.dp))
                    }
                }
            }
            else -> item { Note("Home shows what Bluetooth still needs.", Modifier.padding(vertical = 16.dp)) }
        }
        item { Action("Pair another device", Modifier.padding(top = 16.dp), secondary = true, onClick = pages.bluetooth) }
    }
}

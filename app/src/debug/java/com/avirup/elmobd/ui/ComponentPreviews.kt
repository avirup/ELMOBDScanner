package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.avirup.elmobd.R
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.design.ScannerTheme

@Preview(widthDp = 360, heightDp = 640)
@Preview(widthDp = 390, heightDp = 844, fontScale = 1.5f)
@Composable
private fun Components() = ScannerTheme {
    CardPage("Components", {}, footer = { FooterAction("Save", enabled = false) {} }) {
        PlainCard {
            Note("Checking Bluetooth", Modifier.padding(Layout.inset))
            Action("Cancel", Modifier.fillMaxWidth().padding(Layout.inset), secondary = true) {}
        }
        CardTitle("Rows", whole(2))
        CardList(listOf("Block 2101", "Block 2102")) { CardFact(it, listOf("A note"), "38 bytes") }
        Row(Modifier.padding(vertical = Layout.gap), horizontalArrangement = Arrangement.spacedBy(Layout.gap)) {
            NavigationTile("Garage", R.drawable.ic_car_front, Modifier.weight(1f)) {}
            NavigationTile("Settings", R.drawable.ic_settings, Modifier.weight(1f)) {}
        }
        Action("Connect", Modifier.fillMaxWidth()) {}
    }
}

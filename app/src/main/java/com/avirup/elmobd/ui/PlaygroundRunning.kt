package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.avirup.elmobd.ui.design.Layout

// In place of a page with live values, because only the Playground's blocks are asked now.
@Composable
internal fun PlaygroundRunning(title: String, back: () -> Unit, open: () -> Unit, stop: () -> Unit) = CardPage(title, back) {
    GlowCard {
        Text("Playground is running", style = MaterialTheme.typography.titleMedium)
        Note("It has the car to itself while it records. Live values come back when it stops.")
        Action("Open", Modifier.fillMaxWidth().padding(top = Layout.gap), onClick = open)
        Action("Stop", Modifier.fillMaxWidth().padding(top = Layout.related), secondary = true, onClick = stop)
    }
}

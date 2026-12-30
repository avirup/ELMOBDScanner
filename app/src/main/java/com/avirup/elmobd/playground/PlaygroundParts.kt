package com.avirup.elmobd.playground

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.ui.digits
import com.avirup.elmobd.ui.design.Layout

// One block as bytes. Those that changed since watching began are coloured, those of the last reply also have a background.
@Composable
internal fun ByteRow(bytes: List<Int>, changed: Set<Int>, fresh: Set<Int>, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = "${counted(bytes.size, "byte")}, ${changed.size} changed"
    }) {
        val columns = if (maxWidth < 220.dp * LocalDensity.current.fontScale) 4 else 8
        Column(verticalArrangement = Arrangement.spacedBy(Layout.fine)) {
            for (start in bytes.indices step columns) Row(horizontalArrangement = Arrangement.spacedBy(Layout.fine)) {
                for (i in start until start + columns) {
                    if (i >= bytes.size) Spacer(Modifier.weight(1f))
                    else Text("%02X".format(bytes[i]),
                        Modifier.weight(1f).background(if (i in fresh) colors.primaryContainer else Color.Transparent, MaterialTheme.shapes.small)
                            .padding(vertical = Layout.fine),
                        color = if (i in fresh) colors.onPrimaryContainer else if (i in changed) colors.primary else colors.onSurfaceVariant,
                        textAlign = TextAlign.Center, maxLines = 1, style = MaterialTheme.typography.bodyMedium.digits)
                }
            }
        }
    }
}

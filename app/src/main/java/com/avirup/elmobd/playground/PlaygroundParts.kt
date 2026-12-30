package com.avirup.elmobd.playground

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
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
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.Level
import com.avirup.elmobd.engine.Score
import com.avirup.elmobd.ui.Bar
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.digits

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

// Values, findings and runs all belong to a saved car.
@Composable
internal fun CarNotSaved() = VisitHint(R.drawable.ic_car_front, "The car is not saved", "What you find belongs to a saved car. Save this one in the garage first.")

// How strong the evidence is. The words say the same as the bar.
@Composable
internal fun ScoreBar(score: Score, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth()) {
    val colors = MaterialTheme.colorScheme
    Text(score.text, color = if (score.level == Level.RuledOut) colors.error else colors.primary, style = MaterialTheme.typography.labelLarge.digits)
    if (score.points != null) Column(Modifier.padding(top = Layout.fine)) { Bar(score.points!! / 100f, colors.primary) }
}

// One instruction, large enough to read at arm's length. "left" is null when only the car decides.
@Composable
internal fun StepCard(instruction: String, status: String, left: Long?) = GlowCard {
    Text(instruction, style = MaterialTheme.typography.headlineLarge)
    Note(status, Modifier.padding(top = Layout.gap))
    if (left != null) {
        Text("${(left + 999) / 1000} s", Modifier.padding(top = Layout.gap), style = MaterialTheme.typography.titleLarge.digits)
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = Layout.related))
    }
}

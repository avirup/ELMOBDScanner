package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.dashboard.Trace
import com.avirup.elmobd.engine.HistoryPoint
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.design.ScannerTheme
import kotlin.time.Duration.Companion.seconds

private val trace = Trace(List(61) { HistoryPoint(it.seconds, 52.0 + 6 * kotlin.math.sin(it / 4.0), it != 24) }, 60.seconds)
private val pressure = Measurement("intake.map", "Manifold absolute pressure", width = 8, unit = "kPa")

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun LivePreview() = ScannerTheme {
    CardPage("Live data", {}, action = { RecordingAction(TripState(ready = true)) {} }) {
        CardTitle("Main ECU")
        PlainCard {
            Row(Modifier.padding(start = Layout.target)) {
                MeasurementRow("Engine speed", ReadingText("2,650", "rpm"), true, true, Modifier.weight(1f), {}) {
                    Sparkline(trace, pressure, false)
                }
            }
            CardDivider()
            Row(Modifier.padding(start = Layout.target)) {
                MeasurementRow(pressure.name, ReadingText("52", "kPa"), true, true, Modifier.weight(1f), {}) {
                    Sparkline(trace, pressure, false)
                }
            }
        }
    }
}

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun PressurePreview() = ScannerTheme {
    CardPage(pressure.name, {}, action = { RecordingAction(TripState(phase = TripPhase.Recording)) {} }) {
        MeasurementTrend(pressure, ReadingText("52", "kPa"), trace, 1) {}
    }
}

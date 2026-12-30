package com.avirup.elmobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.diagnostics.dayAndTime
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.heightIn
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.recording.CalibrationIssue
import com.avirup.elmobd.recording.calibrationIssue
import com.avirup.elmobd.recording.issue
import com.avirup.elmobd.recording.CalibrationTrip
import com.avirup.elmobd.recording.correctionFor
import com.avirup.elmobd.recording.fuel
import com.avirup.elmobd.vehicles.Garage

@Composable
internal fun Calibration(app: ScannerApp, car: GarageCar, back: () -> Unit, save: (Garage) -> Unit) {
    val garage = car.garage
    val model = garage.model
    val tank = garage.tanks().lastOrNull()
    val start = tank?.let { garage.fills.singleOrNull { fill -> fill.full && fill.km == it.end.km - it.distance } }
    val result = historyValue(car.record.id, start, tank, model) {
        if (model == null || tank == null || start == null) null else runCatching {
            val trips = app.history.list().filter { it.car == car.record.id && it.date.take(10) in start.date..tank.end.date }
            trips.map { trip ->
                val total = app.history.fuel(trip, app.history.signals(trip), model.copy(correction = 1.0)).estimated
                CalibrationTrip(trip, total.km, total.litres, total.paired)
            }
        }
    }
    val rows = result?.getOrNull().orEmpty()
    var excluded by rememberSaveable(car.record.id, start?.km, tank?.end?.km) { mutableStateOf(listOf<String>()) }
    val chosen = rows.filter { it.trip.id !in excluded }
    val factor = tank?.correctionFor(chosen)
    CardPage("Calibrate", back, car.name, footer = {
        FooterAction(factor?.let { "Apply ×%.4f".format(it) } ?: "Apply correction",
            enabled = factor != null && model != null) {
            if (factor != null && model != null) save(garage.copy(model = model.copy(correction = factor)))
        }
    }) {
        if (model == null || tank == null || start == null) {
            Note("This needs the fuel estimate and two full tanks.")
            return@CardPage
        }
        LazyColumn(Modifier.weight(1f)) {
            item {
                CardTitle("Full tanks", kmText(tank.distance), above = Layout.fine)
                GlowCard {
                    VehicleMetrics({
                        Stat(whole(start.km), "km", dateText(start.date))
                    }, {
                        Stat(whole(tank.end.km), "km", dateText(tank.end.date))
                    })
                }
                when {
                    result == null -> Note("Reading trips…")
                    result.isFailure -> Note("Could not read trip data.")
                    rows.isEmpty() -> Note("No trips found for this car on those dates.")
                }
            }
            if (rows.isNotEmpty()) item {
                val estimated = chosen.sumOf { it.litres }
                val most = maxOf(tank.litres, estimated)
                CardTitle("Fuel comparison")
                GlowCard {
                    Compared("Pumped", tank.litres, most)
                    if (chosen.isNotEmpty()) {
                        Compared("Estimated", estimated, most)
                        Note("%.1f km of %s recorded".format(chosen.sumOf { it.km }, kmText(tank.distance)))
                    }
                    tank.calibrationIssue(chosen)?.let {
                        Text(it.explanation, Modifier.padding(top = Layout.related),
                            color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                CardTitle("Drives", "${chosen.size} of ${rows.size} selected")
                Note("Select every drive between the two full tanks.", Modifier.padding(bottom = Layout.related))
            }
            itemsIndexed(rows, key = { _, row -> row.trip.id }) { index, row ->
                val id = row.trip.id
                androidx.compose.material3.Surface(shape = groupShape(index, rows.size)) {
                    Column {
                        if (index > 0) CardDivider()
                        val details = "%.1f km · %.2f L".format(row.km, row.litres)
                        Tick(dayAndTime(row.trip.started), id !in excluded,
                            Modifier.fillMaxWidth().padding(horizontal = Layout.inset).heightIn(min = Layout.action),
                            row.issue?.let { "$details · ${it.explanation}" } ?: details) { on ->
                            excluded = if (on) excluded - id else excluded + id
                        }
                    }
                }
            }
        }
    }
}

private val CalibrationIssue.explanation get() = when (this) {
    CalibrationIssue.NoSelection -> "Select the recorded drives to calculate a correction."
    CalibrationIssue.Incomplete -> "A drive is incomplete or has recording gaps."
    CalibrationIssue.Coverage -> "Each drive needs speed and fuel readings for at least 95% of its duration."
    CalibrationIssue.Distance -> "The recorded distance must be within 5% of the odometer distance."
    CalibrationIssue.NoFuel -> "The selected drives have no usable fuel estimate."
    CalibrationIssue.Range -> "The correction is outside the supported range. Check the fill-ups and fuel settings."
}

@Composable
private fun Compared(name: String, litres: Double, most: Double) = Column(Modifier.padding(bottom = Layout.gap)) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Note(name, Modifier.weight(1f))
        Text("%.2f L".format(litres), style = MaterialTheme.typography.titleSmall.digits)
    }
    Bar((litres / most).toFloat(), MaterialTheme.colorScheme.primary)
}

@Composable
internal fun Bar(share: Float, color: Color) =
    Box(Modifier.fillMaxWidth().height(7.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.outlineVariant)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(7.dp).clip(MaterialTheme.shapes.small).background(color))
    }

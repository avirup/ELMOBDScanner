package com.avirup.elmobd.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.diagnostics.dayAndTime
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
    var excluded by remember(rows) { mutableStateOf(emptySet<String>()) }
    val chosen = rows.filter { it.trip.id !in excluded }
    val factor = tank?.correctionFor(chosen)
    FormPage("Calibrate", car.name, back, factor?.let { "Apply ×%.4f".format(it) } ?: "Apply correction",
        if (factor != null && model != null) ({ save(garage.copy(model = model.copy(correction = factor))) }) else null) {
        if (model == null || tank == null || start == null) {
            Note("This needs the fuel estimate and two full tanks.")
            return@FormPage
        }
        Note("${dateText(start.date)} to ${dateText(tank.end.date)}. Select every drive between the two fills.")
        if (result == null) Note("Reading trips…")
        else if (result.isFailure) Note("Could not read trip data.")
        else if (rows.isEmpty()) Note("No trips found for this car on those dates.")
        if (rows.isEmpty()) return@FormPage
        PlainCard {
            rows.forEachIndexed { index, row ->
                val id = row.trip.id
                if (index > 0) CardDivider()
                Tick(dayAndTime(row.trip.started), id !in excluded, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    "%.1f km · %.2f L".format(row.km, row.litres)) { on -> excluded = if (on) excluded - id else excluded + id }
            }
        }
        val estimated = chosen.sumOf { it.litres }
        val most = maxOf(tank.litres, estimated)
        PlainCard {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
                Compared("Pumped into the tank", tank.litres, most)
                Compared("Estimated from ${chosen.size} ${if (chosen.size == 1) "trip" else "trips"}", estimated, most)
                Note("%.1f of %s recorded.".format(chosen.sumOf { it.km }, kmText(tank.distance)))
                if (factor == null) Note("Needs completed trips without gaps, with readings for at least 95% of their time, and a distance within 5% of the odometer.")
            }
        }
    }
}

@Composable
private fun Compared(name: String, litres: Double, most: Double) = Column {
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

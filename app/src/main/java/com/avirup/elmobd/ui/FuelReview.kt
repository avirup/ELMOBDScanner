package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.recording.*
import com.avirup.elmobd.vehicles.FuelModel

internal fun reviewModel(recorded: FuelModel?, current: FuelModel?, recalculate: Boolean) =
    if (recalculate && current != null) current else recorded ?: current

@Composable
internal fun FuelReview(result: Result<TripFuel>?, trip: Journey, model: FuelModel?, current: FuelModel?,
                        savedCar: Boolean, configure: () -> Unit, toggle: () -> Unit) {
    val totals = result?.getOrNull()
    if (totals == null) {
        Note(if (result == null) "Calculating…" else "Could not read fuel data.")
        return
    }
    if (model != null) FuelLine("Air-based estimate", totals.estimated, trip.duration)
    FuelLine("ECU fuel rate", totals.reported, trip.duration)
    if (model != null) {
        val source = if (model == trip.fuelModel) "Recorded settings" else "Recalculated with current settings"
        Note("$source · ${model.displacementCc} cc · ${model.efficiencyPercent}% VE · ×${model.correction}. Requires RPM, manifold pressure and intake temperature.")
        if (trip.fuelModel != null && current != null && current != trip.fuelModel) {
            Action(if (model == current) "Use recorded settings" else "Recalculate with current settings",
                Modifier.fillMaxWidth().padding(top = 12.dp), secondary = true, onClick = toggle)
        }
    } else if (savedCar) {
        Section("Estimate from air intake")
        Note("Set up your engine in Garage to estimate fuel use from recorded engine speed, intake pressure and temperature.")
        Action("Set up fuel estimate", Modifier.fillMaxWidth().padding(top = 14.dp), onClick = configure)
    } else Note("An air-based estimate requires a trip linked to a saved car.")
    CardTitle("How fuel is calculated")
    Note("Totals exclude gaps. Economy uses only time with both speed and fuel data.")
}

@Composable
private fun FuelLine(label: String, total: FuelTotal, duration: Long) {
    GlowCard(Modifier.padding(bottom = 12.dp)) {
        Text(label, style = MaterialTheme.typography.titleLarge)
        if (total.covered == 0L) {
            Note("Insufficient data to calculate fuel use or economy.", Modifier.padding(top = 8.dp))
        } else {
            StatisticsRow(listOf("Fuel used" to "%.3f L".format(total.litres),
                "Economy" to (total.economy?.let { "%.2f km/L".format(it) } ?: "—")))
            Note("Fuel coverage ${elapsed(total.covered)} · With speed ${elapsed(total.paired)}")
            if (duration > total.covered) Note("Skipped ${elapsed(duration - total.covered)}")
        }
    }
}

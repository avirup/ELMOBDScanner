package com.avirup.elmobd.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.recording.*

@Composable
internal fun FuelReview(app: ScannerApp, trip: Journey, signals: List<Signal>) {
    val cars by app.scanner.cars.collectAsStateWithLifecycle()
    val garage = trip.car?.let { cars?.get(it)?.garage }
    val current = garage?.model
    var recalculate by rememberSaveable(trip.id) { mutableStateOf(false) }
    val model = if (recalculate && current != null) current else trip.fuelModel ?: current
    val busy by app.tripFiles.busy.collectAsStateWithLifecycle()
    val export = rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri ->
        if (uri != null && model != null) app.tripFiles.saveFuel(uri, trip, model)
    }
    val result = historyValue(trip.id, model, signals) {
        runCatching { app.history.fuel(trip, signals, model) }
    }
    Section("Fuel analysis")
    val totals = result?.getOrNull()
    if (totals == null) {
        Note(if (result == null) "Calculating…" else "Could not read fuel data.")
        return
    }
    FuelLine("ECU fuel rate", totals.reported)
    if (model != null) {
        FuelLine("Air-based estimate", totals.estimated)
        Note("${if (model == trip.fuelModel) "Recorded settings" else "Recalculated with current settings"} · ${model.displacementCc} cc · ${model.efficiencyPercent}% VE · ×${model.correction}. Requires RPM, manifold pressure and intake temperature.")
        if (trip.fuelModel != null && current != null && current != trip.fuelModel) {
            TextButton({ recalculate = !recalculate }) {
                Text(if (recalculate) "Use recorded settings" else "Recalculate with current settings")
            }
        }
        if (totals.estimated.covered > 0) TextButton({ export.launch("fuel.csv") }, enabled = !busy) {
            Text("Save fuel readings CSV")
        }
    } else if (garage != null) Note("Add engine settings in Garage to estimate fuel from air intake.")
    else Note("An air-based estimate requires a trip linked to a saved car.")
    Note("Totals exclude gaps. Economy uses only time with both speed and fuel data.")
}

@Composable
private fun FuelLine(label: String, total: FuelTotal) {
    if (total.covered == 0L) {
        InfoRow(label, "Insufficient data")
        return
    }
    InfoRow(label, "%.3f L".format(total.litres))
    InfoRow("Fuel coverage", elapsed(total.covered))
    InfoRow("Economy · ${elapsed(total.paired)}", total.economy?.let { "%.2f km/L".format(it) } ?: "—")
}

package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.R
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
internal fun FuelReview(app: ScannerApp, trip: Journey, signals: List<Signal>, configure: () -> Unit) {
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
    val totals = result?.getOrNull()
    if (totals == null) {
        Note(if (result == null) "Calculating…" else "Could not read fuel data.")
        return
    }
    GlowCard {
        Picture(R.drawable.ic_fuel, null, 28, MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        FuelLine("ECU fuel rate", totals.reported)
        if (model == null && garage != null) {
            Section("Estimate from air intake")
            Note("Set up your engine in Garage to estimate fuel use from recorded engine speed, intake pressure and temperature.")
            Action("Set up fuel estimate", Modifier.fillMaxWidth().padding(top = 14.dp), onClick = configure)
        }
    }
    if (model != null) {
        PlainCard(Modifier.padding(vertical = 12.dp)) {
            Column(Modifier.padding(16.dp)) { FuelLine("Air-based estimate", totals.estimated) }
        }
        Note("${if (model == trip.fuelModel) "Recorded settings" else "Recalculated with current settings"} · ${model.displacementCc} cc · ${model.efficiencyPercent}% VE · ×${model.correction}. Requires RPM, manifold pressure and intake temperature.")
        if (trip.fuelModel != null && current != null && current != trip.fuelModel) {
            TextButton({ recalculate = !recalculate }) {
                Text(if (recalculate) "Use recorded settings" else "Recalculate with current settings")
            }
        }
        if (totals.estimated.covered > 0) TextButton({ export.launch("fuel.csv") }, enabled = !busy) {
            Text("Save fuel readings CSV")
        }
    } else if (garage == null) Note("An air-based estimate requires a trip linked to a saved car.")
    CardTitle("How fuel is calculated")
    Note("Totals exclude gaps. Economy uses only time with both speed and fuel data.")
}

@Composable
private fun FuelLine(label: String, total: FuelTotal) {
    Text(label, style = MaterialTheme.typography.titleLarge)
    if (total.covered == 0L) {
        Note("Insufficient data to calculate fuel use or economy.")
        return
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        TripMetric("Fuel used", "%.3f L".format(total.litres))
        TripMetric("Economy", total.economy?.let { "%.2f km/L".format(it) } ?: "—")
    }
    Note("Fuel coverage ${elapsed(total.covered)} · With speed ${elapsed(total.paired)}")
}

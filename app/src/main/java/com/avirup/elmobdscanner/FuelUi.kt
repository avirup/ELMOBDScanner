package com.avirup.elmobdscanner

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

internal fun Context.fuelConfig() = FuelConfig.parse(getSharedPreferences("garage",0)
    .getString("fuel-v1",null)) ?: FuelConfig()

private fun Double?.litresText() = this?.let { "%.3f L".format(Locale.US,it) } ?: "—"
private fun Double?.unitText(unit: String) = this?.let { "${it.display2()} $unit" } ?: "—"

@Composable
internal fun FuelSetup(garage: Garage) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    var saved by remember { mutableStateOf(context.fuelConfig()) }
    TestRow("Fuel estimates", "VE ${saved.ve}% · " + garage.engine?.summary.orEmpty(),open) { open = !open }
    if (!open) return
    var values by rememberSaveable(saved) { mutableStateOf(ArrayList(saved.encode().split('|'))) }
    fun set(i: Int, v: String) { values = ArrayList(values).apply { set(i,v.replace(',','.')) } }
    val config = FuelConfig.parse(values.joinToString("|"))
    val small = MaterialTheme.typography.bodySmall
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Speed-density")
        Text("Uses the engine details from Overview. The starting 80% volumetric efficiency is an assumption. Enrichment and fuel cut are unmodelled.",style=small)
        EntryField("Volumetric efficiency % (1–100)",values[0],true) { set(0,it) }
        EntryField("SD correction × (0.1–10)",values[1],true) { set(1,it) }
        garage.factor?.let { f ->
            TextButton(onClick = { set(1,number(f)) }) { Text("Copy tank factor · ${f.display2()} ×") }
            Text("Use only if tank entries are uncorrected SD totals for this VE.",style=small)
        }
        Text("Correction = actual litres ÷ uncorrected model litres over the same tank. Settings apply to the next recording and recalculations.", style=small)
        if (config == null) Text("Check ranges.",color=colors.error)
        Button(enabled = config != null, onClick = {
            if (config != null) {
                context.getSharedPreferences("garage",0).edit().putString("fuel-v1",config.encode()).apply()
                saved = config
                open = false
            }
        }) { Text("Save fuel settings") }
    }
}

@Composable
internal fun FuelReview(file: File) {
    val context = LocalContext.current
    var open by rememberSaveable(file.name) { mutableStateOf(false) }
    TestRow("Fuel estimate","Experimental · from air flow",open) { open = !open }
    if (!open) return
    val snapshot by produceState<Result<RecordedFuel?>?>(null,file) {
        value = withContext(Dispatchers.IO) { runCatching { recordedFuel(file) } }
    }
    if (snapshot == null) { Text("Reading fuel settings…"); return }
    val original = snapshot?.getOrNull()
    val now = context.engineSpec()?.let { RecordedFuel(context.fuelConfig(),it) }
    var current by rememberSaveable(file.name) { mutableStateOf(false) }
    if (original == null) Text(if (now == null) "Fuel estimates were off. Add engine details under Vehicle to calculate them."
        else "Fuel estimates were off for this recording. Recalculation uses the present settings.")
    else if (now != null) ToggleRow("Use present settings instead of recorded ones",current,true) { current = it }
    val used = (if (current && now != null || original == null) now else original) ?: return
    Text(used.config.status + "\n" + used.spec.summary, style=MaterialTheme.typography.bodySmall)
    key(file,used.config,used.spec) { FuelResult(file,used) }
}

@Composable
private fun FuelResult(file: File, used: RecordedFuel) {
    val context = LocalContext.current
    val result by produceState<Result<FuelEngine>?>(null,file,used) {
        value = withContext(Dispatchers.IO) { runCatching { replayFuel(file,used.config,used.spec) } }
    }
    val engine = result?.getOrNull()
    if (engine == null) {
        Text(if (result == null) "Reading samples…" else "Unable to read samples")
        return
    }
    Text("VE ${used.config.ve}% × ${used.config.airFactor}",style=MaterialTheme.typography.bodySmall)
    val f = engine.stats
    if (f.seconds <= 0) Text("Not enough matched samples. This needs RPM, manifold pressure and intake air temperature.")
    else {
        InfoRow("Fuel used",f.litres.litresText())
        InfoRow("Idle fuel",f.idle.litresText())
        InfoRow("Average",f.average.unitText("km/L"))
        InfoRow("Covered / with speed","%.1f / %.1f s".format(f.seconds,f.paired))
    }
    Text("Partial totals exclude gaps. Average uses intervals with speed. Compare coverage before calibrating. Recorded estimates stay in the original CSV.",
        style=MaterialTheme.typography.bodySmall)
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            status = "Saving…"
            status = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use {
                        replayFuel(file,used.config,used.spec,it)
                    }
                }.fold({ "CSV saved" },{ "Export failed" })
            }
        }
    }
    OutlinedButton(enabled = status != "Saving…", onClick = { save.launch(file.nameWithoutExtension+"-fuel-estimate.csv") }) {
        Text("Save recalculated CSV")
    }
    Text("Opening Files disconnects Bluetooth. $status",style=MaterialTheme.typography.bodySmall)
}

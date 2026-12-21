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
    TestRow("Fuel estimates", "VE ${saved.ve}% · " + (saved.flow?.let { "$it cc/min" } ?: "Injector flow unset"),open) { open = !open }
    if (!open) return
    var values by rememberSaveable(saved) { mutableStateOf(ArrayList(saved.encode().split('|'))) }
    fun set(i: Int, v: String) { values = ArrayList(values).apply { set(i,v.replace(',','.')) } }
    val config = FuelConfig.parse(values.joinToString("|"))
    val small = MaterialTheme.typography.bodySmall
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Speed-density")
        Text("814 cc · E20 · AFR 13.5 · 0.75 kg/L. The starting 80% volumetric efficiency is an assumption. Enrichment and fuel cut are unmodelled.",style=small)
        EntryField("Volumetric efficiency % (1–100)",values[0],true) { set(0,it) }
        EntryField("SD correction × (0.1–10)",values[4],true) { set(4,it) }
        garage.factor?.let { f ->
            TextButton(onClick = { set(4,number(f)) }) { Text("Copy tank factor · ${f.display2()} ×") }
            Text("Use only if tank entries are uncorrected SD totals for this VE.",style=small)
        }
        SectionLabel("Injector · experimental")
        Text("Enable Compare Hyundai readings. Assumes one pulse per cylinder per cycle. The 2102 scale is provisional. Zero delay assumes effective pulse width. Zero counts are excluded.",style=small)
        EntryField("Flow per injector, cc/min (optional)",values[1],true) { set(1,it) }
        EntryField("Delay, ms (0–5)",values[2],true) { set(2,it) }
        EntryField("ms per count (0.0001–5)",values[3],true) { set(3,it) }
        EntryField("Injector correction × (0.1–10)",values[5],true) { set(5,it) }
        Text("Use a verified flow (1–2000 cc/min) or derive effective flow from a fully covered tank. Keep the same delay and scale. Recheck on another tank.",style=small)
        var tank by rememberSaveable { mutableStateOf("") }
        var seconds by rememberSaveable { mutableStateOf("") }
        EntryField("Actual tank litres",tank,true) { tank = it.replace(',','.') }
        EntryField("Sum of opening seconds per injector",seconds,true) { seconds = it.replace(',','.') }
        val actual = tank.toDoubleOrNull()
        val time = seconds.toDoubleOrNull()
        if (actual != null && time != null && actual > 0 && time > 0) {
            val flow = actual * 20000 / time
            TextButton(enabled = flow in 1.0..2000.0, onClick = { set(1,number(flow)); set(5,"1") }) {
                Text("Use ${flow.display2()} cc/min · reset injector correction")
            }
        }
        Text("For each model, correction = actual litres ÷ uncorrected model litres over the same tank. Settings apply to the next recording and recalculations.", style=small)
        if (config == null) Text("Check ranges. Only flow may be blank.",color=colors.error)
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
internal fun FuelLive(link: AdapterLink, now: Long) {
    val connected = link.active && link.ecuResponding && !link.reconnecting
    val small = MaterialTheme.typography.bodySmall
    Text("Fuel estimates · rate / now / average",color=colors.primary,style=small)
    for ((label,f) in listOf("SD" to link.airFuel,"Inj" to link.injectorFuel)) {
        val current = f.takeIf { connected && it.fresh(now) }
        Text("$label   ${current?.rate.unitText("L/h")}   ${current?.instant.unitText("km/L")}   ${f.average.unitText("km/L")}",style=small)
    }
    val inj = link.injectorFuel
    if (connected && inj.fresh(now)) {
        Text("2102 · ${inj.pulse.unitText("ms")} candidate · ${inj.interval.unitText("s")} interval",style=small)
        if (inj.rate == null) Text("Set flow in Vehicle → Fuel",style=small)
    } else Text(if (!link.compareEon) "Enable Hyundai comparison for injector readings" else "Waiting for valid 2102 and RPM",
        style=small,color=colors.onSurfaceVariant)
    HorizontalDivider(Modifier.padding(vertical=6.dp))
}

@Composable
internal fun FuelReview(file: File) {
    val context = LocalContext.current
    var open by rememberSaveable(file.name) { mutableStateOf(false) }
    TestRow("Compare fuel estimates","Recalculate using current vehicle settings",open) { open = !open }
    if (!open) return
    val config = remember(file) { context.fuelConfig() }
    val result by produceState<Result<FuelEngine>?>(null,file,config) {
        value = withContext(Dispatchers.IO) { runCatching { replayFuel(file,config) } }
    }
    val engine = result?.getOrNull()
    if (engine == null) {
        Text(if (result == null) "Reading samples…" else "Unable to read samples")
        return
    }
    Text("VE ${config.ve}% × ${config.airFactor} · Injector ${config.flow ?: "unset"} cc/min × ${config.injectionFactor} · ${config.scale} ms/count · delay ${config.delay} ms",
        style=MaterialTheme.typography.bodySmall)
    for ((label,f) in listOf("Speed-density" to engine.density,"Injector · experimental" to engine.injection)) {
        SectionLabel(label)
        if (f.seconds <= 0) {
            Text("Insufficient matched samples")
            continue
        }
        InfoRow("Fuel used",f.litres.litresText())
        InfoRow("Idle fuel",f.idle.litresText())
        InfoRow("Average",f.average.unitText("km/L"))
        InfoRow("Covered / with speed","%.1f / %.1f s".format(f.seconds,f.paired))
        f.opening?.let { InfoRow("Opening per injector",it.unitText("s")) }
        if (f.litres == null) Text("Enter injector flow in Vehicle → Fuel.")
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
                        replayFuel(file,config,it)
                    }
                }.fold({ "CSV saved" },{ "Export failed" })
            }
        }
    }
    OutlinedButton(enabled = status != "Saving…", onClick = { save.launch(file.nameWithoutExtension+"-fuel-models.csv") }) {
        Text("Save recalculated CSV")
    }
    Text("Opening Files disconnects Bluetooth. $status",style=MaterialTheme.typography.bodySmall)
}

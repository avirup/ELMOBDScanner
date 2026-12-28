package com.avirup.elmobd.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.engine.ENGINE_SPEED
import com.avirup.elmobd.engine.RED_ZONE_RPM
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.gaugeLimits
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.vehicles.GaugeLimits

// Blank means not known. Null when the text is no limit at all.
internal fun limitsFrom(low: String, high: String, red: String): GaugeLimits? {
    fun number(text: String) = text.trim().replace(',', '.').toDoubleOrNull()
    if (listOf(low, high, red).any { it.isNotBlank() && number(it) == null }) return null
    return GaugeLimits(number(low), number(high), number(red)).takeIf { it.possible }
}

internal fun automaticHigh(id: String, red: String): Double? =
    if (id == ENGINE_SPEED) red.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }?.plus(RED_ZONE_RPM)
    else null

private fun words(value: Double?) = value?.let { if (it % 1.0 == 0.0) "%.0f".format(java.util.Locale.ROOT, it) else it.toString() }.orEmpty()

// Saved with the connected car, not with the tile, because all cars share the layouts.
@Composable
internal fun LimitsDialog(scanner: ScannerRepository, id: String, close: () -> Unit) {
    val tuning by scanner.tuning.collectAsStateWithLifecycle()
    val capabilities by scanner.capabilities.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val measurement = capabilities.find { it.measurement.id == id }?.measurement ?: MeasurementCatalogue.standard.find(id)
    val start = remember { GaugeScale.of(id, measurement, gaugeLimits(id, tuning, selected?.file)) }
    var low by remember { mutableStateOf(words(start.low)) }
    var editedHigh by remember { mutableStateOf<String?>(null) }
    var red by remember { mutableStateOf(words(start.redFrom)) }
    val suggested = automaticHigh(id, red)
    val original = tuning.limits[id] ?: selected?.file?.gauges?.get(id)
    val automatic = suggested != null && when {
        editedHigh != null -> editedHigh.isNullOrBlank()
        original?.high == null -> true
        else -> red != words(start.redFrom) && tuning.limits[id]?.high == null
    }
    val high = editedHigh ?: words(if (automatic) suggested else start.high)
    val limits = limitsFrom(low, if (automatic) words(suggested) else high, red)
    AlertDialog(onDismissRequest = close, title = { Text(shortLabel(id, measurement)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Field("Lowest", low, measurement?.unit) { low = it }
            Field("Highest", high, measurement?.unit) { editedHigh = it }
            Field("Red zone starts at", red, measurement?.unit) { red = it }
            if (automatic) Note("Scale ends at ${words(suggested)} rpm, ${words(RED_ZONE_RPM)} above the red zone start. Enter a different maximum to override it.")
            Note(if (limits == null) "The red zone must lie between the lowest and the highest value." else "Leave the red zone empty if you do not know it. These limits belong to this car only.")
            if (id in tuning.limits) TextButton({
                scanner.setLimits(id, null)
                close()
            }) { Text(if (selected?.file?.gauges?.containsKey(id) == true) "Use the vehicle file again" else "Use the general scale again") }
        }
    }, confirmButton = {
        TextButton({
            scanner.setLimits(id, if (automatic) limits?.copy(high = null) else limits)
            close()
        }, enabled = limits != null) { Text("Save") }
    }, dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
private fun Field(label: String, text: String, unit: String?, change: (String) -> Unit) = OutlinedTextField(text, change, singleLine = true,
    label = { Text(label) }, suffix = unit?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))

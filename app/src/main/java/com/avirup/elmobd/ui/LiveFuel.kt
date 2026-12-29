package com.avirup.elmobd.ui

import androidx.compose.runtime.Composable
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.engine.Capability
import com.avirup.elmobd.engine.Reading
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.vehicles.FuelModel

internal class LiveFuel(available: List<Capability>, ecu: String?, private val model: FuelModel?) {
    private val fields = available.filter { it.ecu == ecu && it.confirmed && it.request.isStandard }
        .associateBy { it.measurement.id }
    private val air = listOf("engine.rpm", "intake.map", "intake.temperature")
    private val reported = "fuel.rate" in fields
    val keys = when {
        reported -> listOf("fuel.rate", "vehicle.speed")
        model != null && air.all { it in fields } -> air + "vehicle.speed"
        else -> emptyList()
    }.mapNotNull { fields[it]?.key }

    @Composable
    fun Show(readings: Map<ValueKey, Reading>) {
        fun number(id: String): Double? {
            val reading = readings[fields[id]?.key ?: return null] ?: return null
            if (reading.stale) return null
            val sample = reading.sample as? Evidence.Known ?: return null
            return (sample.value as? MeasuredValue.Number)?.value
        }
        val rate = if (reported) number("fuel.rate") else {
            val rpm = number("engine.rpm")
            val map = number("intake.map")
            val temp = number("intake.temperature")
            if (rpm == null || map == null || temp == null) null else model?.litresPerHour(rpm, map, temp)
        }
        val speed = number("vehicle.speed")
        val economy = if (rate != null && rate > 0 && speed != null && speed > 0) " · %.2f km/L".format(speed / rate) else ""
        InfoRow(if (reported) "ECU fuel rate" else "Estimated fuel", rate?.let { "%.2f L/h".format(it) + economy } ?: "—")
    }
}

package com.avirup.elmobd.playground

import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.vehicles.ActionItem
import com.avirup.elmobd.vehicles.Condition
import com.avirup.elmobd.vehicles.Direction
import com.avirup.elmobd.vehicles.GuidedTest
import com.avirup.elmobd.vehicles.StepKind
import com.avirup.elmobd.vehicles.TestStep

internal val Condition.label get() = when (this) {
    Condition.EngineOff -> "Engine off"
    Condition.Idle -> "Idling"
    Condition.Revving -> "Parked, revving"
    Condition.Moving -> "Driving"
}

private fun List<ActionItem>.named(id: String?) = find { it.id == id }
private fun reading(id: String?) = id?.let { MeasurementCatalogue.standard.find(it) }

// The app writes every sentence that the driver sees. An LLM gives only names and numbers.
internal fun TestStep.sentence(items: List<ActionItem>): String {
    val found = items.named(item)
    val name = found?.name?.replaceFirstChar { it.lowercase() } ?: "unknown item"
    return when (kind) {
        StepKind.Switch -> "${found?.name}: on and off"
        StepKind.Select -> "${found?.name}: ${options.joinToString()}"
        StepKind.Change -> "${if (direction == Direction.Down) "Lower" else "Raise"} the $name${place()} by ${short(amount ?: 0.0)} ${found?.unit.orEmpty()}"
        StepKind.Enter -> "Type the $name${place()}"
        StepKind.Hold -> "Keep the engine between ${short(min ?: 0.0)} and ${short(max ?: 0.0)} rpm"
        StepKind.Drive -> "Just drive normally" + (if (speeds.isEmpty()) "" else ", with speeds around ${speeds.joinToString()} km/h") +
            (if (gears.isEmpty()) "" else ", using gears ${gears.joinToString()}")
        StepKind.Wait -> reading(reading)?.let { known ->
            "Wait until the ${known.name.replaceFirstChar { it.lowercase() }} ${if (min != null) "reaches ${short(min!!)}" else "falls to ${short(max ?: 0.0)}"} ${known.unit}"
        } ?: "Wait ${seconds ?: 0} s"
    }
}

private fun TestStep.place() = label?.let { " ($it)" }.orEmpty()

// The single instruction of the big card.
internal fun ActionItem.command(on: Boolean) = (if (on) this.on else off) ?: "Turn the ${name.replaceFirstChar { it.lowercase() }} ${if (on) "ON" else "OFF"}"
internal fun ActionItem.command(option: String) = "Set the ${name.replaceFirstChar { it.lowercase() }} to $option"

internal fun GuidedTest.title(items: List<ActionItem>): String = steps.mapNotNull { items.named(it.item)?.name }.distinct().take(3).joinToString(", ")
    .ifEmpty { if (condition == Condition.Moving) "A normal drive" else if (steps.any { it.kind == StepKind.Hold }) "Engine speed" else "Waiting" }

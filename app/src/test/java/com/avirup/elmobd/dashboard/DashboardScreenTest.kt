package com.avirup.elmobd.dashboard

import com.avirup.elmobd.core.*
import com.avirup.elmobd.engine.GEAR
import com.avirup.elmobd.engine.LinkLoss
import com.avirup.elmobd.engine.Pace
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.ValueKey
import com.avirup.elmobd.vehicles.GaugeLimits
import kotlin.test.*

class DashboardScreenTest {
    private val origin = Origin(Fact.Live(VehicleScope(), "7E8", "x"), Source.Connection, 1)
    private fun speed(value: Double, stale: Boolean = false) =
        Seen(Evidence.live(mapOf("x" to MeasuredValue.Number(value)), origin), stale, Pace.Normal)
    // The screen treats every running connection alike.
    private val running = ScannerState.Reconnecting(LinkLoss.Disconnected)

    @Test fun onlyTheRevScaleSuggestsTwoThousandAboveRed() {
        assertEquals(8000.0, automaticHigh("engine.rpm", "6000"))
        assertNull(automaticHigh("engine.rpm", ""))
        assertNull(automaticHigh("engine.coolant", "110"))
    }

    @Test fun exactlyTheShownValuesAreAsked() {
        val tile = Tile("engine.coolant", Face.Dial, 0, 0, 6, 6, ecu = "7E9")
        val speed = ValueKey(null, "vehicle.speed")
        assertEquals(setOf(tile.key, speed), asked(listOf(tile, tile.copy(face = Face.Number))))
        assertEquals(setOf(ValueKey(null, GEAR), speed, ValueKey(null, "engine.rpm")), asked(listOf(Tile(GEAR, Face.Number, 0, 0, 3, 2))))
        for (style in DashStyle.entries) assertTrue(asked(preset(style, false)).containsAll(preset(style, false).map { it.key }))
    }

    @Test fun editingNeedsAStandingCar() {
        assertTrue(mayEdit(ScannerState.Disconnected, recording = false, speed = null))
        assertTrue(mayEdit(running, recording = false, speed = speed(0.0)))
        for (moving in listOf(null, speed(1.0), speed(0.0, stale = true), Seen(Evidence.NotAnswered(), false, Pace.Normal)))
            assertFalse(mayEdit(running, recording = false, speed = moving))
        for (state in listOf(ScannerState.Disconnected, running)) assertFalse(mayEdit(state, recording = true, speed = speed(0.0)))
    }

    @Test fun readingsOfTheMainEcuFitEveryCar() {
        val rpm = MeasurementCatalogue.standard["engine.rpm"]
        val coolant = MeasurementCatalogue.standard["engine.coolant"]
        val choices = offered(listOf("7E9" to rpm, "7E8" to rpm, "7E8" to coolant, "7E8" to rpm), main = "7E8")
        assertEquals(listOf(ValueKey(null, GEAR), ValueKey(null, rpm.id), ValueKey(null, coolant.id), ValueKey("7E9", rpm.id)), choices.map { it.key })
        assertTrue("7E9" in choices.last().note.orEmpty())
        assertEquals(listOf(ValueKey(null, GEAR)), offered(emptyList(), main = null).map { it.key })
        val standard = standardChoices()
        assertEquals(standard.size, standard.map { it.key }.toSet().size)
        assertTrue(standard.all { it.key.ecu == null })
        assertFalse(standard.first { it.key.id == "fuel.status" }.numeric)
    }

    @Test fun limitsAreReadAsTyped() {
        assertEquals(GaugeLimits(0.0, 6500.0, 5500.5), limitsFrom("0", " 6500 ", "5500,5"))
        assertEquals(GaugeLimits(high = 120.0), limitsFrom("", "120", ""))
        for ((low, high, red) in listOf(Triple("a", "120", ""), Triple("0", "100", "120"), Triple("10", "5", ""), Triple("0", "NaN", "")))
            assertNull(limitsFrom(low, high, red), "$low $high $red")
    }
}

package com.avirup.elmobd.playground

import com.avirup.elmobd.vehicles.*
import kotlin.test.*

class StepTextTest {
    private val items = PlaygroundActions.all
    private fun item(id: String) = items.first { it.id == id }

    @Test fun theAppWritesTheSentences() {
        assertEquals("Turn the high beam ON", item("highBeam").command(true))
        assertEquals("Close the driver's door", item("driverDoor").command(false))
        assertEquals("Set the blower to 2", item("blower").command("2"))
        assertEquals("Lower the tyre pressure (front left) by 3 psi",
            TestStep(StepKind.Change, "tyrePressure", direction = Direction.Down, amount = 3.0, label = "front left").sentence(items))
        assertEquals("Wait until the coolant temperature reaches 80 °C", TestStep(StepKind.Wait, reading = "engine.coolant", min = 80.0).sentence(items))
        assertEquals("Wait 30 s", TestStep(StepKind.Wait, seconds = 30).sentence(items))
        assertEquals("Just drive normally, with speeds around 20, 40 km/h", TestStep(StepKind.Drive, speeds = listOf(20, 40)).sentence(items))
    }

    @Test fun aTestIsNamedByItsItems() {
        assertEquals("Blower, High beam", GuidedTest("t", Condition.Idle, 1, listOf(TestStep(StepKind.Select, "blower"), TestStep(StepKind.Switch, "highBeam"), TestStep(StepKind.Switch, "highBeam")), emptyList()).title(items))
        assertEquals("A normal drive", GuidedTest("t", Condition.Moving, 1, listOf(TestStep(StepKind.Drive, speeds = listOf(20))), emptyList()).title(items))
    }
}

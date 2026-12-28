package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

// Which car it is, over the whole path and after reconnects.
class CarIdentityTest {
    private fun identity(vin: String?, calibration: String? = "EXAMPLE-001") = buildMap {
        if (vin != null) put("0902", vinReply("7E8", vin))
        if (calibration != null) put("0904", calibrationReply("7E8", calibration))
    }

    @Test fun readingsDoNotWaitForTheIdentity() = bench {
        car(adapter, replies + identity(CAR_ONE))
        want(rpm)
        scanner.connect(transports)
        while (number(rpm) == null) pass(1.seconds / 100)
        assertEquals(CarIdentity.Unknown, scanner.identity.value)
        pass(5.seconds)
        assertEquals(CarIdentity.Known(CAR_ONE), scanner.identity.value)
    }

    @Test fun aCarWithoutAVinStaysProvisional() = bench {
        want(rpm)
        scanner.connect(transports)
        pass(8.seconds)
        assertEquals(CarIdentity.Provisional, scanner.identity.value)
        assertEquals(1726.0, number(rpm))
        scanner.connect(transports)
        assertEquals(CarIdentity.Unknown, scanner.identity.value)
    }

    @Test fun theSameVinKeepsTheCar() = bench {
        car(adapter, replies + identity(CAR_ONE))
        scanner.connect(transports)
        pass(5.seconds)
        val before = vehicle
        // New software: other calibration and another first page.
        replug(replies + identity(CAR_ONE, "EXAMPLE-002") + ("0100" to "7E806410008000001"))
        assertSame(before, vehicle)
        // The car is saved by now, so its VIN is asked first.
        assertEquals(listOf("0902", "0904"), adapter.received.filter { it.startsWith("09") })
    }

    @Test fun aLostVinKeepsTheCarToo() = bench {
        car(adapter, replies + identity(CAR_ONE))
        scanner.connect(transports)
        pass(5.seconds)
        val before = vehicle
        replug(replies)
        assertSame(before, vehicle)
        assertEquals(CarIdentity.Known(CAR_ONE), scanner.identity.value)
    }

    @Test fun anotherVinStartsOver() = bench {
        car(adapter, replies + identity(CAR_ONE))
        want(rpm, fuel, idle)
        scanner.choose(file())
        scanner.connect(transports)
        pass(5.seconds)
        assertNotNull(number(idle))
        val before = vehicle
        // The same model, so only the VIN and the values differ.
        replug(replies + identity(CAR_TWO) + ("010C" to "7E804410C0FA0"))
        assertNotSame(before, vehicle)
        assertEquals(CarIdentity.Known(CAR_TWO), scanner.identity.value)
        assertEquals(1000.0, number(rpm))
        // Its own second page, not the one of the first car.
        assertEquals(1, asked("0120"))
        assertEquals(Source.Connection, source(fuel))
        assertEquals(1, asked("0902"))
        // The new car also keeps its scope over a reconnect.
        val second = vehicle
        replug(replies + identity(CAR_TWO))
        assertSame(second, vehicle)
        replug(replies + identity(CAR_ONE))
        assertNotSame(second, vehicle)
        assertNotSame(before, vehicle)
    }

    @Test fun withoutAVinAnotherCalibrationStartsOver() = bench {
        car(adapter, replies + identity(null))
        want(fuel)
        scanner.choose(file())
        scanner.connect(transports)
        pass(8.seconds)
        val before = vehicle
        replug(replies + identity(null, "EXAMPLE-002") + ("0120" to "7E806412000000000"))
        assertNotSame(before, vehicle)
        // The first list is the same, but the second one had to be read again.
        assertEquals(1, asked("0120"))
        assertNull(source(fuel))
        assertNull(source(idle))
        assertEquals(CarIdentity.Provisional, scanner.identity.value)
    }

    @Test fun withoutAnyIdentityTheFirstListDecides() = bench {
        scanner.connect(transports)
        pass(8.seconds)
        val before = vehicle
        replug(replies)
        assertSame(before, vehicle)
        replug(replies + ("0100" to "7E806410008000001"))
        assertNotSame(before, vehicle)
    }
}

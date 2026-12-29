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

    @Test fun readingsDoNotWaitForFullDiscovery() = bench {
        car(adapter, replies + identity(CAR_ONE))
        adapter.replies["0120"] = SimulatedAdapter.Answer(replies.getValue("0120"), 2.seconds)
        want(rpm)
        scanner.connect(transports)
        repeat(300) { if (number(rpm) == null) pass(1.seconds / 100) }
        assertNotNull(number(rpm))
        assertFalse(scanner.discoveryComplete.value)
        pass(5.seconds)
        assertTrue(scanner.discoveryComplete.value)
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

    // Only an explicit connection asks again. A trip can then go on at once.
    @Test fun aReconnectDoesNotAskWhoTheCarIs() {
        for (vin in listOf(CAR_ONE, null)) bench {
            car(adapter, replies + identity(vin))
            scanner.connect(transports)
            pass(8.seconds)
            val car = vehicle
            val who = scanner.identity.value
            replug(replies + identity(vin))
            assertSame(car, vehicle)
            assertEquals(who, scanner.identity.value)
            assertEquals(emptyList(), adapter.received.filter { it.startsWith("09") || it == "22F190" || it == "22F18C" })
            adapter.taken()
            scanner.connect(transports)
            pass(8.seconds)
            assertTrue("0902" in adapter.received)
        }
    }

    // The link broke before the car had been asked.
    @Test fun anUnfinishedCheckContinuesAfterAReconnect() = bench {
        car(adapter, replies + identity(CAR_ONE))
        adapter.replies["0904"] = SimulatedAdapter.Answer("NO DATA", 5.seconds)
        scanner.connect(transports)
        while ("0904" !in adapter.received) pass(1.seconds / 100)
        replug(replies + identity(CAR_ONE))
        assertEquals(CarIdentity.Known(CAR_ONE), scanner.identity.value)
    }
}

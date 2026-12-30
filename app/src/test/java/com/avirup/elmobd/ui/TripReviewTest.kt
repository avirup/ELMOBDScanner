package com.avirup.elmobd.ui

import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.VehicleFileReader
import com.avirup.elmobd.vehicles.FuelModel
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class TripReviewTest {
    private val recorded = FuelModel(1000, 80.0, 14.7, 750.0, 1.0)
    private val current = recorded.copy(correction = 1.1)

    @Test fun recalculationIsOptionalAndOlderTripsCanUseCurrentSettings() {
        assertEquals(recorded, reviewModel(recorded, current, false))
        assertEquals(current, reviewModel(recorded, current, true))
        assertEquals(current, reviewModel(null, current, false))
        assertEquals(recorded, reviewModel(recorded, null, true))
        assertNull(reviewModel(null, null, false))
    }

    @Test fun lockedTripsAllowReadingExistingNotesOnly() {
        assertTrue(canOpenNote("Saved", false))
        assertFalse(canOpenNote(" ", false))
        assertTrue(canOpenNote("", true))
    }

    @Test fun failedNoteRetainsTextUntilSuccessfulRetry() = runBlocking {
        val edit = TripEdit()
        edit.change("draft")
        assertFalse(edit.submit { throw java.io.IOException() })
        assertEquals("draft", edit.draft)
        assertTrue(edit.failed)
        assertFalse(edit.saving)
        assertTrue(edit.submit {
            assertEquals("draft", edit.draft)
            assertTrue(edit.saving)
            assertFalse(edit.submit { error("duplicate write") })
        })
        assertFalse(edit.failed)
        assertNull(edit.draft)
    }

    @Test fun explicitNonePreventsHistoricalFileFallback() {
        val file = VehicleFileReader().read("""{"format":4,"id":"example.file","version":1,"name":"Example","source":"Test","licence":"None"}""")
        val files = listOf(file)
        val automatic = CarRecord("one", noticeShownFor = file.id)
        assertSame(file, automatic.savedFile(files))
        val none = automatic.copy(file = CarRecord.FileDecision(null))
        assertNull(none.savedFile(files))
        assertEquals(UNKNOWN_CAR, carName(none, null, files))
        assertEquals("Mine", carName(none.copy(name = "Mine"), null, files))
        assertNull(automatic.copy(file = CarRecord.FileDecision("missing")).savedFile(files))
    }
}

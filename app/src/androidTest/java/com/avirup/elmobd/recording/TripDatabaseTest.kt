package com.avirup.elmobd.recording

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.engine.*
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class TripDatabaseTest {
    private val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    private val file = File.createTempFile("trip", ".db", dir)
    private val trip = TripHeader("one", null, "Example", 5)
    private val field = Measurement("engine.rpm", "Engine speed", width = 16, unit = "rpm", divisor = 4.0)
    private val channel = TripChannel("7E8", "6", "010C", field, true, null, null, "Connection")
    private val zero = TripSample(channel, MeasuredValue.Number(0.0), "Value", listOf(0, 0))
    private val batch = SampleBatch(1, 1, 0, 20, listOf(zero))

    @After fun clean() { file.delete() }

    @Test fun rollbackAndInterruptedRecoveryAreDurable() {
        TripDatabase(file, 1).use {
            assertNull(it.recover())
            it.begin(trip)
            it.append(trip.id, listOf(batch))
            val second = batch.copy(sequence = 2, receivedMs = 500)
            assertTrue(runCatching { it.append(trip.id, listOf(second, second)) }.isFailure)
        }
        repeat(2) {
            TripDatabase(file, 2).use { db ->
                val last = checkNotNull(db.recover())
                assertEquals(TripEnd.Interrupted, last.reason)
                assertEquals(20L, last.durationMs)
                assertEquals(1L, last.channels.values.single())
            }
        }
    }

    @Test fun normalStopAndEmptyTripKeepLastSummary() {
        val saved = TripDatabase(file, 1).use {
            it.recover()
            it.begin(trip)
            it.append(trip.id, listOf(batch, batch.copy(sequence = 2, samples = emptyList(), event = "Gap")))
            checkNotNull(it.finish(trip.id, TripEnd.EngineOff, 20, 300020))
        }
        assertEquals(1, saved.gaps)
        TripDatabase(file, 1).use {
            assertEquals(saved, it.recover())
            it.begin(trip.copy(id = "two"))
            assertNull(it.finish("two", TripEnd.Stopped, 10, 10))
            it.begin(trip.copy(id = "three"))
        }
        TripDatabase(file, 1).use { assertEquals(saved, it.recover()) }
    }

    @Test fun newerSchemaIsLeftAlone() {
        val driver = BundledSQLiteDriver()
        driver.open(file.path).use { db -> db.prepare("PRAGMA user_version=2").use { it.step() } }
        TripDatabase(file, 1).use { db -> assertTrue(runCatching { db.recover() }.isFailure) }
        driver.open(file.path).use { db ->
            db.prepare("PRAGMA user_version").use { assertTrue(it.step()); assertEquals(2L, it.getLong(0)) }
        }
    }
}

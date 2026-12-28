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
    private val zero = TripSample(channel, MeasuredValue.Number(0.0), TripOutcome.Value, listOf(0, 0))
    private val batch = SampleBatch(1, 1, 0, 20, listOf(zero))

    @After fun clean() { file.delete() }

    @Test fun rollbackAndInterruptedRecoveryAreDurable() {
        TripDatabase(file, 1).use {
            assertNull(it.recover())
            it.begin(trip)
            it.append(listOf(batch))
            val second = batch.copy(sequence = 2, receivedMs = 500)
            assertTrue(runCatching { it.append(listOf(second, second)) }.isFailure)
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
            it.append(listOf(batch, batch.copy(sequence = 2, samples = emptyList(), event = "Gap")))
            it.finish(TripEnd.EngineOff, 20, 300020)
            it.finish(TripEnd.Failed, 40, 300040)
            checkNotNull(it.summary())
        }
        assertEquals(TripEnd.EngineOff, saved.reason)
        assertEquals(20L, saved.durationMs)
        assertEquals(1, saved.gaps)
        BundledSQLiteDriver().open(file.path).use { db ->
            db.prepare("SELECT count(*) FROM events WHERE kind != 'Gap'").use {
                assertTrue(it.step())
                assertEquals(1L, it.getLong(0))
            }
        }
        TripDatabase(file, 1).use {
            assertEquals(saved, it.recover())
            it.begin(trip.copy(id = "two"))
            it.finish(TripEnd.Stopped, 10, 10)
            assertNull(it.summary())
            it.begin(trip.copy(id = "three"))
        }
        TripDatabase(file, 1).use { assertEquals(saved, it.recover()) }
    }

    // The name is the driver's own text and stays as it is, however long.
    @Test fun aRefusalKeepsItsReasonAndTheNameStays() {
        val long = trip.copy(name = "Grandmotherscarblue")
        TripDatabase(file, 1).use {
            it.recover()
            it.begin(long)
            it.append(listOf(batch, batch.copy(sequence = 2, samples = listOf(TripSample(channel, null, TripOutcome.Refused, listOf(0x22))))))
            it.finish(TripEnd.Stopped, 20, 20)
            assertEquals(long.name, checkNotNull(it.summary()).name)
        }
        BundledSQLiteDriver().open(file.path).use { db ->
            db.prepare("SELECT outcome,raw,value FROM samples WHERE seq=2").use {
                assertTrue(it.step())
                assertEquals(TripOutcome.Refused.code.toLong(), it.getLong(0))
                assertArrayEquals(byteArrayOf(0x22), it.getBlob(1))
                assertTrue(it.isNull(2))
            }
        }
    }

    @Test fun historyFiltersPrivateDataAndOnlyDeletesFinishedTrips() {
        val history = TripHistory(file)
        TripDatabase(file, 1).use { db ->
            db.recover()
            db.begin(trip.copy(mainEcu = "7E8"))
            db.append(listOf(batch))
            assertTrue(history.list().isEmpty())
            assertTrue(runCatching { db.edit(trip.id, null) }.isFailure)
            db.finish(TripEnd.Stopped, 20, 20)
            db.edit(trip.id, "private note")
            val item = history.list().single()
            assertEquals("private note", item.note)
            assertEquals("7E8", item.main)
            val out = java.io.ByteArrayOutputStream()
            history.export(item, 1L, true, out)
            java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                assertEquals("readings.csv", zip.nextEntry.name)
                val text = zip.readBytes().decodeToString()
                assertTrue(text.contains("engine.rpm"))
                assertFalse(text.contains(item.name))
                assertFalse(text.contains(item.note))
                assertEquals("trip.csv", zip.nextEntry.name)
            }
            assertNull(db.edit(trip.id, null))
            assertTrue(history.list().isEmpty())
            assertTrue(runCatching { history.signals(item) }.isFailure)
        }
    }

    @Test fun versionOneRecordingsSurviveMigration() {
        TripDatabase(file, 1).use {
            it.recover()
            it.begin(trip)
            it.append(listOf(batch))
            it.finish(TripEnd.Stopped, 20, 20)
        }
        BundledSQLiteDriver().open(file.path).use { db ->
            for (sql in listOf("DROP INDEX trip_dates", "DROP INDEX channel_samples",
                "ALTER TABLE trips DROP COLUMN main_ecu", "ALTER TABLE trips DROP COLUMN note",
                "PRAGMA user_version=1")) db.prepare(sql).use { it.step() }
        }
        TripDatabase(file, 2).use { db ->
            assertEquals(trip.name, db.recover()?.name)
            val history = TripHistory(file)
            val item = history.list().single()
            assertNull(item.main)
            assertEquals("", item.note)
            val rows = mutableListOf<ReadingRow>()
            history.rows(item, null) { rows.add(it) }
            assertEquals(0.0, rows.single().value)
        }
    }

    @Test fun newerSchemaIsLeftAlone() {
        val driver = BundledSQLiteDriver()
        driver.open(file.path).use { db -> db.prepare("PRAGMA user_version=3").use { it.step() } }
        TripDatabase(file, 1).use { db -> assertTrue(runCatching { db.recover() }.isFailure) }
        driver.open(file.path).use { db ->
            db.prepare("PRAGMA user_version").use { assertTrue(it.step()); assertEquals(3L, it.getLong(0)) }
        }
    }
}

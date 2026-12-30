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
    private fun readings(out: java.io.ByteArrayOutputStream) =
        java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            assertEquals("readings.csv", zip.nextEntry.name)
            zip.readBytes().decodeToString()
        }

    private val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    private val file = File.createTempFile("trip", ".db", dir)
    private val trip = TripHeader("one", null, "Example", 5)
    private val field = Measurement("engine.rpm", "Engine speed", width = 16, unit = "rpm", divisor = 4.0)
    private val channel = TripChannel("7E8", "6", "010C", field, true, null, null, "Connection")
    private val zero = TripSample(channel, MeasuredValue.Number(0.0), TripOutcome.Value, listOf(0, 0))
    private val batch = SampleBatch(1, 1, 0, 20, listOf(zero))

    @After fun clean() { file.delete() }

    @Test fun scopedHistoryIncludesBoundaryTimesAndExcludesActiveTrips() {
        val history = TripHistory(file)
        TripDatabase(file, 1).use { db ->
            db.recover()
            fun add(id: String, car: String?, at: Long) {
                db.begin(trip.copy(id = id, carId = car, started = at))
                db.append(listOf(batch))
                db.finish(TripEnd.Stopped, 20, 20)
            }
            add("first", "a", 0)
            add("other", "b", 10)
            add("unassigned", null, 15)
            add("second", "a", 20)
            add("third", "a", 20)
            db.begin(trip.copy(id = "active", carId = "a", started = 30))
            db.append(listOf(batch))
            assertEquals(0 to null, history.summary("missing"))
            assertEquals(3 to 20L, history.summary("a"))
            assertEquals(listOf("third", "second", "first"), history.browse("a").first.map { it.id })
            assertEquals(listOf("third", "second"), history.list("a", 20L..20L).map { it.id })
            assertEquals(listOf("first"), history.list("a", 0L..19L).map { it.id })
            assertTrue(history.list("a", 20L..19L).isEmpty())
            assertEquals(2, history.list(window = 10L..15L).size)
            val (all, size) = history.browse(null)
            assertEquals(5, all.size)
            assertTrue(size > 0)
        }
    }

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
            db.append(listOf(batch.copy(health = PollingHealth(20, 0, 0, 1, 0, 0))))
            assertTrue(history.list().isEmpty())
            assertTrue(runCatching { db.edit(trip.id, null) }.isFailure)
            db.finish(TripEnd.Stopped, 20, 20)
            db.edit(trip.id, "private note")
            val item = history.list().single()
            assertEquals("private note", item.note)
            assertEquals("7E8", item.main)
            val out = java.io.ByteArrayOutputStream()
            history.export(item, out)
            java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                assertEquals("readings.csv", zip.nextEntry.name)
                val text = zip.readBytes().decodeToString()
                assertTrue(text.contains("engine.rpm"))
                assertFalse(text.contains(item.name))
                assertFalse(text.contains(item.note))
                assertEquals("trip.csv", zip.nextEntry.name)
                assertTrue(zip.readBytes().decodeToString().contains("20,Stopped,0"))
                assertEquals("polling.csv", zip.nextEntry.name)
                assertTrue(zip.readBytes().decodeToString().contains("20,1,20,0,0,,1,50.0,0,0"))
                assertNull(zip.nextEntry)
            }
            assertNull(db.edit(trip.id, null))
            assertTrue(history.list().isEmpty())
            assertTrue(runCatching { history.signals(item) }.isFailure)
        }
    }

    // After a reconnect the app knows some readings from its own copy, so they are saved under another source.
    @Test fun aReadingSplitByAReconnectIsShownAndExportedOnce() {
        val history = TripHistory(file)
        val speed = Measurement("vehicle.speed", "Speed", width = 8, unit = "km/h")
        val first = TripChannel("7E8", "6", "010D", speed, true, null, null, "Connection")
        fun batch(n: Long, link: Int, channel: TripChannel) = SampleBatch(n, link, n * 1000, n * 1000,
            listOf(TripSample(channel, MeasuredValue.Number(36.0), TripOutcome.Value, listOf(36))))
        TripDatabase(file, 1).use { db ->
            db.recover()
            db.begin(trip.copy(mainEcu = "7E8"))
            val copy = first.copy(source = "LocalCopy")
            db.append(listOf(batch(1, 1, first), batch(2, 1, first), batch(3, 2, copy), batch(4, 2, copy),
                batch(5, 2, first.copy(ecu = "7E9"))))
            db.finish(TripEnd.Stopped, 5000, 5000)
            val item = history.list().single()
            val signals = history.signals(item)
            assertEquals(listOf(listOf(1L, 2L), listOf(3L)), signals.map { it.parts })
            assertEquals(2000L, checkNotNull(history.distance(item, signals)).covered)
            val graph = TripGraphs(history, item)
            val points = kotlinx.coroutines.runBlocking { graph.points(signals.first(), 0, 5000) }
            assertEquals(listOf(1L, 1L, 2L, 2L), points.map { it.segment })
            val out = java.io.ByteArrayOutputStream()
            history.export(item, out)
            val lines = readings(out).trim().lines()
            assertTrue(lines.first().startsWith("\uFEFFelapsed_ms,"))
            assertEquals(6, lines.size)
            assertTrue(lines.last().contains("\"7E9\""))
            assertTrue(lines.drop(1).take(4).all { it.contains("\"7E8\"") && it.contains(",Value,1,true,") })
        }
    }

    @Test fun fuelSettingsSurviveReopening() {
        val model = com.avirup.elmobd.vehicles.FuelModel(1200, 80.0, 14.7, 740.0, 1.2)
        TripDatabase(file, 1).use {
            it.recover()
            it.begin(trip.copy(fuelModel = model))
            it.append(listOf(batch))
            it.finish(TripEnd.Stopped, 20, 20)
        }
        assertEquals(model, TripHistory(file).list().single().fuelModel)
    }

    @Test fun versionOneRecordingsSurviveMigration() {
        TripDatabase(file, 1).use {
            it.recover()
            it.begin(trip)
            it.append(listOf(batch))
            it.finish(TripEnd.Stopped, 20, 20)
        }
        BundledSQLiteDriver().open(file.path).use { db ->
            for (sql in listOf("DROP TABLE polling", "ALTER TABLE trips DROP COLUMN fuel_model", "DROP TABLE resumptions", "DROP INDEX trip_dates",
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

    @Test fun versionTwoDropsOnlyTheObsoleteIndex() {
        TripDatabase(file, 1).use {
            it.recover()
            it.begin(trip)
            it.append(listOf(batch))
            it.finish(TripEnd.Stopped, 20, 20)
            it.edit(trip.id, "keep")
        }
        BundledSQLiteDriver().open(file.path).use { db ->
            for (sql in listOf("DROP TABLE polling", "ALTER TABLE trips DROP COLUMN fuel_model", "DROP TABLE resumptions", "CREATE INDEX channel_samples ON samples(trip,channel,seq)",
                "PRAGMA user_version=2")) db.prepare(sql).use { it.step() }
        }
        TripDatabase(file, 2).use { assertEquals(trip.name, it.recover()?.name) }
        assertEquals("keep", TripHistory(file).list().single().note)
        BundledSQLiteDriver().open(file.path).use { db ->
            db.prepare("SELECT name FROM sqlite_master WHERE type='index' AND name='channel_samples'").use {
                assertFalse(it.step())
            }
        }
    }

    @Test fun badCodeSnapshotKeepsRawCodeAndOtherChannelsReadable() {
        val code = channel.copy(field = Measurement("test.light", "Light", width = 1, states = mapOf(1L to "On")))
        TripDatabase(file, 1).use {
            it.recover()
            it.begin(trip)
            it.append(listOf(batch.copy(samples = listOf(zero, zero.copy(channel = code, value = MeasuredValue.Code(1, "On"))))))
            it.finish(TripEnd.Stopped, 20, 20)
        }
        BundledSQLiteDriver().open(file.path).use { db ->
            db.prepare("UPDATE channels SET definition=x'00000001' WHERE channel=2").use { it.step() }
        }
        val history = TripHistory(file)
        val out = java.io.ByteArrayOutputStream()
        history.export(history.list().single(), out)
        val text = readings(out)
        assertTrue(text.contains("engine.rpm"))
        assertTrue(text.contains(""","Light",1,"","",Value"""))
    }

    @Test fun resumedDemandBreaksOnlyItsOwnGraphAndZoomKeepsBoundaries() {
        val extra = channel.copy(request = "2101", field = Measurement("test.extra", "Extra", width = 8, unit = "V"))
        TripDatabase(file, 1).use {
            it.recover()
            it.begin(trip)
            it.append((1L..6L).map { n ->
                batch.copy(sequence = n, receivedMs = n * 1000,
                    samples = listOf(zero, zero.copy(channel = extra, resumed = n == 1L || n == 4L)))
            })
            it.finish(TripEnd.Stopped, 6000, 6000)
        }
        val history = TripHistory(file)
        val item = history.list().single()
        val graphs = TripGraphs(history, item)
        val signals = history.signals(item)
        kotlinx.coroutines.runBlocking {
            val signal = signals.single { !it.standard }
            assertEquals(2, graphs.points(signal, 0, 6000).distinctBy { it.segment }.size)
            val zoom = graphs.points(signal, 3000, 5000)
            assertEquals(listOf(3000L, 4000L, 5000L), zoom.map { it.time })
            assertEquals(listOf(1L, 2L, 2L), zoom.map { it.segment })
            assertEquals(1, graphs.points(signals.single { it.standard }, 0, 6000).distinctBy { it.segment }.size)
        }
    }

    @Test fun newerSchemaIsLeftAlone() {
        val driver = BundledSQLiteDriver()
        driver.open(file.path).use { db -> db.prepare("PRAGMA user_version=6").use { it.step() } }
        TripDatabase(file, 1).use { db -> assertTrue(runCatching { db.recover() }.isFailure) }
        driver.open(file.path).use { db ->
            db.prepare("PRAGMA user_version").use { assertTrue(it.step()); assertEquals(6L, it.getLong(0)) }
        }
    }
}

package com.avirup.elmobd.playground

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.engine.*
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class PlaygroundDatabaseTest {
    private val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "playground-test")
    private val file = File(dir, "playground.db")
    private val header = RecordingHeader("one", "car", "Example", "Idle", 5, "7E8", listOf("EXAMPLE-1", "EXAMPLE-2"))
    private fun reply(item: Int, outcome: TripOutcome, vararg raw: Int) =
        BlockReply(Protocol.Can11Fast, "7E8", RequestItem(0x21, item), outcome, raw.toList())
    private val batch = ReplyBatch(1, 1, 10, 30, listOf(reply(1, TripOutcome.Value, 0, 128, 255), reply(2, TripOutcome.Refused, 0x22)))

    @Before fun start() { dir.mkdirs() }
    @After fun clean() { dir.deleteRecursively() }

    @Test fun aRecordingComesBackAsItWas() {
        PlaygroundDatabase(file, 1).use { db ->
            db.recover()
            assertTrue(db.list().isEmpty())
            db.begin(header)
            db.append(listOf(batch, ReplyBatch(2, 1, 40, 40, emptyList(), "Gap")))
            // Not in the list until it is finished.
            assertTrue(db.list().isEmpty())
            db.finish(TripEnd.Stopped, 50)
        }
        PlaygroundDatabase(file, 1).use { db ->
            db.recover()
            val saved = db.list().single()
            assertEquals(header, saved.header)
            assertEquals(50L, saved.durationMs)
            assertEquals(TripEnd.Stopped, saved.end)
            assertEquals(1, saved.gaps)
            assertEquals(listOf(RecordedRequest("7E8", "2101", 1, 0), RecordedRequest("7E8", "2102", 0, 1)), saved.requests)
            val replies = db.read("one")
            assertEquals(listOf(listOf(0, 128, 255), listOf(0x22), emptyList<Int>()), replies.map { it.raw })
            assertEquals(listOf(TripOutcome.Value, TripOutcome.Refused, null), replies.map { it.outcome })
            assertEquals("Gap", replies.last().event)
            db.delete("one")
            assertTrue(db.list().isEmpty())
            assertTrue(db.read("one").isEmpty())
        }
    }

    @Test fun anInterruptedRecordingIsKeptAndAnEmptyOneIsNot() {
        PlaygroundDatabase(file, 1).use { db ->
            db.recover()
            db.begin(header)
            db.append(listOf(batch))
            // The second one was never finished either.
            db.begin(header.copy(id = "two"))
        }
        repeat(2) {
            PlaygroundDatabase(file, 1).use { db ->
                db.recover()
                val saved = db.list().single()
                assertEquals("one", saved.header.id)
                assertEquals(TripEnd.Interrupted, saved.end)
                assertEquals(30L, saved.durationMs)
            }
        }
    }

    // A failed batch leaves nothing, and the next one still works.
    @Test fun aFailedBatchIsRolledBack() {
        PlaygroundDatabase(file, 1).use { db ->
            db.recover()
            db.begin(header)
            assertTrue(runCatching { db.append(listOf(batch, batch)) }.isFailure)
            db.append(listOf(batch))
            db.finish(TripEnd.Stopped, 30)
            assertEquals(1, db.list().single().requests.first().answers)
        }
    }

    @Test fun aDamagedFileIsSetAside() {
        file.writeText("This is not a database, and long enough to be seen.")
        PlaygroundDatabase(file, 1).use { db -> assertTrue(runCatching { db.recover() }.isFailure) }
        assertTrue(dir.list()!!.any { it.endsWith(".damaged") })
        PlaygroundDatabase(file, 1).use { db ->
            db.recover()
            assertTrue(db.list().isEmpty())
        }
    }

    @Test fun theStepsOfATestComeBack() {
        val steps = listOf(StepRecord(0, 0, "on", 0, 1_000, 4_000), StepRecord(0, 0, "off", 4_000, 5_000, 8_000, 45.5))
        val test = header.copy(test = "7f3a-1", order = "0on+0 0off+1")
        PlaygroundDatabase(file, 1).use { db ->
            db.recover()
            db.begin(test)
            db.append(listOf(batch, ReplyBatch(2, 1, 1_000, 4_000, emptyList(), steps = steps.take(1))))
            db.append(listOf(ReplyBatch(3, 1, 5_000, 8_000, emptyList(), steps = steps.drop(1))))
            db.finish(TripEnd.Stopped, 8_000)
            assertEquals(test, db.list().single().header)
            assertEquals(steps, db.steps("one"))
            db.delete("one")
            assertTrue(db.steps("one").isEmpty())
        }
    }

    // A file of build 18 with a recording in it.
    @Test fun anOlderFileGetsTheStepsTable() {
        PlaygroundDatabase(file, 1).use { db ->
            db.recover()
            db.begin(header)
            db.append(listOf(batch))
            db.finish(TripEnd.Stopped, 30)
        }
        BundledSQLiteDriver().open(file.path).use { db ->
            for (sql in listOf("DROP TABLE steps", "ALTER TABLE recordings DROP COLUMN test", "ALTER TABLE recordings DROP COLUMN plan", "PRAGMA user_version=1"))
                db.prepare(sql).use { it.step() }
        }
        PlaygroundDatabase(file, 1).use { db ->
            db.recover()
            assertEquals(header, db.list().single().header)
            assertTrue(db.steps("one").isEmpty())
        }
    }
}

package com.avirup.elmobd.dashboard

import com.avirup.elmobd.engine.StorageProblem
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class DashboardFileTest {
    private val folder = Files.createTempDirectory("dashboards").toFile()
    private val file = File(folder, "dashboards.json")
    private val damaged = File(folder, "dashboards.json.damaged")
    @AfterTest fun clean() { folder.deleteRecursively() }

    private val key = LayoutKey(DashStyle.Sport, wide = true)
    private val own = listOf(Tile("engine.rpm", Face.Dial, 0, 0, 9, 9, tint = 2), Tile("future.value", Face.Trend, 9, 0, 6, 5, ecu = "7E9"))
    private val changed = Dashboards(DashStyle.Sport, Turn.Automatic).with(key, own)
    private fun load() = DashboardFile(file).let { it.load() to it.problem }

    @Test fun everythingComesBack() {
        assertEquals(Dashboards() to null, load())
        val store = DashboardFile(file)
        store.save(changed)
        assertNull(store.problem)
        assertEquals(changed to null, load())
        // Including an ID that this version does not know.
        assertEquals(own, load().first.layout(key))
        assertEquals(preset(DashStyle.Sport, false), load().first.layout(key.copy(wide = false)))
    }

    // Otherwise a better preset would never reach a driver who once looked at this one.
    @Test fun aLayoutEqualToItsPresetIsNotSaved() {
        assertEquals(emptyMap(), changed.with(key, preset(key.style, key.wide)).layouts)
        DashboardFile(file).save(Dashboards(DashStyle.Classic))
        assertFalse("tiles" in file.readText())
    }

    @Test fun aDamagedFileIsSetAside() {
        DashboardFile(file).save(changed)
        val whole = file.readText()
        for (text in listOf("", "[]", "{}", whole.dropLast(9), whole.replace("\"x\":9", "\"x\":8"), whole.replace("\"w\":9", "\"w\":99"),
            whole.replace("\"dial\"", "\"cube\""), whole.replace("\"format\":1", "\"format\":0"), whole.padEnd(300_000))) {
            file.writeText(text)
            assertEquals(Dashboards() to StorageProblem.Damaged, load(), text.take(60))
            assertEquals(text, damaged.readText())
            assertFalse(file.exists())
        }
        // The next change is saved, and the notice about the old file stays for this run.
        val store = DashboardFile(file).also { file.writeText("{"); it.load() }
        store.save(changed)
        assertEquals(StorageProblem.Damaged, store.problem)
        assertEquals(changed to null, load())
    }

    @Test fun aNewerFileIsNeverOverwritten() {
        val text = """{"format":2,"new":true}"""
        file.writeText(text)
        val store = DashboardFile(file)
        assertEquals(Dashboards(), store.load())
        store.save(changed)
        assertNotNull(store.problem)
        assertEquals(text, file.readText())
    }

    @Test fun aFailedOrHalfWriteLosesNothing() {
        val store = DashboardFile(file)
        store.save(changed)
        File(folder, "dashboards.json.part").mkdir()
        store.save(Dashboards())
        assertEquals(StorageProblem.NotSaved, store.problem)
        assertEquals(changed to null, load())
        File(folder, "dashboards.json.part").delete()
        File(folder, "dashboards.json.part").writeText("{")
        assertEquals(changed to null, load())
        store.save(Dashboards())
        assertNull(store.problem)
        assertEquals(Dashboards() to null, load())
    }
}

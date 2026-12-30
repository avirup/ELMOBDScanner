package com.avirup.elmobd.playground

import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.MapBlock
import com.avirup.elmobd.engine.MapEcu
import com.avirup.elmobd.engine.MapReading
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.IdSet
import com.avirup.elmobd.vehicles.SearchEnd
import kotlin.test.Test
import kotlin.test.assertEquals

class CarMapTextTest {
    private fun value(name: String) = Measurement("engine.${name.lowercase()}", name, width = 8, unit = "x")
    private fun reading(pid: Int, vararg names: String) = MapReading(RequestItem.standard(pid), names.map(::value), Source.Connection)
    private fun ecu(name: String? = null, main: Boolean = false, answered: Boolean = true, complete: Boolean = true,
                    readings: List<MapReading> = emptyList(), blocks: List<MapBlock> = emptyList()) =
        MapEcu("7E8", name, main, answered, complete, readings, blocks)

    @Test fun anEcuIsNamedByWhatIsKnown() {
        assertEquals("Engine ECU", ecu("Engine", main = true).title)
        assertEquals("Main ECU", ecu(main = true).title)
        assertEquals("ECU 7E8", ecu().title)
    }

    @Test fun theSummaryCountsWhatStillNeedsExplaining() {
        val block = MapBlock(RequestItem(0x21, 1), 4, listOf(value("Speed"), value("Load")), listOf(value("Beam")))
        val full = ecu(readings = listOf(reading(0x0C, "Speed"), reading(0x24)), blocks = listOf(block))
        assertEquals("2 readings, 1 without a formula, 1 block", full.summary)
        assertEquals("1 reading", ecu(readings = listOf(reading(0x0C, "Speed"))).summary)
        assertEquals("No standard readings", ecu().summary)
        assertEquals(listOf("Speed, Load", "Not checked: Beam"), block.notes)
        assertEquals(listOf("Readings" to "1", "No formula" to "1", "Blocks" to "1"), CarMap(listOf(full, ecu())).totals)
    }

    @Test fun missingAndSavedDataAreSaid() {
        assertEquals(emptyList(), ecu().hints(live = true))
        assertEquals(1, ecu(complete = false).hints(live = true).size)
        assertEquals(1, ecu(answered = false).hints(live = true).size)
        // Without a connection everything is saved, and the page title says so.
        assertEquals(emptyList(), ecu(answered = false).hints(live = false))
    }

    @Test fun aSearchSaysHowFarItCame() {
        assertEquals(listOf("Not tried yet"), BlockSearch("7E8", 0x21).words(254))
        assertEquals(listOf("Not finished", "214 numbers not tried", "2 blocks could not be read"),
            BlockSearch("7E8", 0x21, locked = IdSet.of(listOf(1, 2)), tried = IdSet.of(0..39)).words(214))
        val quick = BlockSearch("7E8", 0x22, tried = IdSet.of(0..9), end = SearchEnd.Complete)
        assertEquals(listOf("Quick search finished", "500 numbers not tried"), quick.words(500))
        assertEquals(listOf("Everything tried"), quick.words(0))
        assertEquals("3 h 5 min", left(185 * 60_000L))
        assertEquals("under 1 min", left(40_000))
        assertEquals("12 min", left(12 * 60_000L))
        assertEquals(listOf("Repeats the standard reading 0C"), MapBlock(RequestItem(0x22, 0xF40C), 2, emptyList(), emptyList()).notes.take(1))
    }

    @Test fun theStartIsReadAsItStandsInABlock() {
        assertEquals(0x1A40, startNumber("1A40", 0x22))
        assertEquals(0x1A40, startNumber(" 221a40", 0x22))
        assertEquals(0x2210, startNumber("2210", 0x22))
        assertEquals(0x40, startNumber("0x40", 0x22))
        assertEquals(0, startNumber("", 0x22))
        assertEquals(0x21, startNumber("21", 0x21))
        assertEquals(0x05, startNumber("2105", 0x21))
        for (wrong in listOf("1G40", "-1", "12345", "211A40")) assertEquals(null, startNumber(wrong, 0x22), wrong)
        assertEquals(null, startNumber("100", 0x21))
        assertEquals("0040", BlockSearch("7E8", 0x22).number(0x40))
    }
}

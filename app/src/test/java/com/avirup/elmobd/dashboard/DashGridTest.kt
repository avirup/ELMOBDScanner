package com.avirup.elmobd.dashboard

import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.engine.GEAR
import kotlin.random.Random
import kotlin.test.*

class DashGridTest {
    private val upright = DashGrid(wide = false)
    private fun tile(x: Int, y: Int, w: Int, h: Int, id: String = "engine.load") = Tile(id, Face.Number, x, y, w, h)

    @Test fun everyPresetFillsItsGridWithValuesThatExist() {
        for (style in DashStyle.entries) for (wide in listOf(false, true)) {
            val layout = preset(style, wide)
            assertTrue(DashGrid(wide).valid(layout), "$style $wide")
            assertEquals(288, layout.sumOf { it.w * it.h }, "$style $wide")
            assertEquals(layout.size, layout.map { it.id }.toSet().size)
            for (tile in layout) {
                assertTrue(tile.id == GEAR || MeasurementCatalogue.standard.find(tile.id) != null, tile.id)
                if (tile.face != Face.Number) assertNotNull(MeasurementCatalogue.standard.find(tile.id)?.unit, tile.id)
            }
        }
    }

    @Test fun edgesAndSmallestSizeHold() {
        assertTrue(upright.fits(tile(9, 22, 3, 2), emptyList()))
        for (bad in listOf(tile(10, 0, 3, 2), tile(0, 23, 3, 2), tile(-1, 0, 3, 2), tile(0, 0, 2, 2), tile(0, 0, 3, 1),
            tile(0, 0, 13, 2), tile(0, 0, 3, 2).copy(tint = 4), tile(0, 0, 3, 2).copy(tint = -1)))
            assertFalse(upright.fits(bad, emptyList()), "$bad")
    }

    @Test fun equalTilesSwapAndOthersDoNot() {
        val layout = listOf(tile(0, 0, 6, 3, "a.a"), tile(6, 0, 6, 3, "b.b"), tile(0, 3, 12, 3, "c.c"))
        val swapped = assertNotNull(upright.change(layout, 0, layout[0].copy(x = 5)))
        assertEquals(listOf(6, 0, 0), swapped.map { it.x })
        assertNull(upright.change(layout, 0, layout[0].copy(y = 1)))
        assertNull(upright.change(layout, 0, layout[0].copy(w = 7)))
        assertEquals(9, assertNotNull(upright.change(layout, 0, layout[0].copy(y = 9)))[0].y)
    }

    @Test fun freePlacesAreFoundUntilNoneIsLeft() {
        val layout = mutableListOf<Tile>()
        while (true) layout += upright.space(layout, "engine.load") ?: break
        assertEquals(48, layout.size)
        assertTrue(upright.valid(layout))
    }

    // Whatever the driver drags, a layout stays valid and keeps its tiles.
    @Test fun noMoveEverOverlaps() {
        val random = Random(10)
        for (style in DashStyle.entries) for (wide in listOf(false, true)) {
            val grid = DashGrid(wide)
            var layout = preset(style, wide)
            repeat(2000) {
                val i = random.nextInt(layout.size)
                val wished = layout[i].copy(x = random.nextInt(-2, 26), y = random.nextInt(-2, 26),
                    w = if (random.nextBoolean()) layout[i].w else random.nextInt(1, 13), h = if (random.nextBoolean()) layout[i].h else random.nextInt(1, 13))
                val ids = layout.map { it.id }
                grid.change(layout, i, wished)?.let { layout = it }
                assertTrue(grid.valid(layout))
                assertEquals(ids, layout.map { it.id })
            }
        }
    }

    @Test fun scalesComeFromTheFormulaWhenNobodyListedThem() {
        val barometer = MeasurementCatalogue.standard["environment.barometer"]
        assertEquals(0.0..255.0, generalScale(barometer.id, barometer))
        assertEquals("Barometric pressure", shortLabel(barometer.id, barometer))
        assertEquals("Gear", shortLabel(GEAR, null))
        assertEquals("other", shortLabel("test.other", null))
    }
}

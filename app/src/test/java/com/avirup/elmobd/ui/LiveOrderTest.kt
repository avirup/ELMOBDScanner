package com.avirup.elmobd.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class LiveOrderTest {
    @Test fun movingAcrossSeveralRowsWorksInBothDirections() {
        val initial = listOf("speed", "rpm", "load", "coolant")
        val up = moved(initial, 3, 0)
        assertEquals(listOf("coolant", "speed", "rpm", "load"), up)
        assertEquals(initial, moved(up, 0, 3))
    }

    @Test fun reorderingOneEcuKeepsAbsentReadingsAndOtherEcus() {
        val saved = listOf("A speed", "A load", "A rpm", "B speed")
        val visible = listOf("A rpm", "A speed", "A coolant")
        assertEquals(listOf("A rpm", "A load", "A speed", "B speed", "A coolant"), mergeOrder(saved, visible))
        assertEquals(visible, mergeOrder(emptyList(), visible))
        assertEquals(saved, mergeOrder(saved, emptyList()))
    }
}

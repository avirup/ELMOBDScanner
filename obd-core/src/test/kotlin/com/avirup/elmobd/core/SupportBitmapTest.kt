package com.avirup.elmobd.core

import kotlin.test.*

class SupportBitmapTest {
    // The first page printed in the ELM327 data sheet.
    @Test fun listsSupportedReadings() {
        val first = SupportBitmap(0, listOf(0xBE, 0x3F, 0xB8, 0x13))
        assertEquals(setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11, 0x13, 0x14, 0x15, 0x1C, 0x1F), first.pids)
        assertEquals(0x20, first.nextPage)
        assertEquals(true, first.supports(0x0C))
        assertEquals(false, first.supports(0x02))
    }

    @Test fun otherPagesStayUnknown() {
        val first = SupportBitmap(0, listOf(0x80, 0, 0, 0))
        assertNull(first.nextPage)
        for (pid in listOf(0x00, 0x20, 0x21, 0x42)) assertNull(first.supports(pid))
    }

    @Test fun laterPagesStartAtTheirOwnNumber() {
        val third = SupportBitmap(0x40, listOf(0x40, 0, 0, 1))
        assertEquals(setOf(0x42), third.pids)
        assertEquals(0x60, third.nextPage)
        assertNull(SupportBitmap(0xE0, listOf(0, 0, 0, 1)).nextPage)
    }

    @Test fun refusesAPageThatCannotExist() {
        for ((page, size) in listOf(1 to 4, 0x100 to 4, 0 to 3)) assertFailsWith<IllegalArgumentException> {
            SupportBitmap(page, List(size) { 0 })
        }
    }
}

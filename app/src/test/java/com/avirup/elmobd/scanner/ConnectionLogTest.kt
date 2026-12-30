package com.avirup.elmobd.scanner

import com.avirup.elmobd.engine.WireEvent
import com.avirup.elmobd.engine.WireEvent.Kind
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class ConnectionLogTest {
    @Test fun wireTimestampsKeepAsciiDigitsAcrossLocales() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG-u-nu-arab"))
            assertEquals("    123 → 010C", WireEvent(123.milliseconds, Kind.Sent, "010C").line())
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }


    @Test fun privateUdsRepliesAndTheirLateFragmentsStayLocal() {
        for (wire in listOf("22F190", "22F18C")) {
            val rows = shared(Kind.Sent to wire, Kind.Received to "broken private data",
                Kind.Sent to "0100", Kind.Received to "7E8 24 54 43 41 52 30 30 30",
                Kind.Received to "7E8 10 14 62 F1 ${wire.takeLast(2)} 54 45 53")
            assertFalse("private data" in rows)
            assertFalse("54 45" in rows)
            assertHidden(rows)
        }
    }

    // Invented: TESTCAR0000000001.
    private val first = "7E8 10 14 49 02 01 54 45 53"
    private val second = "7E8 21 54 43 41 52 30 30 30"
    private val third = "7E8 22 30 30 30 30 30 30 31"
    private val whole = "$first\r$second\r$third\r\r"

    private fun shared(vararg events: Pair<Kind, String>) =
        shareable(events.map { (kind, text) -> WireEvent(5.milliseconds, kind, text) }).joinToString("\n")
    private fun assertHidden(text: String) = assertFalse(listOf("49 02", "54 43", "30 30", "4902", "544341").any { it in text }, text)

    @Test fun aVinReplyIsLeftOutAndTheRestStays() {
        val text = shared(Kind.Sent to "0100", Kind.Received to "7E8 06 41 00 BE 3E B8 13\r", Kind.Sent to "0902", Kind.Received to whole,
            Kind.Sent to "010C", Kind.Received to "7E8 04 41 0C 1A F8\r")
        assertHidden(text)
        for (kept in listOf("0100", "BE 3E B8 13", "→ 0902", "1A F8")) assertTrue(kept in text, kept)
    }

    @Test fun damagedAndSeveralRepliesAreLeftOutToo() {
        assertHidden(shared(Kind.Sent to "0902", Kind.Received to "$second\r<DATA ERROR\r", Kind.Received to "7E9 21 54 43\r", Kind.Stray to third))
        assertHidden(shared(Kind.Sent to "0902", Kind.Received to whole.replace("7E8", "7E9").replace(" ", "") + whole))
    }

    @Test fun lateAndUnconfirmedRepliesAreLeftOutToo() {
        assertHidden(shared(Kind.Sent to "0902", Kind.Sent to "0904", Kind.Stray to second, Kind.Received to "7E8 03 7F 09 31\r"))
        assertHidden(shared(Kind.Sent to "0902", Kind.Sent to "0904", Kind.Received to whole))
        assertHidden(shared(Kind.Note to "Write unconfirmed: 0902", Kind.Received to second))
    }

    @Test fun aContinuationCanArriveAsTheNextCommandsReply() {
        assertHidden(shared(Kind.Sent to "0902", Kind.Sent to "0904", Kind.Received to second))
        val fragment = third.replace("7E8", "18 DA F1 10").replace(" ", "")
        val text = shared(Kind.Sent to "0902", Kind.Note to "gap", Kind.Sent to "010C", Kind.Received to fragment)
        assertFalse(fragment in text)
        assertHidden(shared(Kind.Sent to "010C", Kind.Note to "gap", Kind.Received to second))
    }

    // The request can be missing, because the log is short or an event was lost.
    @Test fun aReplyWithoutItsRequestIsLeftOut() {
        assertHidden(shared(Kind.Received to second, Kind.Sent to "0100"))
        assertHidden(shared(Kind.Sent to "0100", Kind.Note to "3 events lost", Kind.Received to second))
    }

    @Test fun sharedFileRedactsPrivateRepliesWithoutChangingTheVisibleLog() {
        val log = ConnectionLog()
        log.add(WireEvent(1.milliseconds, Kind.Sent, "0902"))
        log.add(WireEvent(2.milliseconds, Kind.Received, "private reply"))
        log.add(WireEvent(3.milliseconds, Kind.Sent, "010C"))
        val report = connectionReport(log.all(), "test build", "test phone")
        assertTrue("Left out for privacy" in report)
        assertFalse("private reply" in report)
        assertTrue("010C" in report)
        assertEquals("private reply", log.all()[1].text)
    }

    @Test fun theLogKeepsTheNewestEvents() {
        val log = ConnectionLog()
        for (i in 0..ConnectionLog.LIMIT) log.add(WireEvent(i.milliseconds, Kind.Note, "$i"))
        assertEquals(ConnectionLog.LIMIT, log.all().size)
        assertEquals("1", log.all().first().text)
        log.clear()
        assertEquals(emptyList(), log.all())
    }
}

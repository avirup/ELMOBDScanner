package com.avirup.elmobd.engine

import kotlin.test.*

class RecordingTextTest {
    private fun bytes(text: String) = text.map { it.code }
    private fun hidden(ids: List<String>, raw: List<Int>) = PrivateBytes(ids).hide(raw).count { it == null }

    @Test fun knownIdsAreHiddenAndNothingElse() {
        val raw = listOf(1, 2) + bytes("EXAMPLE-935") + listOf(3)
        assertEquals(listOf(1, 2) + List(11) { null } + 3, PrivateBytes(listOf("EXAMPLE-935")).hide(raw))
        assertEquals(raw, PrivateBytes(emptyList()).hide(raw))
        // A block can hold a part of the VIN, and small letters.
        assertEquals(8, hidden(listOf(CAR_ONE), listOf(0) + bytes(CAR_ONE.take(8).lowercase()) + 0))
        assertEquals(4, hidden(listOf("AB12"), bytes("AB12") + 0))
        // Too short to be told from ordinary bytes.
        assertEquals(0, hidden(listOf("AB"), bytes("AB")))
    }

    @Test fun anythingThatReadsLikeAVinIsHidden() {
        assertEquals(17, hidden(emptyList(), listOf(0) + bytes(CAR_TWO) + 0))
        assertEquals(0, hidden(emptyList(), bytes(CAR_TWO.take(16))))
        assertEquals(0, hidden(emptyList(), List(38) { it * 6 }))
    }

    @Test fun aSharedRecordingHasNoPrivateWords() {
        val header = RecordingHeader("one", "car", "Blue car", "On the way home", 5, "7E8", listOf(CAR_ONE))
        val recording = BlockRecording(header, 2_000, TripEnd.Stopped, 1, emptyList())
        val text = recordingText(recording, listOf(
            RecordedReply(1, 10, 30, "7E8", "2101", TripOutcome.Value, listOf(0x0A, 0xFF) + bytes(CAR_ONE)),
            RecordedReply(1, 40, 60, "7E8", "2102", TripOutcome.Refused, listOf(0x22)),
            RecordedReply(1, 90, 90, "", "", null, emptyList(), "Gap")), PrivateBytes(header.privateIds))
        assertContains(text, "10,30,1,7E8,2101,Value,0AFF" + "XX".repeat(17) + "\n")
        assertContains(text, "40,60,1,7E8,2102,Refused,22\n")
        assertContains(text, "90,90,1,,,Gap,\n")
        for (secret in listOf(CAR_ONE, hex(bytes(CAR_ONE)), "Blue car", "On the way home")) assertFalse(secret in text)
    }
}

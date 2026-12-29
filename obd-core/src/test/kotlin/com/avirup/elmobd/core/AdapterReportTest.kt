package com.avirup.elmobd.core

import java.io.File
import kotlin.test.*
import org.junit.jupiter.api.Assumptions.assumeTrue

// One request in a raw log, with what came back.
private class LoggedExchange(val command: String, val reply: ElmReply)

// Reads a shared connection log as the app writes it, or a report of the adapter check that builds 1 to 9 had. That check
// also interrupted requests, and those are left out.
private fun readLog(report: String): List<LoggedExchange> = buildList {
    val entry = Regex("""\s*\d+ ([→←‖?·]) (.*)""")
    var sent: String? = null
    for (line in report.lines()) {
        val (sign, text) = entry.matchEntire(line)?.destructured ?: continue
        when (sign) {
            "→" -> sent = text
            "←" -> { sent?.let { add(LoggedExchange(it, ElmDecoder.decode(it, plain(text)))) }; sent = null }
            "‖" -> sent = null
        }
    }
}

private fun plain(text: String) = Regex("""\\(r|n|x[0-9A-F]{2})""").replace(text) {
    when (val code = it.groupValues[1]) {
        "r" -> "\r"
        "n" -> "\n"
        else -> code.drop(1).toInt(16).toChar().toString()
    }
}

// Checks one report and returns what each ECU listed. The first answer comes before the protocol is known.
private fun check(report: String): Map<String, Set<Int>> {
    val log = readLog(report)
    val asked = log.withIndex().filter { (_, e) -> e.command == "0100" && e.reply.error == null }
    assertTrue(asked.isNotEmpty(), "No car answered in this report")
    val found = mutableMapOf<String, Set<Int>>()
    for ((at, exchange) in asked) {
        val codes = log.withIndex().mapNotNull { (i, e) ->
            if (e.command == "ATDPN") ElmDecoder.protocolCode(e.reply)?.let { i to it } else null
        }
        val code = assertNotNull((codes.firstOrNull { it.first > at } ?: codes.lastOrNull())?.second, "No protocol")
        val reply = assertNotNull(Protocol.of(code), "Protocol $code").decode(exchange.reply.lines)
        assertEquals(0, reply.unreadable.size, "Unreadable lines in answer $at")
        val answers = ObdDecoder.readings(reply, mapOf(0 to SupportBitmap.WIDTH))
        assertTrue(answers.isNotEmpty())
        for (answer in answers) {
            val bytes = assertIs<EcuAnswer.Data<Map<Int, List<Int>>>>(answer, "Answer $at").value.getValue(0)
            val pids = SupportBitmap(0, bytes).pids
            assertEquals(pids, found.getOrPut(answer.ecu) { pids }, "${answer.ecu} changed its list")
        }
    }
    return found
}

class AdapterReportTest {
    // Made up, in the layout of a report.
    private val sample = """
        Adapter check · 2026-01-01T00:00:00Z
        [Yes] Finds a car · Protocol 6

        Raw log · milliseconds since the start
              0 · Connected after 300 ms
            310 → ATI
            330 ← ATI\rELM327 v1.5\r\r\x00
            400 → ATSP0
            420 ← OK\r\r
            430 → 0100
           2430 ← SEARCHING...\r7E8064100BE3EB813\r7E906410080000000\r\r
           2440 → ATDPN
           2460 ← A6\r\r
           2470 → 0100
           2490 ← 7E8064100BE3EB813\r7E906410080000000\r\r
           2500 → 0100
           2650 ‖ space
           2660 ← STOPPED\r\r
           2700 ? 7E8064100BE3EB813\r\r
    """.trimIndent()

    @Test fun readsTheLayoutOfAReport() {
        assertEquals(listOf("ATI", "ATSP0", "0100", "ATDPN", "0100"), readLog(sample).map { it.command })
        val identity = readLog(sample).first().reply
        assertTrue(identity.echoed)
        assertEquals("1.5", ElmDecoder.firmware(identity)?.elmVersion)
        val found = check(sample)
        assertEquals(setOf("7E8", "7E9"), found.keys)
        assertEquals(setOf(1), found["7E9"])
    }

    @Test fun aDamagedOrEmptyReportFails() {
        for (bad in listOf("", sample.replace("7E8064100BE3EB813", "7E8064100BE3EB8"),
            sample.replace("A6", "A0"), sample.replaceFirst("BE3EB813", "BE3EB811")))
            assertFailsWith<AssertionError> { check(bad) }
    }

    // Put a real connection log or the raw log of an old report in src/test/resources/adapter-reports as a .txt file. Leave out the lines above
    // the log, because they name the phone and the adapter. Skipped, not passed, until there is one.
    @Test fun readsEveryRealReport() {
        val folder = File("src/test/resources/adapter-reports")
        val reports = folder.listFiles { file -> file.extension == "txt" }.orEmpty().sorted()
        assumeTrue(reports.isNotEmpty(), "No real adapter report yet")
        for (report in reports) check(report.readText())
    }
}

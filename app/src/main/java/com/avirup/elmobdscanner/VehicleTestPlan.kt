package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.*

// The app owns these limits. A vehicle file cannot change them.
internal object TestLimits {
    const val ONCE_READS = 30
    const val ONCE_MS = 60_000L
    const val PARKED_MS = 600_000L
    const val SKEW_MS = 1000L
    const val FAILURES = 3
    const val SAMPLES = 4
    const val MODULE_BATCH = 5
}

internal val TestMode.label get() = when (this) {
    TestMode.Once -> "Read once"
    TestMode.Compare -> "Compare"
    TestMode.Markers -> "Record with markers"
    TestMode.Drive -> "Record a drive"
}

// What the driver chose. Empty references mean the ones suggested by the file.
internal data class TestDraft(val title: String, val mode: TestMode, val requests: List<String>, val repeat: Int = 1,
                              val references: List<String> = emptyList(), val check: Boolean = false)

internal fun TestPlan.draft() = TestDraft(title,mode,requests,repeat)

internal class PlannedRead(val request: ReadRequest, val module: Module, val references: List<String>) {
    val groups = references.chunked(3)
    // Enough samples to use every reference at least twice in each round.
    val samples = maxOf(TestLimits.SAMPLES,groups.size * 2)
    val label get() = request.read + " · " + request.name
}

internal class SkippedRead(val label: String, val reason: String)

// Everything a test may send, fixed before the driver presses Start. The runner refuses
// any command outside wires, so the requests sent cannot differ from what was confirmed.
internal class FrozenTest(val draft: TestDraft, val file: VehicleFile, val level: MatchLevel, val match: VehicleMatch,
                          val scope: String?, val identity: Pairing, val reads: List<PlannedRead>, val skipped: List<SkippedRead>,
                          val repeat: Int, val standard: List<String>, val refusal: Refusal?) {
    val title get() = draft.title
    val mode get() = draft.mode
    val check get() = draft.check
    val drive get() = mode == TestMode.Drive
    val can = identity.bus in canProtocols
    val address = Addressing(identity.bus,file.modules.find { it.reply == identity.ecu })
    val private = reads.any { it.request.private }
    val limitMs = if (mode == TestMode.Once) TestLimits.ONCE_MS else TestLimits.PARKED_MS
    val wires: Set<String> = buildSet {
        addAll(listOf("ATDPN","0100","0904","010D"))
        address.broadcast?.let(::add)
        for (m in reads.map { it.module } + listOfNotNull(address.home)) {
            addAll(address.enter(m))
            addAll(address.leave(m))
        }
        for (read in reads) {
            add(read.request.read)
            addAll(read.references)
            if (can) read.groups.filter { it.size > 1 }.forEach { add(groupCommand(it)) }
        }
        addAll(standard)
        if (drive && can) addAll(driveGroups(standard))
    }

    private fun amount(read: PlannedRead): String = when {
        check -> "one read, up to ${TestLimits.FAILURES} tries"
        mode == TestMode.Once -> if (repeat == 1) "one read" else "$repeat reads"
        mode == TestMode.Compare -> "up to ${read.samples * repeat} reads"
        else -> "repeated until you stop"
    }
    fun sends() = reads.joinToString("\n") { read ->
        read.label + " · " + amount(read) + (if (read.module == address.home) "" else " · " + read.module.name) +
            if (read.references.isEmpty() || check || mode == TestMode.Once) "" else "\n   with " + read.references.joinToString()
    }
    val safeguards get() = "Before the first of these, the app checks the protocol, supported readings and software version again. " +
        (if (drive) "Standard readings continue throughout" else "Vehicle speed is read again before every " +
            if (reads.all { it.module == address.home }) "block" else "few blocks") + ". Scanner addressing is changed for the test and put back."
    val levelText get() = if (level == MatchLevel.Exact) "exact match" else "software version not listed, vehicle chosen by you"

    fun encode() = listOf(file.tag,digest(file.json).take(16),mode.name,if (check) "check" else "",repeat,
        reads.joinToString(",") { it.module.send + "." + it.request.read + "+" + it.references.joinToString("+") },
        standard.joinToString(",")).joinToString("|")
}

// Requests that the drive schedule can build from its standard readings.
internal fun driveGroups(commands: List<String>): List<String> = DiagnosticSchedule(commands,true).wires

internal class TestVehicle(val file: VehicleFile, val level: MatchLevel, val match: VehicleMatch,
                           // Confirmed matches only. An exact match needs neither.
                           val checked: Boolean, val passed: Set<String>,
                           // Where results are kept: one car, one scanner and, without a VIN, one local profile.
                           val scope: String? = match.scopeKey)

// Only local data is used here. Nothing is sent. A block that cannot run is listed with its reason.
internal fun TestDraft.freeze(vehicle: TestVehicle): FrozenTest? {
    val identity = vehicle.match.known ?: return null
    val file = vehicle.file
    val address = Addressing(identity.bus,file.modules.find { it.reply == identity.ecu })
    val supported = vehicle.match.commands.filter { it in measurements }.toSet()
    val skipped = mutableListOf<SkippedRead>()
    val missing = linkedSetOf<String>()
    val confirming = vehicle.level == MatchLevel.Confirm && !check
    val room = if (mode == TestMode.Once) TestLimits.ONCE_READS else Int.MAX_VALUE
    val reads = requests.map(file::request).mapNotNull { r ->
        val module = file.module(r.module)
        val wanted = if (check || mode == TestMode.Once) emptyList() else references.ifEmpty { r.compareWith }
        val usable = wanted.filter { it in supported }
        missing += wanted - usable.toSet()
        val problem = address.problem(module) ?: when {
            r.private && mode != TestMode.Once -> "private reads are allowed only in Read once"
            mode == TestMode.Compare && usable.isEmpty() && wanted.isEmpty() -> "no standard reading is chosen for it"
            mode == TestMode.Compare && usable.isEmpty() -> "this car supports none of its standard readings"
            confirming && mode == TestMode.Drive && r.id !in vehicle.passed -> "it must pass a parked test on this car first"
            else -> null
        }
        if (problem == null) PlannedRead(r,module,usable) else {
            skipped += SkippedRead(r.read + " · " + r.name,problem)
            null
        }
    }
    reads.drop(room).forEach { skipped += SkippedRead(it.label,"over the limit of ${TestLimits.ONCE_READS} reads") }
    if (missing.isNotEmpty()) skipped += SkippedRead(missing.joinToString(),"this car does not support these standard readings")
    val kept = reads.take(room)
    val standard = if (mode != TestMode.Drive) emptyList() else
        (criticalPids.filter { it in supported } + kept.flatMap { it.references }).distinct()
    val rounds = when {
        check || mode == TestMode.Markers || mode == TestMode.Drive -> 1
        mode == TestMode.Once -> minOf(repeat,maxOf(1,room / kept.size.coerceAtLeast(1)))
        else -> repeat
    }
    if (rounds < repeat && mode == TestMode.Once) skipped += SkippedRead("Repeats","only $rounds of $repeat fit in the limit of ${TestLimits.ONCE_READS} reads")
    val refusal = when {
        file.draft -> Refusal.VEHICLE_FILE
        confirming && !vehicle.checked -> Refusal.VEHICLE_CHECK
        kept.isEmpty() -> Refusal.NO_BLOCK
        mode == TestMode.Drive && standard.isEmpty() -> Refusal.REFERENCES
        else -> null
    }
    return FrozenTest(this,file,vehicle.level,vehicle.match,vehicle.scope,identity,kept,skipped,rounds,standard,refusal)
}

package com.avirup.elmobdscanner

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.avirup.elmobdscanner.vehicles.*
import java.text.DateFormat
import java.util.Date

internal val DraftSaver = listSaver<TestDraft?, String>({ d ->
    if (d == null) emptyList() else listOf(d.title,d.mode.name,d.repeat.toString(),d.check.toString(),
        d.requests.joinToString(","),d.references.joinToString(","))
}) { s -> TestDraft(s[0],TestMode.valueOf(s[1]),s[4].split(","),s[2].toInt(),s[5].split(",").filter { it.isNotEmpty() },s[3].toBoolean()) }

// Null when the file is not a confirmed match or its check has already passed.
internal fun TestVehicle.pendingCheck(): TestDraft? {
    if (level != MatchLevel.Confirm || checked) return null
    val facts = match.known?.facts ?: return null
    val id = file.matches.firstOrNull { it.check != null && it.protocol == facts.protocol && it.ecu == facts.ecu }?.check ?: return null
    return TestDraft("Parked check",TestMode.Once,listOf(id),check = true)
}

// Which file applies to the connected car, and the driver's choice when the app cannot decide.
@Composable
internal fun VehicleChoice(link: AdapterLink, enabled: Boolean, go: DiagnosticActions) {
    val vehicles = link.vehicles
    val fits = vehicles.fits
    val chosen = vehicles.vehicle
    SectionLabel("Connected car")
    when {
        link.match == null -> { Text("Connect from Home to see which file fits your car."); return }
        link.match?.known == null -> { Text("This car's ECU could not be identified, so no file can be matched."); return }
        vehicles.loading -> { Text("Looking for a matching file…"); return }
        vehicles.failed -> { Text("Could not load vehicle files."); return }
        fits == null -> Text("No file fits this car. Standard readings work without one.")
    }
    if (fits != null) {
        val confirm = fits.level == MatchLevel.Confirm
        if (chosen != null) {
            Text(chosen.file.name, style = MaterialTheme.typography.titleMedium)
            Note(when {
                !confirm -> "Exact match · version ${chosen.file.version}"
                chosen.checked -> "Chosen by you · parked check passed · version ${chosen.file.version}"
                else -> "Chosen by you · parked check needed · version ${chosen.file.version}"
            })
        }
        if (confirm && link.match?.scopeKey == null)
            Text("The scanner did not identify itself, so a vehicle cannot be confirmed. Reconnect and try again.")
        else if (confirm || fits.entries.size > 1) {
            if (chosen == null) Text(if (confirm) "This software version is not listed. Choose your car only if you know it is one of these."
                else "More than one file fits. Choose your car.")
            for (entry in fits.entries) if (entry.id != chosen?.file?.id)
                OutlinedButton(enabled = enabled,onClick = { vehicles.choose(entry.id) }) { Text(entry.name) }
        }
        chosen?.pendingCheck()?.let { draft ->
            Text("One block is read first. If its address and length are right, parked tests become available.")
            Button(enabled = enabled,onClick = { go.run(draft) }) { Text("Run the parked check") }
        }
    }
    link.match?.known?.let { Note("Protocol ${it.bus} · ECU ${it.ecu} · " + (it.calibration ?: "software version unknown")) }
}

private fun TestPlan.note() = mode.label + " · ${requests.size} ${if (requests.size == 1) "block" else "blocks"}" +
    if (repeat > 1) " · $repeat rounds" else ""

// Tests written in the matched file.
@Composable
internal fun FileTests(link: AdapterLink, go: DiagnosticActions) {
    val vehicle = link.vehicles.vehicle ?: return
    if (vehicle.pendingCheck() != null) return
    SectionLabel("Tests for this car")
    if (vehicle.file.tests.isEmpty()) Text("This file has no ready tests. Choose blocks below.")
    for (test in vehicle.file.tests) TestRow(test.title,test.note()) { go.run(test.draft()) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BlocksPage(link: AdapterLink, ready: Boolean, go: DiagnosticActions) {
    // Kept while the scanner reconnects. The blocks count only for the file they were chosen from.
    var mode by rememberSaveable { mutableStateOf(TestMode.Compare) }
    var selection by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var source by rememberSaveable { mutableStateOf("") }
    var references by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var repeat by rememberSaveable { mutableIntStateOf(1) }
    var opened by rememberSaveable { mutableStateOf("") }
    val vehicle = link.vehicles.vehicle
    if (vehicle == null) {
        VehicleChoice(link,ready,go)
        return
    }
    val file = vehicle.file
    val chosen = if (source == file.tag) selection else emptyList()
    fun choose(ids: List<String>) {
        source = file.tag
        selection = ids
    }
    key(file.tag) {
        Text(file.name,style = MaterialTheme.typography.titleMedium)
        Note("Choose blocks and how to read them. Nothing is sent until you confirm and start.")
        SectionLabel("Test")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in TestMode.entries) FilterChip(selected = mode == option,onClick = {
                mode = option
                if (option != TestMode.Once) choose(chosen.filter { !file.request(it).private })
            },label = { Text(option.label) })
        }
        Note(when (mode) {
            TestMode.Once -> "One read of each block. Up to ${TestLimits.ONCE_READS} reads or 60 seconds."
            TestMode.Compare -> "Each block is read between standard readings, so values can be compared."
            TestMode.Markers -> "Parked recording. You mark events while the blocks repeat."
            TestMode.Drive -> "Standard readings come first. Blocks use at most one request in three."
        })
        if (mode == TestMode.Once || mode == TestMode.Compare) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in 1..3) FilterChip(selected = repeat == n,onClick = { repeat = n },
                label = { Text(if (n == 1) "1 round" else "$n rounds") })
        }
        for (module in file.modules) {
            val blocks = file.requests.filter { it.module == module.id }
            if (blocks.isEmpty()) continue
            SectionLabel(module.name + if (module.optional) " · may not be fitted" else "")
            for (block in blocks) {
                val locked = block.private && mode != TestMode.Once
                ToggleRow(block.read + " · " + block.name + if (block.private) " · private" else "",
                    block.id in chosen,!locked) {
                    choose(if (it) chosen + block.id else chosen - block.id)
                }
                if (locked) Note("Private reads are allowed only in Read once.")
                val open = opened == block.id
                TextButton(onClick = { opened = if (open) "" else block.id }) { Text(if (open) "Hide details" else "Details") }
                if (open) BlockDetails(link,vehicle,block,go)
            }
        }
        if (mode != TestMode.Once) {
            SectionLabel("Standard readings beside each block")
            Note("Leave all off to use the ones suggested by the file.")
            for (id in referenceChoices.filter { it.drop(2).toInt(16) in link.targets })
                ToggleRow(id + " · " + measurements.getValue(id).label,id in references,true) {
                    references = if (it) references + id else references - id
                }
        }
        Button(enabled = ready && chosen.isNotEmpty(),modifier = Modifier.fillMaxWidth(),onClick = {
            // File order, so the plan does not depend on the order of the taps.
            go.run(TestDraft(if (mode == TestMode.Drive) "Drive with blocks" else "Chosen blocks",mode,
                file.requests.map { it.id }.filter { it in chosen },
                if (mode == TestMode.Once || mode == TestMode.Compare) repeat else 1,
                if (mode == TestMode.Once) emptyList() else references))
        }) { Text(if (chosen.isEmpty()) "Choose a block" else "Review test · ${chosen.size}") }
    }
}

@Composable
private fun BlockDetails(link: AdapterLink, vehicle: TestVehicle, block: ReadRequest, go: DiagnosticActions) {
    val file = vehicle.file
    val module = file.module(block.module)
    InfoRow("Address","${module.send} → ${module.reply}")
    InfoRow("Length",block.length?.let { "$it bytes" } ?: "Not known")
    if (block.compareWith.isNotEmpty()) InfoRow("Suggested readings",block.compareWith.joinToString { id ->
        id + if (id in vehicle.match.commands) "" else " (not supported)"
    })
    if (vehicle.level == MatchLevel.Confirm)
        InfoRow("Drives",if (block.id in vehicle.passed) "Allowed · passed a parked test" else "After a parked test")
    val fields = file.fields(block)
    Note(if (fields.isEmpty()) "No meaning is known for this block." else "Meanings are experimental.\n" +
        fields.joinToString("\n") { it.label + (if (it.unit.isEmpty()) "" else " · ${it.unit}") + " · " + it.scaling() })
    val replies = link.vehicles.earlier.filter { it.send == module.send && it.read == block.read }.take(5)
    Text("Earlier replies",style = MaterialTheme.typography.titleSmall)
    if (replies.isEmpty()) Note("None yet on this car with this scanner.")
    val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT)
    for (reply in replies) {
        Text(format.format(Date(reply.at)) + " · " + reply.outcome + " · ${reply.medianMs} ms")
        // Values come from the file in use now. Bytes that no longer fit are shown as they are.
        val shown = reply.payload?.let { bytes ->
            val decoded = file.decode(block,bytes.chunked(2).map { it.toInt(16) }.toIntArray())
            if (decoded.state != ReplyState.Good) "" else decoded.values.filter { it.state == ValueState.Good }
                .take(8).joinToString { "${it.label}: ${it.shown} ${it.field.unit}".trim() }
        }.orEmpty()
        Note(when {
            block.private -> "Private · open the recording to see it"
            reply.payload == null -> "No usable data"
            shown.isEmpty() -> reply.payload.take(128)
            else -> shown + "\n" + reply.payload.take(128)
        })
        if (reply.session in link.sessions) TextButton(onClick = { go.review(reply.session,false) }) { Text("Open recording") }
    }
}

// Tests from before vehicle files. They stay until the new ones have been compared with them.
@Composable
internal fun EonTestsPage(link: AdapterLink, ready: Boolean, go: DiagnosticActions) {
    val diagnostics = link.diagnostics
    Note("Built-in tests for one Hyundai Eon. Use them to compare with the tests from its vehicle file.")
    TestRow("Eon blocks", "Time manufacturer blocks beside standard references") { go.open(DiagnosticPage.EonBlocks) }
    SectionLabel("Research drive")
    FullCaptureSetting(link, !link.scanning)
    if (!diagnostics.fullHyundai) {
        if (link.eon) {
            ToggleRow("Compare Hyundai readings on diagnostic drives", diagnostics.compareEon,
                !link.scanning, diagnostics::toggleComparison)
            if (diagnostics.compareEon) Text("Comparison reads up to three reference PIDs together and retries rejected groups individually.")
        } else Text("Trip comparison requires a matching Eon calibration.")
    }
    if (diagnostics.fullHyundai || link.eon && diagnostics.compareEon)
        Button(enabled = ready, onClick = { go.choose(TestAction.ResearchDrive, null) }) { Text("Record research drive") }
    SectionLabel("Parked surveys")
    TestRow("Full survey", "Standard and Hyundai commands in one private archive. Includes ECU identifiers") {
        go.choose(TestAction.Experiment, Experiment.All)
    }
    TestRow("Record with markers", "Compare 10 Hyundai blocks with standard readings") { go.choose(TestAction.Markers, null) }
    TestRow("Eon comparison", Experiment.Compare.description) { go.choose(TestAction.Experiment, Experiment.Compare) }
    TestRow("Engine and emissions") { go.open(DiagnosticPage.Engine) }
    TestRow("Other modules") { go.open(DiagnosticPage.Modules) }
}

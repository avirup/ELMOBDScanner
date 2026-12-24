package com.avirup.elmobdscanner

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.avirup.elmobdscanner.vehicles.TestMode

internal val standardTests = ((1 shl LabTest.entries.size) - 1) and (1 shl LabTest.Six.ordinal).inv()
internal fun labTests(bits: Int) = LabTest.entries.filter { bits and (1 shl it.ordinal) != 0 }.toSet()

internal fun labDuration(tests: Set<LabTest>, blocks: LabBlocks?): String {
    val mixed = tests.count { it == LabTest.Trim || it == LabTest.Schedule }
    val trials = 1 + (if (LabTest.Count in tests) 1 else 0) +
        (if (LabTest.Group in tests) (if (LabTest.Count in tests) 4 else 3) else 0) + (if (LabTest.Six in tests) 1 else 0) +
        (if (LabTest.Blocks in tests && blocks != null) 1 + blocks.timed.size else 0) + (if (LabTest.Timing in tests) 6 else 0)
    val length = trials * 8 + (if (mixed > 0) (mixed + 1) * MIXED_SECONDS else 0)
    return "${length / 60}m ${length % 60}s"
}

internal fun AdapterLink.identityLabel(): String = when {
    match == null -> "Vehicle not identified"
    match?.identity is VehicleIdentity.Vin -> "Vehicle identified by VIN"
    else -> "Provisional vehicle · this connection only"
}

// What the driver should know before Start. Text only. Nothing here can send a request.
internal class Briefing(val purpose: String, val target: String, val needs: String,
                        val saves: String, val ends: String, val skips: String)

private const val PARKED = "Park outdoors in neutral with the parking brake set. Keep the ignition on and stay parked until the test ends."
private const val IDLING = "$PARKED Keep the engine idling and the app open."
private const val RAW = "Raw replies, which can include identifiers, stay on this phone until you export them."

internal fun briefing(link: AdapterLink, setup: TestSetup): Briefing {
    val connected = listOf(link.selected?.label, link.protocol).filter { !it.isNullOrBlank() }.joinToString(" · ")
    val target = if (link.active && link.ecuResponding) connected + "\n" + link.identityLabel() else "Not connected"
    val vehicle = link.diagnostics
    val untilDone = "Ends by itself. It also stops if speed is missing or the car moves. Stopping early keeps a partial result."
    return when (setup.action) {
        TestAction.FaultScan -> Briefing("Reads stored, pending and permanent codes, readiness, freeze frames and advertised readings.",
            target, PARKED, "One fault scan. $RAW", untilDone,
            "Codes are never cleared. The guided session does not change.")
        TestAction.Before -> Briefing("Reads faults, adapter details, VIN, calibration and advertised readings before the drive.",
            target, PARKED, "One scan as the baseline for the after-drive comparison. $RAW", untilDone,
            "Codes are never cleared." + if (vehicle.cycle != null) " A completed scan starts a new sequence. Existing files are kept." else "")
        TestAction.After -> Briefing("Repeats the parked scan and compares faults, readiness and voltage with the baseline.",
            target, PARKED, "One scan linked to the before-drive scan and the drive. $RAW", untilDone,
            "Codes are never cleared. A missing reply is reported as missing, not as a cleared fault.")
        TestAction.GuidedDrive -> Briefing("Records supported readings, adapter voltage and any additional readings verified before the drive.",
            target, "Start while parked and do not use the phone while driving. Dashboard and Live data pause until you stop.",
            "One drive recording. $RAW",
            "Records until you stop here or from the notification. A lost connection ends the drive and keeps what was saved.",
            "Dashboard choices and ordinary sensor settings are not used.")
        TestAction.Rediscover -> Briefing("Reads the protocol, responding ECUs and supported readings again.", target, PARKED,
            "Replaces the last saved discovery after a successful scan. Recordings are not changed.",
            "Ends after the last support reply.", "No fault or manufacturer requests.")
        TestAction.ReadingSurvey, TestAction.EmissionsSurvey, TestAction.IdentitySurvey -> {
            val survey = requireNotNull(setup.action.survey)
            Briefing(survey.detail, target, PARKED, "One parked recording. " +
                if (survey.private) "The replies identify the car. They are hidden on screen and in the report, and you can leave them out of an export." else RAW,
                "$untilDone The limit is 10 min.", "Only items the car advertises are requested. No manufacturer requests." +
                    if (survey.needsCan && link.match?.protocol !in canProtocols) " This survey needs a CAN connection." else "")
        }
        TestAction.Benchmark -> Briefing("Measures how fast RPM and paired readings arrive, for up to 30 seconds.", target, PARKED,
            "One timing result. $RAW", untilDone,
            "Periodic speed checks use test time and are excluded from sample counts. Polling settings do not change.")
        TestAction.PollingTests -> Briefing("Runs the selected polling tests · " + labDuration(setup.tests,setup.blocks), target, IDLING,
            "The export contains raw ECU replies and may include the calibration ID.",
            "$untilDone Reconnect after any interruption.", "Test settings are temporary and polling settings do not change." +
                if (LabTest.Blocks in setup.tests && setup.blocks == null) " Manufacturer blocks are skipped, because no vehicle file may be used for this car yet." else "")
        TestAction.Verify -> Briefing("Checks the current standard polling schedule with RPM, speed and MAP prioritized.", target, IDLING,
            "Readings per second and longest gaps. $RAW", "Runs for 30 seconds. $untilDone",
            "Failed groups can fall back during the test. No settings are promoted.")
        TestAction.Optimize -> Briefing("Tests grouping, response count, addressing and adapter timing.", target, IDLING,
            "Validated settings replace this pairing’s previous results. $RAW",
            "Allow several minutes including two 30-second mixed runs. $untilDone Reconnect if a request stalls.",
            "Each timing trial restores defaults before the next one.")
        TestAction.VehicleTest -> testBriefing(setup.plan, target, untilDone)
        TestAction.LongGroups -> Briefing("Tests groups of four to six readings.", target,
            "$IDLING Skip this test if your adapter has already stalled on long requests.",
            "Validated settings replace this pairing’s previous results. $RAW",
            "Each candidate must pass two 30-second mixed runs. $untilDone Reconnect if a request stalls.",
            "Failed candidates keep the previous settings.")
    }
}

private fun testBriefing(plan: FrozenTest?, target: String, untilDone: String): Briefing {
    if (plan == null) return Briefing("Reads blocks listed in a vehicle file.", target, "", "", "", "")
    val minutes = "${plan.limitMs / 60_000} min"
    val saved = "$RAW " + if (plan.private) "Some of these reads can identify the car. They are hidden on screen and in reports, and you can leave them out of an export." else ""
    return Briefing(when {
        plan.check -> "Reads one block to confirm that this file suits your car."
        plan.mode == TestMode.Once -> "Reads each block" + if (plan.repeat == 1) " once." else " ${plan.repeat} times."
        plan.mode == TestMode.Compare -> "Reads each block between standard readings and compares the values."
        plan.mode == TestMode.Markers -> "Repeats the blocks while you mark events, such as switching the lights on."
        else -> "Records standard readings with the blocks between them."
    }, target + "\n" + plan.file.name + " · version ${plan.file.version} · " + plan.levelText,
        if (plan.drive) "Start while parked and do not use the phone while driving. Dashboard and Live data pause until you stop."
            else if (plan.mode == TestMode.Compare) "$PARKED Let the engine idle if you want to compare engine values." else PARKED,
        saved.trim(), when {
            plan.drive -> "Records until you stop here or from the notification. If the car no longer matches, only standard readings continue. A lost connection ends the drive and keeps what was saved."
            plan.mode == TestMode.Markers -> "Records until you stop, for up to $minutes. It also stops if speed is missing or the car moves."
            else -> "$untilDone The limit is $minutes."
        }, "Values stay experimental. Dashboard and polling settings do not change.")
}

@Composable
private fun Section(title: String, text: String) {
    if (text.isBlank()) return
    Column {
        Text(title, color = colors.primary, style = MaterialTheme.typography.labelMedium)
        Text(text.trim())
    }
}

@Composable
internal fun Preflight(link: AdapterLink, action: TestAction, tests: Set<LabTest>, draft: TestDraft?,
                       candidates: MutableState<Boolean>,
                       close: () -> Unit, started: () -> Unit) {
    val context = LocalContext.current
    // Phone streams start off for every drive and never copy the ordinary settings.
    var gps by rememberSaveable(action) { mutableStateOf(false) }
    var accel by rememberSaveable(action) { mutableStateOf(false) }
    var gyro by rememberSaveable(action) { mutableStateOf(false) }
    var denied by rememberSaveable(action) { mutableStateOf(false) }
    // Fixed when the confirmation opens. Start uses exactly this plan, or refuses if the car has changed.
    val vehicle = link.vehicles.vehicle
    val plan = remember(action, draft, vehicle == null) { if (action == TestAction.VehicleTest) vehicle?.let { draft?.freeze(it) } else null }
    val blocks = remember(action, tests, vehicle == null) {
        if (action == TestAction.PollingTests && LabTest.Blocks in tests) LabBlocks.of(vehicle) else null
    }
    val setup = TestSetup(action, candidates.value, DiagnosticStreams(gps, accel, gyro), tests, blocks, plan)
    fun start() {
        // A refusal leaves the confirmation open with its reason.
        if (link.diagnostics.start(setup) !is Admission.Denied) {
            close()
            started()
        }
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        gps = it[Manifest.permission.ACCESS_FINE_LOCATION] == true
        denied = !gps
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { start() }
    val refusal = link.diagnostics.refusal(setup)
    val info = briefing(link, setup)
    AlertDialog(onDismissRequest = close, title = { Text(setup.title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (refusal != null) Text("Cannot start yet · " + refusal.message, color = colors.error)
            Text(info.purpose)
            (setup.plan?.sends() ?: setup.blocks?.sends())?.let { Section("Requests from the vehicle file", it) }
            if (action == TestAction.Before) {
                ToggleRow("Also check unadvertised standard PIDs", candidates.value, true) { candidates.value = it }
                if (candidates.value) Text("Tests Mode 01 through PID 64 hex. Repeated valid replies can be logged during the diagnostic drive. Allow additional time.")
            }
            if (setup.drive) {
                Text("Optional phone data for this drive", color = colors.primary, style = MaterialTheme.typography.labelMedium)
                ToggleRow("GPS location", gps, true) {
                    if (it) location.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION))
                    else gps = false
                }
                if (denied) Text("Precise location permission is required. GPS is off.", color = colors.error)
                ToggleRow("Accelerometer · 100 Hz", accel, true) { accel = it }
                ToggleRow("Gyroscope · 100 Hz", gyro, true) { gyro = it }
            }
            Section("Before you start", info.needs)
            Section("Vehicle", info.target)
            Section("When it stops", info.ends)
            Section("What is saved", info.saves)
            setup.plan?.let { plan ->
                Section("Skipped", plan.skipped.joinToString("\n") { it.label + " · " + it.reason })
                Section("Safety checks", plan.safeguards)
            }
            Section("Not included", info.skips)
        }
    }, confirmButton = {
        TextButton(enabled = refusal == null, onClick = {
            if (setup.drive && Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            else start()
        }) { Text("Parked · Start") }
    }, dismissButton = { TextButton(onClick = close) { Text("Close") } })
}

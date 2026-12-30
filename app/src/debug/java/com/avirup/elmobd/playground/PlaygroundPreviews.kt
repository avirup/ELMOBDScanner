package com.avirup.elmobd.playground

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.engine.Block
import com.avirup.elmobd.engine.BlockRecording
import com.avirup.elmobd.engine.BlockScanView
import com.avirup.elmobd.engine.CandidateValues
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.HiddenResult
import com.avirup.elmobd.engine.HiddenScore
import com.avirup.elmobd.engine.HiddenValue
import com.avirup.elmobd.engine.LiveBlock
import com.avirup.elmobd.engine.MapBlock
import com.avirup.elmobd.engine.MapEcu
import com.avirup.elmobd.engine.Level
import com.avirup.elmobd.engine.MapReading
import com.avirup.elmobd.engine.PlannedRun
import com.avirup.elmobd.engine.PlannedStep
import com.avirup.elmobd.engine.PlaygroundPhase
import com.avirup.elmobd.engine.PlaygroundState
import com.avirup.elmobd.engine.RecordedReply
import com.avirup.elmobd.engine.RecordedRequest
import com.avirup.elmobd.engine.RecordingHeader
import com.avirup.elmobd.engine.SealedAnswer
import com.avirup.elmobd.engine.SealedResult
import com.avirup.elmobd.engine.StepPhase
import com.avirup.elmobd.engine.StepView
import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.engine.TripOutcome
import com.avirup.elmobd.engine.profiles
import com.avirup.elmobd.ui.design.ScannerTheme
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.CheckKind
import com.avirup.elmobd.vehicles.CheckResult
import com.avirup.elmobd.vehicles.Condition
import com.avirup.elmobd.vehicles.Expectation
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.FoundBlock
import com.avirup.elmobd.vehicles.FoundValue
import com.avirup.elmobd.vehicles.GuidedTest
import com.avirup.elmobd.vehicles.HiddenRun
import com.avirup.elmobd.vehicles.IdSet
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.Outcome
import com.avirup.elmobd.vehicles.PlaygroundActions
import com.avirup.elmobd.vehicles.Reply
import com.avirup.elmobd.vehicles.SearchEnd
import com.avirup.elmobd.vehicles.StepKind
import com.avirup.elmobd.vehicles.TestStep
import com.avirup.elmobd.vehicles.ValuePlace
import kotlin.math.sin
import kotlinx.coroutines.runBlocking

private fun value(id: String, name: String) = Measurement(id, name, width = 8, unit = "x")
private val engine = MapEcu("7E8", "Engine", main = true, answered = true, complete = false,
    readings = listOf(
        MapReading(RequestItem.standard(0x05), listOf(value("engine.coolant", "Coolant temperature")), Source.Connection),
        MapReading(RequestItem.standard(0x2F), listOf(value("fuel.level", "Fuel level")), Source.VehicleFile),
        MapReading(RequestItem.standard(0x24), emptyList(), Source.Connection)),
    blocks = listOf(MapBlock(RequestItem(0x21, 1), 38, listOf(value("engine.checked", "Engine speed")), listOf(value("engine.idle", "Idle speed target")))))
private val gearbox = MapEcu("7E9", null, main = false, answered = false, complete = true, readings = emptyList(), blocks = emptyList())

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun HomePreview() = ScannerTheme { PlaygroundHome("My car", true, CarMap(listOf(engine, gearbox)), 3, searches, 3, {}, {}) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun EcuPreview() = ScannerTheme { CarMapScreen(engine, true) {} }

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun EmptyPreview() = ScannerTheme { PlaygroundHome("My car", false, CarMap(emptyList()), 0, emptyList(), 1, {}, {}) {} }

private val searches = listOf(BlockSearch("7E8", 0x21, listOf(FoundBlock("2101", 38), FoundBlock("2102", 6)), IdSet.of(listOf(3)), IdSet.of(0..255), SearchEnd.Complete),
    BlockSearch("7E8", 0x22, tried = IdSet.of(0..0x1A3F), at = 0x1A40), BlockSearch("7E9", 0x21, tried = IdSet.of(0..2), end = SearchEnd.NotOffered))

@Composable
private fun Scan(state: PlaygroundState, problem: String? = null) = ScannerTheme { BlockScanPage(state, searches, mapOf("7E8/34" to 58_784), mapOf("7E8" to "Engine ECU"), problem, null, {}, {}, {}) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 900, fontScale = 1.5f)
@Composable
private fun CheckPreview() = ScannerTheme { BlockCheckPage(searches[1], "Engine ECU", null, {}) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun ScanPreview() = Scan(PlaygroundState(opened = true), "Connect to this car first.")

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun ScanningPreview() = Scan(PlaygroundState(PlaygroundPhase.Scanning, opened = true, ready = true, scan = BlockScanView("7E8", 0x22, 6_720, 65_504, 14, 9_800_000, "221A40")))

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun CarsPreview() = ScannerTheme {
    CarsScreen(listOf(CarRecord("one", name = "My car"), CarRecord("two", name = "Second car")), emptyList(), emptyList(), "one", "two", {}) {}
}

private val blocks = listOf(1, 2).map { Block(Protocol.Can11Fast, "7E8", RequestItem(0x21, it), 38) }
private val bytes = mapOf(blocks[0] to LiveBlock(List(38) { it * 7 % 256 }, TripOutcome.Value, setOf(3, 4, 9, 17, 30), setOf(4, 17)))

@Composable
private fun Watch(state: PlaygroundState, moving: Boolean = false) = ScannerTheme {
    WatchPage(state, blocks, setOf(blocks[0].mark), bytes, mapOf("7E8" to "Engine ECU"), "", moving, null, {}, { _, _ -> }, {}, {}, {})
}

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun WatchPreview() = Watch(PlaygroundState(PlaygroundPhase.Watching, opened = true, ready = true, blocks = blocks))

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun MovingPreview() = Watch(PlaygroundState(PlaygroundPhase.Recording, opened = true, ready = true, blocks = blocks,
    label = "City drive", elapsed = 83_000), moving = true)

private val recording = BlockRecording(RecordingHeader("one", null, "My car", "Idle, then rev", 1_700_000_000_000, "7E8"), 125_000, TripEnd.Lost, 1,
    listOf(RecordedRequest("7E8", "2101", 340, 2), RecordedRequest("7E8", "010C", 351, 0)))

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun RecordingsPreview() = ScannerTheme { RecordingList(listOf(recording), null, {}) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun RecordingPreview() = ScannerTheme { RecordingPage(recording, null, {}, {}, {}) {} }

@Preview(widthDp = 360, heightDp = 1200)
@Preview(widthDp = 320, heightDp = 1200, fontScale = 1.5f)
@Composable
private fun RecordedPreview() = ScannerTheme {
    val request = RecordedRequest("7E8", "2101", 300, 0)
    RecordedPage(request, "Idle, then rev", checkNotNull(recorded(studied.replies.first(), request))) {}
}

// Engine speed in the first two bytes, a switch and a counter.
private val studied by lazy {
    val replies = (0 until 300).flatMap { i ->
        val rpm = (4 * (1_800 + 900 * sin(i / 9.0))).toInt()
        listOf(RecordedReply(1, i * 400L, i * 400L + 90, "7E8", "2101", TripOutcome.Value, listOf(rpm / 256, rpm % 256, i / 40 % 2, i % 200)),
            RecordedReply(1, i * 400L + 100, i * 400L + 190, "7E8", "010C", TripOutcome.Value, listOf(rpm / 256, rpm % 256)))
    }
    Studied(runBlocking { profiles(CandidateValues.of(listOf(replies))) }, listOf(replies), setOf("7E8" to "2101"))
}

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun ValuesPreview() = ScannerTheme { ValueList(studied, {}) {} }

@Preview(widthDp = 360, heightDp = 1200)
@Preview(widthDp = 320, heightDp = 1200, fontScale = 1.5f)
@Composable
private fun ValuePreview() = ScannerTheme { ValueScreen(studied.profiles.values.first { it.follows.isNotEmpty() }) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun HiddenPreview() = ScannerTheme {
    val place = ValuePlace("7E8", "2101", 0, 16)
    HiddenPage(listOf(HiddenValue("engine.rpm", "Engine speed", place, place, null, HiddenResult.Found),
        HiddenValue("intake.map", "Manifold absolute pressure", ValuePlace("7E8", "2101", 32, 16, true), ValuePlace("7E8", "2101", 48, 8), null, HiddenResult.OtherPlace),
        HiddenValue("vehicle.speed", "Vehicle speed", ValuePlace("7E8", "2102", 16, 8), null, null, HiddenResult.NotTested)), 2) {}
}

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun AskPreview() = ScannerTheme { AskPage("# Playground export, format 1, id 7f3a\n7E8 2101 bit=0 width=16 | Smooth | raw 3600 to 10800", 12, {}, {}) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun ReplyEntryPreview() = ScannerTheme { ReplyEntry(true, "The reply does not belong to an export of this car", {}, {}) {} }

private val blower = GuidedTest("7f3a-1", Condition.Idle, 3, listOf(TestStep(StepKind.Select, "blower", listOf("0", "1", "2")), TestStep(StepKind.Switch, "highBeam")), emptyList())
private val beam = FoundValue(ValuePlace("7E8", "2103", 43, 1), listOf(Meaning("beam", "High beam", 60, "On or off, only while standing"), Meaning("fan", "Cooling fan", 20)))

@Preview(widthDp = 360, heightDp = 900)
@Preview(widthDp = 320, heightDp = 900, fontScale = 1.5f)
@Composable
private fun ReplyPreviewPreview() = ScannerTheme {
    ReplyPreview(Reply("7f3a", listOf(beam), listOf(blower), listOf("Test 2: Step 1: \"airbag\" is not in the list of actions")), PlaygroundActions.all, {}) {}
}

private val lights = GuidedTest("7f3a-2", Condition.Idle, 5, listOf(TestStep(StepKind.Switch, "highBeam")),
    listOf(Expectation("beam", 0, CheckKind.FollowsSwitch), Expectation("fan", 0, CheckKind.Same)))
private fun passed(session: String, order: String) = CheckResult(lights.id, session, 1, order, CheckKind.FollowsSwitch, Outcome.Passed, 5, 5)
private val tested = Findings("one", listOf(beam.copy(meanings = listOf(beam.meanings[0].copy(results = listOf(passed("s1", "a"), passed("s2", "b"))), beam.meanings[1])),
    FoundValue(ValuePlace("7E8", "2104", 48, 8), listOf(Meaning("blower", "Blower speed", 60, results = listOf(CheckResult(blower.id, "s1", 1, "a", CheckKind.OnePerOption, Outcome.Mixed, 1, 3)))))),
    listOf(lights, blower), judged = listOf("s1", "s2"))
private val planned = PlannedRun(lights, blocks, (0 until 5).flatMap { round -> listOf("on", "off").map { PlannedStep(0, round, lights.steps[0], it, 0) } }, "a", 3_000, 1, 1)

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun FindingsPreview() = ScannerTheme { FindingList(tested, null, {}) {} }

@Preview(widthDp = 360, heightDp = 900)
@Preview(widthDp = 320, heightDp = 1200, fontScale = 1.5f)
@Composable
private fun FindingPreview() = ScannerTheme { FindingScreen(tested.values[0], tested, PlaygroundActions.all, true, {}, { _, _ -> }) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun OwnPreview() = ScannerTheme { OwnScreen(listOfNotNull(PlaygroundActions.own("Seat heating", listOf("off", "low", "high"))), {}, {}) {} }

@Preview(widthDp = 360, heightDp = 900)
@Preview(widthDp = 320, heightDp = 1000, fontScale = 1.5f)
@Composable
private fun TestPreview() = ScannerTheme { TestPage(lights, planned, 0, 6.0, tested, PlaygroundActions.all, null, "Connect to the car first.", {}) {} }

@Composable
private fun Step(run: PlannedRun, view: StepView) = ScannerTheme {
    StepScreen(PlaygroundState(PlaygroundPhase.Recording, opened = true, ready = true, blocks = blocks, step = view, plan = run), PlaygroundActions.all, {}) {}
}

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun AskingPreview() = Step(planned, StepView(planned.steps[0], StepPhase.Asking, 1, 10))

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun MeasuringPreview() = Step(planned, StepView(planned.steps[1], StepPhase.Measuring, 2, 10, 2_400))

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun PausedPreview() = Step(planned, StepView(planned.steps[1], StepPhase.Paused, 2, 10, problem = "The car must stand still."))

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun TypingPreview() {
    val step = TestStep(StepKind.Enter, "fuelLevel")
    val run = PlannedRun(GuidedTest("t", Condition.EngineOff, 1, listOf(step), emptyList()), blocks, listOf(PlannedStep(0, 0, step, "", 0)), "a", 3_000, 1, 1)
    Step(run, StepView(run.steps[0], StepPhase.Asking, 1, 1))
}

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun DrivingPreview() {
    val step = TestStep(StepKind.Drive, speeds = listOf(20, 40, 60))
    val run = PlannedRun(GuidedTest("t", Condition.Moving, 1, listOf(step), emptyList()), blocks, listOf(PlannedStep(0, 0, step, "", 0)), "a", 3_000, 1, 1)
    Step(run, StepView(run.steps[0], StepPhase.Measuring, 1, 1))
}

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 900, fontScale = 1.5f)
@Composable
private fun ResultPreview() = ScannerTheme { ResultScreen(tested, lights, "s2", PlaygroundActions.all, {}) {} }

private val run = HiddenRun("a1", 1, "First LLM", mapOf("7E8/2131" to "7E8/2101"), tested, rounds = 2, driverMs = 600_000)
private val answers = HiddenScore(listOf(
    SealedAnswer("intake.map", "Manifold absolute pressure", ValuePlace("7E8", "2101", 128, 16, true), SealedResult.Named, "Intake manifold pressure", Level.Likely, 1.2, "kPa"),
    SealedAnswer("engine.coolant", "Coolant temperature", ValuePlace("7E8", "2101", 200, 8), SealedResult.OtherPlace, "Coolant", Level.Idea, null, "°C"),
    SealedAnswer("lights.highBeam", "High beam", ValuePlace("7E8", "2103", 43, 1), SealedResult.Missing, null, null, null, null)), 1, 0, 3, 12)

@Preview(widthDp = 360, heightDp = 900)
@Preview(widthDp = 320, heightDp = 1000, fontScale = 1.5f)
@Composable
private fun RunsPreview() = ScannerTheme { RunList(listOf(run, run.copy(id = "a2", ended = true)), listOf(run.copy(id = "a2", ended = true) to answers), null, {}, {}, {}) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun RunPreview() = ScannerTheme { RunPage(run, null, {}, {}) {} }

@Preview(widthDp = 360, heightDp = 900)
@Preview(widthDp = 320, heightDp = 1000, fontScale = 1.5f)
@Composable
private fun AnswersPreview() = ScannerTheme { RunPage(run.copy(ended = true), answers, {}, {}) {} }

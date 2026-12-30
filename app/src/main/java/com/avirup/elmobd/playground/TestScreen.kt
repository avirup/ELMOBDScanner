package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.PlannedRun
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.Shelf
import com.avirup.elmobd.engine.TestLimits
import com.avirup.elmobd.engine.TestPlan
import com.avirup.elmobd.engine.TestPlanner
import com.avirup.elmobd.engine.orders
import com.avirup.elmobd.engine.requestRate
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.KeepScreenOn
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.car
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.ActionItem
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.GuidedTest

// One test: what it will do, then its steps, then what they showed. It has the car as long as it is open.
@Composable
internal fun TestScreen(scanner: ScannerRepository, map: CarMap?, shelf: Shelf, found: Findings, test: GuidedTest, items: List<ActionItem>, back: () -> Unit,
                        explore: (String, PlannedRun?) -> Unit) {
    val session = scanner.playground
    val state by session.state.collectAsStateWithLifecycle()
    val trip by scanner.trip.state.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val discovered by scanner.discovered.collectAsStateWithLifecycle()
    val saved by session.recordings.collectAsStateWithLifecycle()
    val all by scanner.findings.all.collectAsStateWithLifecycle()
    KeepScreenOn()

    val newest = saved.orEmpty().find { it.header.carId == shelf.car && it.header.test == test.id }?.header?.id
    // The newest recording before this run, so that only a new one opens its result.
    var before by rememberSaveable(test.id) { mutableStateOf<String?>(null) }
    var ran by rememberSaveable(test.id) { mutableStateOf(false) }
    LaunchedEffect(state.testing) {
        if (state.testing) {
            before = newest
            ran = true
        }
    }

    val protocol = (discovered.protocol as? Evidence.Known)?.value
    val offered = remember(map, protocol) { if (map == null || protocol == null) emptyList() else map.blocks(protocol) }
    val invented = shelf.run(all)?.invented.orEmpty()
    val rate = remember(saved) { saved.orEmpty().filter { it.header.carId == shelf.car }.firstNotNullOfOrNull { it.requestRate() } } ?: TestLimits.USUAL_RATE
    val orders = found.orders(test.id)
    // A result must not change the plan of a running test.
    val plan = remember(test, offered, rate, invented, orders) {
        val planner = TestPlanner(offered, rate, invented)
        when (val first = planner.plan(test, found, emptyList())) {
            is TestPlan.Refused -> first
            is TestPlan.Ready -> planner.plan(test, found, orders.take(orders.size / first.runs.size * first.runs.size).distinct())
        }
    }
    val run = (plan as? TestPlan.Ready)?.let { ready -> remember(ready) { ready.runs[orders.size % ready.runs.size] } }
    LaunchedEffect(session, state.ready, state.scanning, trip.active, trip.scanning, trip.opening, run, map != null) { if (run != null && map != null) session.watch(run.blocks) }
    DisposableEffect(session) { onDispose { session.leave() } }

    val problem = watchProblem(state, trip, connection.car is CarState.Answering, discovered.identity.complete) ?: NOT_THIS_CAR.takeIf { map == null && !state.testing } ?: (plan as? TestPlan.Refused)?.reason
    when {
        state.testing -> StepScreen(state, items, { session.confirm(it) }) { session.stop() }
        ran && newest != null && newest != before -> ResultScreen(found, test, newest, items, { ran = false }) {
            ran = false
            back()
        }
        else -> TestPage(test, run, orders.size, rate, found, items, state.message, problem, back) { if (run != null) explore(test.title(items), run) }
    }
}

@Composable
internal fun TestPage(test: GuidedTest, run: PlannedRun?, done: Int, rate: Double, found: Findings, items: List<ActionItem>, message: String?, problem: String?,
                      back: () -> Unit, start: () -> Unit) = CardPage(test.title(items), back, test.condition.label, footer = {
    problem?.let { Note(it) }
    FooterAction("Start", R.drawable.ic_record, enabled = run != null && problem == null, onClick = start)
}) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
        message?.let { Note(it, Modifier.padding(vertical = Layout.related)) }
        GlowCard {
            Text(if (done == 0) "Before you start" else "Run it again", style = MaterialTheme.typography.titleMedium)
            if (run != null) {
                StatisticsRow(listOf("Steps" to run.steps.size.toString(), "Each at least" to "${short(run.stepMs / 1000.0)} s", "Blocks" to run.blocks.size.toString()))
                for (hint in run.hints(done, items, rate)) Note(hint, Modifier.padding(top = Layout.fine))
            }
            Note("You can stop at any time. A test never counts as a trip.", Modifier.padding(top = Layout.fine))
        }
        CardTitle("What you will do")
        PlainCard {
            test.steps.forEachIndexed { index, step ->
                if (index > 0) CardDivider()
                MapRow(step.sentence(items), emptyList(), run?.steps?.count { it.step == index }?.let { "$it×" }.orEmpty())
            }
        }
        CardTitle("What should happen")
        PlainCard {
            test.expect.mapNotNull { expected -> found.meaning(expected.meaning)?.let { expected to it } }.forEachIndexed { index, (expected, pair) ->
                val (value, meaning) = pair
                if (index > 0) CardDivider()
                MapRow(meaning.name, listOf(value.place.title, "${expected.words()}: ${test.steps[expected.during].sentence(items).replaceFirstChar { it.lowercase() }}"), "")
            }
        }
    }
}

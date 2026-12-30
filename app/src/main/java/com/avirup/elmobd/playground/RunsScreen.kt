package com.avirup.elmobd.playground

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.HiddenScore
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.hiddenReport
import com.avirup.elmobd.engine.hiddenRun
import com.avirup.elmobd.engine.hiddenScore
import com.avirup.elmobd.engine.passes
import com.avirup.elmobd.engine.privateIds
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardLink
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.Field
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.TripMessage
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.historyValue
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.HiddenRun
import com.avirup.elmobd.vehicles.VehicleFile
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TOO_FEW = "Too few readings changed in the recordings of this car. Record idle, revving and a drive first."

// The second stage of the hidden readings experiment: the whole loop, with answers that stay sealed until a run ends.
// "opened" is the open run. Its pages are those of the loop, with the findings of the run.
@Composable
internal fun RunsScreen(scanner: ScannerRepository, record: CarRecord?, file: VehicleFile?, opened: String?, choose: (String?) -> Unit, back: () -> Unit,
                        go: (Part) -> Unit, share: (String, String) -> Unit) {
    val car = record?.id
    val all by scanner.findings.all.collectAsStateWithLifecycle()
    val problem by scanner.findings.problem.collectAsStateWithLifecycle()
    val saved by scanner.playground.recordings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(car) { car?.let { scanner.findings.open(it) } }
    val found = car?.let { all[it] }
    val recordings = remember(saved, car) { if (car == null) emptyList() else saved.orEmpty().of(car) }
    if (car == null || recordings.isEmpty() || found == null) {
        CardPage("Check the whole loop", back) {
            when {
                car == null -> VisitHint(R.drawable.ic_car_front, "The car is not saved", "Save this car in the garage first.")
                saved == null || found == null && problem == null -> Note("Reading…")
                recordings.isEmpty() -> VisitHint(R.drawable.ic_record, "No recording of this car", "Record idle, revving and a drive first.")
                else -> TripMessage(problem.orEmpty())
            }
        }
        return
    }
    val runs = found.hidden
    // Without the recordings that a formula is compared with, a run still shows its names.
    val scores = historyValue(runs, saved, file) {
        val ended = runs.filter { it.ended }
        if (ended.isEmpty()) emptyList<Pair<HiddenRun, HiddenScore>>() else {
            val replies = scanner.playground.replies(recordings.asReversed()).orEmpty()
            withContext(Dispatchers.Default) { ended.map { it to hiddenScore(it, file, replies) } }
        }
    }
    val run = runs.find { it.id == opened }
    BackHandler(run != null) { choose(null) }
    if (run != null) {
        RunPage(run, scores?.find { it.first.id == run.id }?.second, { choose(null) }, go) {
            scope.launch { scanner.findings.change(car) { now -> now.copy(hidden = now.hidden.map { if (it.id == run.id) it.copy(ended = true) else it }) } }
        }
        return
    }
    RunList(runs, scores.orEmpty(), failed ?: problem, back, choose, { llm ->
        scope.launch {
            val replies = scanner.playground.replies(recordings.asReversed())
            val new = replies?.let { withContext(Dispatchers.Default) { hiddenRun(UUID.randomUUID().toString().take(8), System.currentTimeMillis(), llm, car, file, it) } }
            failed = if (replies == null) "The recordings could not be read" else if (new == null) TOO_FEW else null
            if (new != null && scanner.findings.change(car) { it.copy(hidden = listOf(new) + it.hidden) }) choose(new.id)
        }
    }) {
        val text = hiddenReport(scores.orEmpty().asReversed(), scanner.cars.value?.values.orEmpty().flatMap { it.privateIds })
        if (text == null) failed = "Not shared, because the report would hold a private ID" else share("playground-experiment.txt", text)
    }
}

@Composable
internal fun RunList(runs: List<HiddenRun>, scores: List<Pair<HiddenRun, HiddenScore>>, problem: String?, back: () -> Unit, open: (String) -> Unit,
                     start: (String) -> Unit, share: () -> Unit) {
    var llm by rememberSaveable { mutableStateOf("") }
    CardPage("Check the whole loop", back, footer = { if (scores.isNotEmpty()) FooterAction("Share report", onClick = share) }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            problem?.let { TripMessage(it) }
            GlowCard {
                Text(when {
                    scores.isEmpty() -> "Can the loop find what is known?"
                    passes(scores) -> "Passed"
                    else -> "Not passed yet"
                }, style = MaterialTheme.typography.titleMedium)
                Note("It works on every car. Known readings such as coolant and throttle are hidden in an invented block, and blocks without a meaning are added. Then an LLM looks for them. It needs three runs that pass, with two different LLMs.")
            }
            CardTitle("New run")
            Field("Which LLM?", llm, hint = "Use a new chat with web search off", longest = 40, imeAction = ImeAction.Done) { llm = it }
            FooterAction("Start run", enabled = llm.isNotBlank()) { start(llm.trim()) }
            if (runs.isNotEmpty()) {
                CardTitle("Runs", runs.size.toString())
                PlainCard {
                    runs.forEachIndexed { index, run ->
                        if (index > 0) CardDivider()
                        val score = scores.find { it.first.id == run.id }?.second
                        CardLink(run.llm, when {
                            !run.ended -> "Running · ${counted(run.rounds, "round")}"
                            score == null -> "Reading…"
                            else -> "${if (score.passed) "Passed" else "Not passed"} · ${score.named} of ${score.answers.size} named"
                        }, R.drawable.ic_flask) { open(run.id) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RunPage(run: HiddenRun, score: HiddenScore?, back: () -> Unit, go: (Part) -> Unit, end: () -> Unit) {
    var ending by rememberSaveable { mutableStateOf(false) }
    CardPage(run.llm, back, if (run.ended) "Finished" else "Answers are sealed", footer = {
        if (!run.ended) FooterAction("Open the answers", enabled = run.rounds > 0) { ending = true }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            if (!run.ended) {
                GlowCard {
                    StatisticsRow(listOf("Rounds" to "${run.rounds} of ${HiddenScore.ROUNDS}", "Your time" to "${(run.driverMs + 30_000) / 60_000} min", "Meanings" to run.found.values.sumOf { it.meanings.size }.toString()))
                    Note("One round is an export, its reply and the tests. The pages below know nothing of your other findings.")
                }
                CardTitle("The loop")
                PlainCard {
                    CardLink("Ask an LLM", "Without the hidden readings and the vehicle file", R.drawable.ic_route) { go(Part.Ask) }
                    CardDivider()
                    CardLink("Read a reply", "Paste, open or share it to this app", R.drawable.ic_download) { go(Part.Reply) }
                    CardDivider()
                    CardLink("Findings and tests", "Run the tests that the reply suggests", R.drawable.ic_flask) { go(Part.Findings) }
                }
            } else if (score == null) Note("Reading…")
            else {
                GlowCard {
                    Text(if (score.passed) "Passed" else "Not passed", style = MaterialTheme.typography.titleMedium)
                    StatisticsRow(listOf("Named" to "${score.named} of ${score.answers.size}", "Proved" to score.proved.toString(), "Rounds" to score.rounds.toString()))
                    Note("Wrong but Possible: ${score.wrongPossible}. Wrong but Likely: ${score.wrongLikely}. Your time: ${score.minutes} min.")
                    Note("It passes with ${score.needed} right names in at most ${HiddenScore.ROUNDS} rounds, and nothing wrong at Likely.")
                }
                CardTitle("Hidden values", score.answers.size.toString())
                PlainCard {
                    score.answers.forEachIndexed { index, answer ->
                        if (index > 0) CardDivider()
                        MapRow(answer.name, answer.words(), answer.result.label)
                    }
                }
            }
        }
    }
    if (ending) AlertDialog(onDismissRequest = { ending = false }, title = { Text("End this run?") },
        text = { Text("The answers are shown, and no further round is possible.") },
        confirmButton = { TextButton({ ending = false; end() }) { Text("Open the answers") } },
        dismissButton = { TextButton({ ending = false }) { Text("Cancel") } })
}

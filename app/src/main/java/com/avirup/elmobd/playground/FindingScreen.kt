package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.Level
import com.avirup.elmobd.engine.Score
import com.avirup.elmobd.ui.Action
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardLink
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.Field
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.ActionItem
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.FoundValue
import com.avirup.elmobd.vehicles.Meaning
import com.avirup.elmobd.vehicles.PlaygroundActions

// All meanings of one value, each with the reasons for its score. "promotable" is false in the experiment.
@Composable
internal fun FindingScreen(value: FoundValue, found: Findings, items: List<ActionItem>, promotable: Boolean, back: () -> Unit,
                           promote: (String, Boolean) -> Unit, open: (String) -> Unit) = CardPage(value.place.title, back, "ECU ${value.place.ecu}") {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset), verticalArrangement = Arrangement.spacedBy(Layout.related)) {
        for ((meaning, score) in value.ranked()) MeaningCard(meaning, score, promotable) { promote(meaning.id, it) }
        val ids = value.meanings.map { it.id }
        val tests = found.tests.filter { test -> test.expect.any { it.meaning in ids } }
        if (tests.isNotEmpty()) {
            CardTitle("Tests of this value", tests.size.toString())
            PlainCard {
                tests.forEachIndexed { index, test ->
                    if (index > 0) CardDivider()
                    CardLink(test.title(items), "${test.condition.label} · ${test.state(found)}", R.drawable.ic_flask) { open(test.id) }
                }
            }
        }
    }
}

@Composable
private fun MeaningCard(meaning: Meaning, score: Score, promotable: Boolean, promote: (Boolean) -> Unit) = GlowCard {
    Text(meaning.name, style = MaterialTheme.typography.titleMedium)
    ScoreBar(score, Modifier.padding(vertical = Layout.related))
    for (reason in score.reasons) Note(reason)
    score.next?.let { Note("Would raise it: ${it.replaceFirstChar(Char::lowercase)}", Modifier.padding(top = Layout.fine)) }
    Note(meaning.source, Modifier.padding(top = Layout.related))
    if (meaning.why.isNotBlank()) Note(meaning.why)
    meaning.formula?.let { Note("Formula: $it") }
    if (meaning.states.isNotEmpty()) Note(meaning.states.entries.joinToString { "${it.key} = ${it.value}" })
    if (!promotable) return@GlowCard
    if (meaning.promoted) {
        if (score.level != Level.Known) Note("A later test contradicts it, so it is no longer Known.", Modifier.padding(top = Layout.related))
        Action("Undo promotion", Modifier.fillMaxWidth().padding(top = Layout.gap), secondary = true) { promote(false) }
    } else if (score.level == Level.Likely) {
        Action("Promote to Known", Modifier.fillMaxWidth().padding(top = Layout.gap), secondary = true) { promote(true) }
        Note("Only in the Playground. Live data, the dashboard and trips do not change.", Modifier.padding(top = Layout.fine))
    }
}

// The driver may add what an LLM may not: things that are only in this car.
@Composable
internal fun OwnScreen(own: List<ActionItem>, back: () -> Unit, add: (ActionItem) -> Unit, remove: (ActionItem) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var options by rememberSaveable { mutableStateOf("") }
    val item = PlaygroundActions.own(name, options.split(",").map { it.trim() }.filter { it.isNotEmpty() })
    val taken = item != null && PlaygroundActions.all.any { it.name.equals(item.name, ignoreCase = true) || it.id == item.id }
    CardPage("Your own actions", back, footer = {
        FooterAction("Add", R.drawable.ic_plus, enabled = item != null && !taken) {
            if (item != null) add(item)
            name = ""
            options = ""
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset), verticalArrangement = Arrangement.spacedBy(Layout.gap)) {
            Note("Only things that you can use safely while the car stands. The LLM learns about them with the next export.")
            Field("What is it?", name, hint = "For example: rear fog light", error = "The app lists this already".takeIf { taken }, longest = 40) { name = it }
            Field("Its settings", options, hint = "Leave it empty for on and off. Otherwise two or more, such as: low, high", imeAction = ImeAction.Done) { options = it }
            if (own.isNotEmpty()) {
                CardTitle("Added", own.size.toString())
                for (one in own) GlowCard {
                    Text(one.name, style = MaterialTheme.typography.titleMedium)
                    Note(if (one.options.isEmpty()) "On and off" else one.options.joinToString())
                    Action("Remove", Modifier.fillMaxWidth().padding(top = Layout.related), secondary = true, icon = R.drawable.ic_trash) { remove(one) }
                }
            }
        }
    }
}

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
import androidx.compose.ui.Modifier
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.score
import com.avirup.elmobd.engine.words
import com.avirup.elmobd.ui.Action
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.ActionItem
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.GuidedTest

// What one run of a test showed. "recording" is its session.
@Composable
internal fun ResultScreen(found: Findings, test: GuidedTest, recording: String, items: List<ActionItem>, again: () -> Unit, back: () -> Unit) =
    CardPage("Result", back, test.title(items), footer = {
        Column {
            Action("Run it again", Modifier.fillMaxWidth().padding(top = Layout.gap), secondary = true, onClick = again)
            FooterAction("Done", onClick = back)
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset), verticalArrangement = Arrangement.spacedBy(Layout.related)) {
            if (recording !in found.judged) {
                Note("Comparing the steps with what was read…")
                return@Column
            }
            val shown = test.expect.map { it.meaning }.distinct().mapNotNull { found.meaning(it) }
                .map { (value, meaning) -> Triple(value, meaning, meaning.results.filter { it.session == recording }) }.filter { it.third.isNotEmpty() }
            if (shown.isEmpty()) VisitHint(R.drawable.ic_info, "Nothing to judge", "The test ended too early, or its block did not answer. No score changed.")
            for ((value, meaning, results) in shown) GlowCard {
                Text(meaning.name, style = MaterialTheme.typography.titleMedium)
                Note(value.place.title)
                for (result in results) {
                    Text(result.outcome.label, Modifier.padding(top = Layout.related), style = MaterialTheme.typography.titleSmall)
                    Note(result.words)
                    if (result.rivals.isNotEmpty() || result.readings.isNotEmpty())
                        Note("The same did: ${(result.readings + result.rivals.take(3).map { it.title }).joinToString()}${if (result.rivals.size > 3) " and ${result.rivals.size - 3} more" else ""}")
                }
                val score = score(meaning, value)
                ScoreBar(score, Modifier.padding(top = Layout.gap))
                score.next?.let { Note("Would raise it: ${it.replaceFirstChar(Char::lowercase)}", Modifier.padding(top = Layout.fine)) }
            }
        }
    }

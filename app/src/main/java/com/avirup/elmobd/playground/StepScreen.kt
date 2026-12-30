package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.PlaygroundPhase
import com.avirup.elmobd.engine.PlaygroundState
import com.avirup.elmobd.engine.StepPhase
import com.avirup.elmobd.ui.Action
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.Field
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.number
import com.avirup.elmobd.vehicles.ActionItem
import com.avirup.elmobd.vehicles.Condition
import com.avirup.elmobd.vehicles.StepKind

private val byHand = setOf(StepKind.Switch, StepKind.Select, StepKind.Change, StepKind.Enter)

// One screen for every kind of step. On the move it shows nothing to tap except Stop.
@Composable
internal fun StepScreen(state: PlaygroundState, items: List<ActionItem>, confirm: (Double?) -> Unit, stop: () -> Unit) {
    val view = state.step ?: return
    val plan = state.plan ?: return
    val step = view.planned
    var typed by rememberSaveable(view.number) { mutableStateOf("") }
    val moving = plan.test.condition == Condition.Moving
    val asking = step != null && view.phase == StepPhase.Asking && step.what.kind in byHand
    val item = items.find { it.id == step?.what?.item }
    val value = typed.number()
    val fits = value != null && (item?.min == null || value >= item.min!!) && (item?.max == null || value <= item.max!!)
    val entering = asking && step?.what?.kind == StepKind.Enter
    CardPage(plan.test.title(items), null, "${plan.test.condition.label} · step ${view.number} of ${view.total}", footer = {
        if (moving) FooterAction("Stop", enabled = state.phase != PlaygroundPhase.Saving, onClick = stop)
        else {
            if (asking) FooterAction(if (entering) "Save" else "Done", R.drawable.ic_check, enabled = !entering || fits) { confirm(value.takeIf { entering }) }
            Action("Stop test", Modifier.fillMaxWidth().padding(bottom = Layout.gap), secondary = true, enabled = state.phase != PlaygroundPhase.Saving, onClick = stop)
        }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            val status = when {
                state.phase == PlaygroundPhase.Saving -> "Saving…"
                state.phase == PlaygroundPhase.Starting -> "Starting…"
                view.phase == StepPhase.Paused -> "Paused. ${view.problem.orEmpty()} The step starts again after that."
                view.phase == StepPhase.Measuring -> if (moving) "Measuring. Nothing to do." else "Measuring. Leave it like this."
                asking -> if (entering) "Then save it" else "Tap Done when it is done"
                else -> "The app sees by itself when it is reached"
            }
            StepCard(step?.instruction(items) ?: "That was all", status, view.left)
            if (entering) Field(item?.name ?: "Value", typed, Modifier.padding(top = Layout.inset), unit = item?.unit,
                error = "Expected ${short(item?.min ?: 0.0)} to ${short(item?.max ?: 0.0)}".takeIf { value != null && !fits },
                keyboard = KeyboardType.Decimal, longest = 12, imeAction = ImeAction.Done) { typed = it }
            countdown(state)?.let { Note(it, Modifier.padding(top = Layout.inset)) }
        }
    }
}

package com.avirup.elmobd.playground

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import com.avirup.elmobd.engine.FullCheck
import com.avirup.elmobd.engine.idCount
import com.avirup.elmobd.engine.toAsk
import com.avirup.elmobd.engine.usualScanMs
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.Field
import com.avirup.elmobd.ui.FooterAction
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.Tick
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.whole
import com.avirup.elmobd.vehicles.BlockSearch

// Every block number of one service. It starts with what the last check left, so a stopped one goes on with one tap.
@Composable
internal fun BlockCheckPage(search: BlockSearch, ecu: String, problem: String?, back: () -> Unit, start: (FullCheck) -> Unit) {
    var text by rememberSaveable { mutableStateOf(if (search.at == 0) "" else search.number(search.at)) }
    var again by rememberSaveable { mutableStateOf(search.again) }
    val from = startNumber(text, search.service)
    val check = from?.let { FullCheck(it, again) }
    val count = remember(search, check) { check?.let { search.toAsk(it) } }
    val rest = remember(search) { search.toAsk(FullCheck(0)) }
    CardPage("Service %02X".format(search.service), back, ecu, footer = {
        problem?.let { Note(it) }
        FooterAction(if (again) "Check everything again" else "Check all the rest", enabled = problem == null && check != null && count != 0) { check?.let(start) }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            GlowCard {
                StatisticsRow(listOf("Blocks" to search.blocks.size.toString(), "Tried" to whole(search.tried.size), "Not tried" to whole(rest)))
                Note("Of ${whole(idCount(search.service))} numbers. Those that can hold the VIN are left out.")
            }
            Field("Start at", text, Modifier.fillMaxWidth().padding(top = Layout.gap), hint = "${search.number(0)}, the first one",
                error = if (from == null) "Use up to ${search.digits} characters, 0 to 9 and A to F" else null, longest = 8, imeAction = ImeAction.Done) { text = it }
            Tick("Check again what was already tried", again, Modifier.fillMaxWidth().padding(vertical = Layout.related),
                note = "Blocks that were found stay, also if they do not answer this time") { again = it }
            if (count != null) GlowCard {
                Text(when {
                    count > 0 -> "${whole(count)} to try, about ${left(usualScanMs(count))}"
                    rest > 0 -> "Everything from here on was already tried"
                    else -> "Everything was already tried"
                }, style = MaterialTheme.typography.titleMedium)
                Note("It goes from the start number to the last one. You can stop at any time, and go on another day.", Modifier.padding(top = Layout.fine))
                if (usualScanMs(count) > LONG) Note("Keep the app open and the car standing. With the engine off, a long check drains the battery. Never let the engine run indoors.", Modifier.padding(top = Layout.fine))
            }
        }
    }
}

private const val LONG = 20 * 60_000L

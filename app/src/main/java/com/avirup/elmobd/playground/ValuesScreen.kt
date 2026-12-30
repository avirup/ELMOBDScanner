package com.avirup.elmobd.playground

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.BlockRecording
import com.avirup.elmobd.engine.CandidateValues
import com.avirup.elmobd.engine.HiddenResult
import com.avirup.elmobd.engine.HiddenValue
import com.avirup.elmobd.engine.PlaygroundSession
import com.avirup.elmobd.engine.Profiles
import com.avirup.elmobd.engine.RecordedReply
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.Shelf
import com.avirup.elmobd.engine.hiddenCheck
import com.avirup.elmobd.engine.profiles
import com.avirup.elmobd.engine.tells
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.ListCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.TripMessage
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.historyValue
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// More would take too long, and the newest ones say the most.
private const val NEWEST = 8

// Tells a finished search without a result from one that still runs.
private class Loaded(val studied: Studied?)

// What the recordings of one car say.
internal class Studied(val profiles: Profiles, val replies: List<List<RecordedReply>>, val recorded: Set<Pair<String, String>>) {
    val recordings get() = replies.size
}

internal suspend fun study(session: PlaygroundSession, recordings: List<BlockRecording>, shelf: Shelf): Studied? {
    // The oldest first, so that the lines end with the newest.
    val replies = shelf.recordings(session, recordings.asReversed()) ?: return null
    return withContext(Dispatchers.Default) {
        Studied(profiles(CandidateValues.of(replies)), replies,
            recordings.flatMap { it.requests }.filter { it.answers > 0 }.map { it.ecu to it.wire }.toSet())
    }
}

internal fun List<BlockRecording>.of(car: String) = filter { it.header.carId == car }.take(NEWEST)

// Works on saved recordings, so it needs no connection. Shows a page of its own until they are compared.
@Composable
internal fun WithStudy(scanner: ScannerRepository, shelf: Shelf?, title: String, back: () -> Unit, content: @Composable (Shelf, Studied) -> Unit) {
    val car = shelf?.car
    val saved by scanner.playground.recordings.collectAsStateWithLifecycle()
    val used = remember(saved, car) { if (car == null) emptyList() else saved.orEmpty().of(car) }
    if (shelf == null || saved == null || used.isEmpty()) {
        CardPage(title, back) {
            when {
                saved == null -> Note("Reading…")
                car == null -> VisitHint(R.drawable.ic_car_front, "The car is not saved", "Values belong to a saved car. Save this one in the garage first.")
                else -> VisitHint(R.drawable.ic_record, "No recording of this car", "Open Watch blocks and record what changes: idle, revving, and a drive.")
            }
        }
        return
    }
    val result = historyValue(used.map { it.header.id }, shelf) { Loaded(study(scanner.playground, used, shelf)) }
    val studied = result?.studied
    if (studied != null) content(shelf, studied)
    else CardPage(title, back) {
        if (result == null) Note("Comparing ${counted(used.size, "recording")}…") else TripMessage("The recordings could not be read.")
    }
}

// "hidden" opens the check of the method instead.
@Composable
internal fun ValuesScreen(scanner: ScannerRepository, shelf: Shelf?, file: VehicleFile?, hidden: Boolean, back: () -> Unit) =
    WithStudy(scanner, shelf, if (hidden) "Check the method" else "Values", back) { place, studied ->
        if (hidden) {
            val found = remember(studied, file) { hiddenCheck(file, studied.profiles, studied.recorded) }
            HiddenPage(found, studied.recordings, back)
        } else {
            var opened by rememberSaveable { mutableStateOf<String?>(null) }
            val list = rememberLazyListState()
            val profile = studied.profiles.values.find { it.value.place.toString() == opened }
            BackHandler(profile != null) { opened = null }
            val findings by scanner.findings.all.collectAsStateWithLifecycle()
            val meant = profile?.let { place.of(findings)?.values?.find { value -> value.place in it.value.places && value.meanings.isNotEmpty() } }
            if (profile != null) ValueScreen(profile, meant) { opened = null }
            else ValueList(studied, back, list) { opened = it }
        }
    }

@Composable
internal fun ValueList(studied: Studied, back: () -> Unit, list: LazyListState = rememberLazyListState(), open: (String) -> Unit) {
    val profiles = studied.profiles
    val groups = remember(studied) { profiles.values.groupBy { it.group }.toSortedMap() }
    CardPage("Values", back, "From ${counted(studied.recordings, "recording")}") {
        LazyColumn(Modifier.weight(1f), list, contentPadding = PaddingValues(bottom = Layout.inset)) {
            item {
                GlowCard {
                    StatisticsRow(listOf("Values" to profiles.values.size.toString(),
                        "Follow a reading" to profiles.values.count { it.follows.isNotEmpty() }.toString(),
                        "Bytes without change" to profiles.constantBytes.toString()))
                    if (profiles.known.none { it.tells }) Note("No known reading changed enough to compare with. Record while revving or driving.")
                    if (profiles.values.isEmpty()) Note("Nothing changed in these recordings.")
                }
            }
            for ((group, values) in groups) {
                item(key = group.name) { CardTitle(group.title, values.size.toString()) }
                itemsIndexed(values, key = { _, item -> item.value.place.toString() }) { index, item ->
                    ListCard(index, values.size, { open(item.value.place.toString()) }) {
                        Text(item.value.place.title, style = MaterialTheme.typography.titleMedium)
                        Note(item.summary)
                    }
                }
            }
        }
    }
}

// The first stage of the experiment: values whose place is certain, hidden from the search.
@Composable
internal fun HiddenPage(values: List<HiddenValue>, recordings: Int, back: () -> Unit) =
    CardPage("Check the method", back, "From ${counted(recordings, "recording")}") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            GlowCard {
                Text(verdict(values), style = MaterialTheme.typography.titleMedium)
                if (values.isNotEmpty()) StatisticsRow(listOf(HiddenResult.Found, HiddenResult.OtherPlace, HiddenResult.NotTested).map { kind ->
                    kind.label to values.count { it.result == kind || kind == HiddenResult.OtherPlace && it.result == HiddenResult.NotFound }.toString()
                })
                Note("The search sees none of these answers. They come from the vehicle file, or from standard readings that this car also sends as a block.")
            }
            if (values.isNotEmpty()) {
                CardTitle("Hidden values", values.size.toString())
                PlainCard {
                    values.forEachIndexed { index, value ->
                        if (index > 0) CardDivider()
                        MapRow(value.name, value.words(), value.result.label)
                    }
                }
            }
        }
    }

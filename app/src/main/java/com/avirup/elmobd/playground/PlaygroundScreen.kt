package com.avirup.elmobd.playground

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardLink
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.CardTitle
import com.avirup.elmobd.ui.GlowCard
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.StatisticsRow
import com.avirup.elmobd.ui.VisitHint
import com.avirup.elmobd.ui.car
import com.avirup.elmobd.ui.carName
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.ui.savedFile
import com.avirup.elmobd.ui.savedMainEcu
import com.avirup.elmobd.vehicles.VehicleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The connected car, otherwise the saved one that was seen last. Opening it asks the car nothing.
@Composable
internal fun PlaygroundScreen(app: ScannerApp, files: List<VehicleFile>, back: () -> Unit) {
    val scanner = app.scanner
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val main by scanner.mainEcu.collectAsStateWithLifecycle()
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val current by scanner.currentCar.collectAsStateWithLifecycle()

    val live = connection.car is CarState.Answering
    val record = if (live) current?.let { cars?.get(it) } else cars?.values?.maxByOrNull { it.lastSeen ?: 0L }
    if (!live && record == null) {
        NoCarMap(cars == null, back)
        return
    }
    // A map must never stay on the screen under the name of another car.
    val map = key(if (live) found.vehicle else record?.id) {
        produceState<CarMap?>(null, live, found.takeIf { live }, main, selected, record?.facts, record?.savedMainEcu, files) {
            value = withContext(Dispatchers.Default) {
                if (live) CarMap.of(found, (main as? MainEcu.Found)?.ecu, selected?.file)
                else record?.let { CarMap.of(it.facts.restored(VehicleScope()), it.savedMainEcu, it.savedFile(files)) }
            }
        }.value
    }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val ecu = map?.ecus?.find { it.address == opened }
    BackHandler(ecu != null) { opened = null }
    if (ecu != null) CarMapScreen(ecu, live) { opened = null }
    else PlaygroundHome(carName(record, selected?.file.takeIf { live }, files), live, map, back) { opened = it }
}

@Composable
private fun NoCarMap(loading: Boolean, back: () -> Unit) = CardPage("Playground", back) {
    if (loading) Note("Reading your cars…")
    else VisitHint(R.drawable.ic_flask, "No car yet", "Connect to a car once. Then you can explore everything it offers, also without a connection.")
}

@Composable
internal fun PlaygroundHome(name: String, live: Boolean, map: CarMap?, back: () -> Unit, open: (String) -> Unit) =
    CardPage("Playground", back, "$name · ${if (live) "Connected" else "Not connected"}") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
            if (map == null) Note("Reading…")
            else if (map.ecus.isEmpty()) VisitHint(R.drawable.ic_flask, "Nothing known yet",
                if (live) "The car is still being asked what it offers." else "Connect to this car to see what it offers.")
            else {
                GlowCard {
                    Text("What this car offers", style = MaterialTheme.typography.titleMedium)
                    StatisticsRow(map.totals)
                    Note("Readings can be decoded. Those without a formula, and most of each block, still have to be explained.")
                }
                CardTitle("ECUs", map.ecus.size.toString())
                PlainCard {
                    map.ecus.forEachIndexed { index, ecu ->
                        if (index > 0) CardDivider()
                        CardLink(ecu.title, ecu.summary, R.drawable.ic_cpu) { open(ecu.address) }
                    }
                }
            }
        }
    }

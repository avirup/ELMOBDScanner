package com.avirup.elmobd.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.StorageProblem
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.VehicleFile

internal enum class GarageView { Overview, Fuel, FillUp, FuelModel, Calibration, Services, Service, Details, Edit, Trips;
    fun parent(from: GarageView) = when (this) {
        FillUp, Edit -> from
        FuelModel, Calibration -> Fuel
        Service -> Services
        else -> Overview
    }
}

internal enum class CarStatus(val description: String) {
    Connected("Connected"), Recognising("Identifying car"), Away("Disconnected")
}

// One saved car as the garage shows it.
internal class GarageCar(val record: CarRecord, val name: String, val status: CarStatus, val file: VehicleFile?) {
    val garage get() = record.garage
}

// The file last used with it, for a car that is not connected. The driver may have declined one.
internal fun CarRecord.savedFile(files: List<VehicleFile>) =
    (if (file != null) file?.id else noticeShownFor)?.let { id -> files.find { it.id == id } }

// Everything here works without a connection. Only what the car says right now needs one.
@Composable
internal fun GarageScreen(app: ScannerApp, files: List<VehicleFile>, back: () -> Unit, chooseFile: () -> Unit) {
    val scanner = app.scanner
    val cars by scanner.cars.collectAsStateWithLifecycle()
    val current by scanner.currentCar.collectAsStateWithLifecycle()
    val connection by scanner.connection.collectAsStateWithLifecycle()
    val found by scanner.discovered.collectAsStateWithLifecycle()
    val selected by scanner.selectedFile.collectAsStateWithLifecycle()
    val problem by scanner.storageProblem.collectAsStateWithLifecycle()
    // The car picked from the menu.
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    // The car of the open page. Another one that connects meanwhile must not take its place.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var view by rememberSaveable { mutableStateOf(GarageView.Overview) }
    var from by rememberSaveable { mutableStateOf(GarageView.Overview) }
    var index by rememberSaveable { mutableIntStateOf(-1) }

    val answering = connection.car is CarState.Answering
    val unknown = answering && found.identity.complete && current == null && cars != null
    val all = cars?.values.orEmpty().sortedByDescending { it.lastSeen ?: 0 }
    fun saved(id: String?) = all.find { it.id == id }
    val record = saved(opened) ?: saved(picked) ?: if (unknown) null else saved(current) ?: all.firstOrNull()
    val pick: (String?) -> Unit = { picked = it }
    val menu: @Composable () -> Unit = { CarMenu(all, files, current.takeIf { answering }, unknown, record?.id, pick) }
    val note = problem?.let(::words)
    if (record == null) {
        if (unknown) ConfirmCar(scanner, all, files, note, menu, back, chooseFile)
        else NoCar(if (cars == null) "Reading your cars…" else if (answering) "Checking which car is connected…" else null, note, back)
        return
    }

    val connected = answering && current == record.id
    val file = if (connected) selected?.file else record.savedFile(files)
    val car = GarageCar(record, carName(record, null, files), when {
        connected -> CarStatus.Connected
        answering && current == null && !unknown -> CarStatus.Recognising
        else -> CarStatus.Away
    }, file)
    val shown = if (opened == record.id) view else GarageView.Overview
    fun open(next: GarageView, at: Int = -1) {
        from = shown
        index = at
        view = next
        opened = record.id.takeIf { next != GarageView.Overview }
    }
    // Return to the page that opened the form.
    val up = { open(shown.parent(from)) }
    val save: (Garage) -> Unit = { next ->
        // The page stays open when it fails, so nothing typed is lost.
        if (scanner.updateGarage(record.id, record.garage, next)) up()
        else Toast.makeText(app, "The car changed. Please try again.", Toast.LENGTH_SHORT).show()
    }
    BackHandler(shown != GarageView.Overview) { up() }
    key(record.id) {
        // Here, so that a list is at the same place after an entry was opened.
        val fuelList = rememberLazyListState()
        val serviceList = rememberLazyListState()
        when (shown) {
            GarageView.Overview -> GarageOverview(app, car, note, menu, back, ::open)
            GarageView.Fuel -> FuelScreen(car, fuelList, up, ::open)
            GarageView.FillUp -> FillUpForm(car, index, up, save)
            GarageView.FuelModel -> FuelModelForm(car, up, save)
            GarageView.Calibration -> Calibration(app, car, up, save)
            GarageView.Services -> ServicesScreen(car, serviceList, up) { open(GarageView.Service, it) }
            GarageView.Service -> ServiceForm(car, index, up, save)
            GarageView.Details -> CarDetails(scanner, car, up) { open(GarageView.Edit) }
            GarageView.Edit -> EditCarForm(car, files, if (connected) selected?.byApp == true else record.file == null, up) { next, name, choice ->
                if (scanner.updateGarage(record.id, record.garage, next)) {
                    if (name != record.name.orEmpty()) scanner.renameCar(record.id, name)
                    if (choice != null) scanner.chooseFor(record.id, choice.file)
                    up()
                } else Toast.makeText(app, "The car changed. Please try again.", Toast.LENGTH_SHORT).show()
            }
            GarageView.Trips -> HistoryScreen(app, files, up, record.id)
        }
    }
}

private fun words(problem: StorageProblem) = when (problem) {
    StorageProblem.Damaged -> "A saved file could not be read. Its data is unavailable."
    StorageProblem.NotSaved -> "The last change could not be saved. The phone may be out of space. The app tries again at the next change."
}

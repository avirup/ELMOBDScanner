package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.avirup.elmobd.engine.BlockRecording
import com.avirup.elmobd.ui.CardChoice
import com.avirup.elmobd.ui.CardList
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.ScrollPage
import com.avirup.elmobd.ui.carName
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.VehicleFile

// Whose saved data the Playground shows. Only the connected car can be recorded and tested.
@Composable
internal fun CarsScreen(cars: List<CarRecord>, files: List<VehicleFile>, recordings: List<BlockRecording>, connected: String?, shown: String?,
                        back: () -> Unit, choose: (String) -> Unit) = ScrollPage("Choose a car", back) {
    CardList(cars.sortedByDescending { it.lastSeen ?: 0L }) { car ->
        CardChoice(carName(car, null, files), listOfNotNull("Connected".takeIf { car.id == connected },
            counted(recordings.count { it.header.carId == car.id }, "recording")).joinToString(" · "), car.id == shown) { choose(car.id) }
    }
    Note("Everything that was saved can be opened without a connection.", Modifier.padding(horizontal = Layout.fine, vertical = Layout.gap))
}

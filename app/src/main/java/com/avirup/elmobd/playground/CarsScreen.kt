package com.avirup.elmobd.playground

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.avirup.elmobd.engine.BlockRecording
import com.avirup.elmobd.ui.CardChoice
import com.avirup.elmobd.ui.CardDivider
import com.avirup.elmobd.ui.CardPage
import com.avirup.elmobd.ui.Note
import com.avirup.elmobd.ui.PlainCard
import com.avirup.elmobd.ui.carName
import com.avirup.elmobd.ui.design.Layout
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.VehicleFile

// Whose saved data the Playground shows. Only the connected car can be recorded and tested.
@Composable
internal fun CarsScreen(cars: List<CarRecord>, files: List<VehicleFile>, recordings: List<BlockRecording>, connected: String?, shown: String?,
                        back: () -> Unit, choose: (String) -> Unit) = CardPage("Choose a car", back) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Layout.inset)) {
        PlainCard {
            cars.sortedByDescending { it.lastSeen ?: 0L }.forEachIndexed { index, car ->
                if (index > 0) CardDivider()
                CardChoice(carName(car, null, files), listOfNotNull("Connected".takeIf { car.id == connected },
                    counted(recordings.count { it.header.carId == car.id }, "recording")).joinToString(" · "), car.id == shown) { choose(car.id) }
            }
        }
        Note("Everything that was saved can be opened without a connection.", Modifier.padding(horizontal = Layout.fine, vertical = Layout.gap))
    }
}

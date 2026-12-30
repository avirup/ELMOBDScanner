package com.avirup.elmobd.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.avirup.elmobd.ui.design.ScannerTheme
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.Fill
import com.avirup.elmobd.vehicles.Garage

private fun sampleCar(status: CarStatus): GarageCar {
    val garage = Garage(fills = listOf(
        Fill("2026-12-14", 47792, 22.0, null, true),
        Fill("2026-12-27", 48260, 24.1, null, true)
    ))
    return GarageCar(CarRecord("sample", garage = garage), "My car", status, null)
}

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 780, heightDp = 360)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun GaragePreview() = ScannerTheme {
    OverviewPage(sampleCar(CarStatus.Connected), 0 to null, null, {}, {}, { _, _ -> }, {})
}

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 780, heightDp = 360)
@Composable
private fun DetailsPreview() = ScannerTheme {
    val car = sampleCar(CarStatus.Away)
    DetailsPage(car, {}, {}) { SavedIdentity(car.record) }
}

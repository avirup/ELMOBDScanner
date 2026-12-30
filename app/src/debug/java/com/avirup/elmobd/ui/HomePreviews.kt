package com.avirup.elmobd.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.TripPhase
import com.avirup.elmobd.engine.TripState
import com.avirup.elmobd.ui.design.ScannerTheme

@Composable
private fun SampleHome(answering: Boolean, trip: TripState = TripState(ready = true)) = ScannerTheme {
    HomeLayout(if (answering) "My car" else "No car connected", {}) {
        HomeCard(trip, Panel("Ready to connect", "Adapter OBDII", PanelAction.Connect), PhoneState.Ready,
            "OBDII", if (answering) CarState.Answering(Protocol.Can11Fast) else null, discoveryComplete = answering, hasCar = answering,
            run = {}, record = {}, stop = {}, confirm = {})
    }
}

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun Ready() = SampleHome(false)

@Preview(widthDp = 390, heightDp = 844)
@Preview(widthDp = 780, heightDp = 360)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun ConnectedHome() = SampleHome(true)

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun RecordingHome() = SampleHome(true, TripState(phase = TripPhase.Recording, elapsed = 92400, remaining = 60000))

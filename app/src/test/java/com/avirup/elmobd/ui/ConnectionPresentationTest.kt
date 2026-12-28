package com.avirup.elmobd.ui

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.LinkLoss
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.CarRecord
import kotlin.test.*

// ScannerState.Connected can only be made by the engine, so its wording is checked on the phone.
class ConnectionPresentationTest {
    private fun shown(phone: PhoneState, scanner: ScannerState) = panel(phone, scanner, "OBDII", null)

    @Test fun whatThePhoneNeedsComesFirst() {
        val expected = mapOf(PhoneState.Checking to null, PhoneState.Refused to PanelAction.CheckAgain, PhoneState.NoBluetooth to null,
            PhoneState.NeedsPermission to PanelAction.Allow, PhoneState.Off to PanelAction.OpenBluetooth, PhoneState.NothingPaired to PanelAction.Pair,
            PhoneState.NothingChosen to PanelAction.Choose, PhoneState.Ready to PanelAction.Connect)
        assertEquals(PhoneState.entries.toSet(), expected.keys)
        for ((phone, action) in expected) assertEquals(action, shown(phone, ScannerState.Disconnected).action, "$phone")
    }

    @Test fun aRunningConnectionCanAlwaysBeEnded() {
        assertEquals(PanelAction.Cancel, shown(PhoneState.Ready, ScannerState.Connecting).action)
        for (phone in PhoneState.entries) {
            val panel = shown(phone, ScannerState.Reconnecting(LinkLoss.Disconnected))
            assertTrue(PanelAction.Cancel == panel.action || PanelAction.Cancel == panel.second, "$phone")
        }
        assertNull(shown(PhoneState.Ready, ScannerState.Closing).action)
    }

    @Test fun everyLossHasAReason() {
        for (loss in LinkLoss.entries) {
            val panel = shown(PhoneState.Ready, ScannerState.Failed(loss))
            assertEquals(PanelAction.TryAgain, panel.action)
            assertTrue(panel.note.isNotBlank() && loss.name !in panel.note.split(" "), panel.note)
        }
        assertEquals(PanelAction.OpenBluetooth, shown(PhoneState.Off, ScannerState.Failed(LinkLoss.Unreachable)).action)
    }

    @Test fun onlyAWantedConnectionReturns() {
        assertTrue(ScannerState.Connecting.active && ScannerState.Reconnecting(LinkLoss.Asleep).active)
        assertFalse(ScannerState.Failed(LinkLoss.Unstable).active || ScannerState.Disconnected.active || ScannerState.Closing.active)
    }

    @Test fun theDriversNameWins() {
        val file = BundledFiles.all.first()
        assertEquals(UNKNOWN_CAR, carName(null, null))
        assertEquals(file.name, carName(CarRecord("a"), file))
        assertEquals("Mine", carName(CarRecord("a", name = "Mine"), file))
        assertEquals(file.name, carName(CarRecord("a", noticeShownFor = file.id), null, BundledFiles.all))
        assertEquals(UNKNOWN_CAR, carName(CarRecord("a", file = CarRecord.FileDecision("gone")), null, BundledFiles.all))
    }
}

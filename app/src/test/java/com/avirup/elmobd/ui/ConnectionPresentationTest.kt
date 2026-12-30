package com.avirup.elmobd.ui

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.LinkLoss
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.engine.SelectedFile
import kotlin.time.Duration.Companion.seconds
import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.CarRecord
import kotlin.test.*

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

    @Test fun appSettingsCannotReplaceCancelDuringRecovery() {
        fun denied(state: ScannerState) = panel(PhoneState.NeedsPermission, state, "OBDII", null, refused = true)
        assertEquals(PanelAction.AppSettings, denied(ScannerState.Disconnected).second)
        assertEquals(PanelAction.Cancel, denied(ScannerState.Reconnecting(LinkLoss.Disconnected)).second)
    }

    @Test fun connectedStatesDistinguishSilenceFromTemporaryLoss() {
        val bus = Protocol.Can11Fast
        assertEquals(PanelAction.Cancel, connected(CarState.Searching, null).action)
        val silent = connected(CarState.Silent(null), null)
        assertEquals(PanelAction.Disconnect, silent.action)
        assertNull(silent.second)
        assertEquals("Waiting for the car", silent.title)
        assertEquals(PanelAction.Disconnect, connected(CarState.Quiet(bus), null).action)
        assertEquals(PanelAction.Disconnect, connected(CarState.Unreadable(null), null).action)
        assertEquals("Mine", connected(CarState.Answering(bus), "Mine").note)
    }

    @Test fun homeKeepsOneConnectionAction() {
        fun home(phone: PhoneState, state: ScannerState) = homePanel(phone, state, adapterNote("OBDII"), null)
        val ready = home(PhoneState.Ready, ScannerState.Disconnected)
        assertEquals(Panel("Ready to connect", "Adapter OBDII", PanelAction.Connect), ready)
        val failed = home(PhoneState.Ready, ScannerState.Failed(LinkLoss.Unreachable))
        assertEquals(PanelAction.TryAgain to null, failed.action to failed.second)
        assertNull(home(PhoneState.Off, ScannerState.Disconnected).second)
        assertNull(home(PhoneState.Ready, ScannerState.Connecting).second)
        assertEquals("Adapter", adapterNote(null))
    }

    @Test fun duplicateNamesIgnoreCaseWithoutMergingDistinctAdapters() {
        val counts = adapterNameCounts(listOf("OBD", "obd", "OBD II"))
        assertEquals(2, counts.getValue("Obd"))
        assertEquals(1, counts.getValue("OBD II"))
    }

    @Test fun pickerShowsLikelyAdaptersOnly() {
        for (name in listOf("OBDII", "obd 2", "OBDLink LX", "Mini ELM-327", "Veepeak", "vLinker MC+"))
            assertTrue(likelyObd(name), name)
        for (name in listOf(null, "", "Headphones", "Speaker", "Car audio", "Phone"))
            assertFalse(likelyObd(name), name)
    }

    @Test fun noPairedDeviceIsOutOfReach() {
        for (name in listOf(null, "V-LINK", "Car Scanner")) {
            assertFalse(listed(name, chosen = false, all = false), name)
            assertTrue(listed(name, chosen = true, all = false), name)
            assertTrue(listed(name, chosen = false, all = true), name)
        }
    }

    @Test fun aTripOffersOnlyWhatCanHelpIt() {
        val lost = ScannerState.Reconnecting(LinkLoss.Disconnected)
        assertNull(shown(PhoneState.Ready, lost).duringTrip)
        assertEquals(PanelAction.OpenBluetooth, shown(PhoneState.Off, lost).duringTrip)
        assertNull(shown(PhoneState.Ready, ScannerState.Failed(LinkLoss.Unreachable)).duringTrip)
        assertNull(connected(CarState.Silent(null), null).duringTrip)
        assertNull(connected(CarState.Quiet(Protocol.Can11Fast), null).duringTrip)
    }

    @Test fun liveScreenKnowsWhenAConnectionIsActive() {
        assertTrue(ScannerState.Connecting.active && ScannerState.Reconnecting(LinkLoss.Asleep).active)
        assertFalse(ScannerState.Failed(LinkLoss.Unstable).active || ScannerState.Disconnected.active || ScannerState.Closing.active)
    }

    @Test fun aPausePreservesTheRemainingTimeOnlyForThatSelection() {
        val timer = NoticeTimer()
        val first = SelectedFile(BundledFiles.all.first(), byApp = true, noticeDue = true)
        assertEquals(8.seconds, timer.remaining(first))
        timer.elapsed(first, 3.seconds)
        assertEquals(5.seconds, timer.remaining(first))
        val next = first.copy()
        assertEquals(8.seconds, timer.remaining(next))
        timer.elapsed(first, 4.seconds)
        assertEquals(8.seconds, timer.remaining(next))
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

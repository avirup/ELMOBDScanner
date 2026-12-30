package com.avirup.elmobd.ui

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.engine.CarState
import com.avirup.elmobd.engine.LinkLoss
import com.avirup.elmobd.engine.ScannerState
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.VehicleFile

// What the phone still needs before a connection can be tried.
enum class PhoneState { Checking, Refused, NoBluetooth, NeedsPermission, Off, NothingPaired, NothingChosen, Ready }

enum class PanelAction(val label: String) {
    Allow("Allow"), AppSettings("App settings"), CheckAgain("Try again"), OpenBluetooth("Open Bluetooth"), Pair("Pair"), Choose("Choose"),
    Connect("Connect"), TryAgain("Try again"), Cancel("Cancel"), Disconnect("Disconnect")
}

// "second" is a less prominent button beside the main one.
data class Panel(val title: String, val note: String, val action: PanelAction?, val second: PanelAction? = null)

// Whether the driver wants a connection now. Failed needs a new tap.
internal val ScannerState.active
    get() = this is ScannerState.Connecting || this is ScannerState.Connected || this is ScannerState.Reconnecting
internal val ScannerState.car get() = (this as? ScannerState.Connected)?.car

// The one place that turns states into words. "car" is null until the car answers.
fun panel(phone: PhoneState, scanner: ScannerState, adapter: String, car: String?, refused: Boolean = false): Panel {
    val blocked = blocked(phone, refused)
    return when (scanner) {
        is ScannerState.Connected -> if (scanner.waiting) waiting else connected(scanner.car, car)
        ScannerState.Connecting -> Panel("Connecting", adapter, PanelAction.Cancel)
        ScannerState.Closing -> Panel("Disconnecting", adapter, null)
        // Trying again cannot help while Bluetooth is off.
        is ScannerState.Reconnecting -> blocked?.copy(second = PanelAction.Cancel)
            ?: Panel("Connection lost", "${reason(scanner.after)} Trying again.", PanelAction.Cancel)
        is ScannerState.Failed -> blocked ?: Panel("Not connected", reason(scanner.reason), PanelAction.TryAgain)
        ScannerState.Disconnected -> blocked ?: Panel("Disconnected", adapter, PanelAction.Connect)
    }
}

fun adapterNote(name: String?) = if (name == null) "Adapter" else "Adapter $name"

// Bluetooth names are only a hint. The driver can always ask for every paired device, and the chosen one is never hidden.
internal fun listed(name: String?, chosen: Boolean, all: Boolean) = all || chosen || likelyObd(name)

internal fun likelyObd(name: String?): Boolean {
    val key = name.orEmpty().uppercase().filter { it.isLetterOrDigit() }
    return key.startsWith("OBD") || "ELM327" in key || "OBDII" in key || "OBD2" in key ||
        "OBDLINK" in key || key.startsWith("VLINKER") || key.startsWith("VEEPEAK") || key.startsWith("VIECAR")
}

fun homePanel(phone: PhoneState, scanner: ScannerState, adapter: String, car: String?, refused: Boolean = false): Panel {
    val panel = panel(phone, scanner, adapter, car, refused)
    return when {
        phone != PhoneState.Ready -> panel
        scanner == ScannerState.Disconnected -> panel.copy(title = "Ready to connect")
        else -> panel
    }
}

// The only buttons that can help a running trip. Everything else must wait until it is stopped.
private val tripHelp = setOf(PanelAction.Allow, PanelAction.AppSettings, PanelAction.CheckAgain, PanelAction.OpenBluetooth)
internal val Panel.duringTrip get() = listOfNotNull(action, second).firstOrNull { it in tripHelp }

private fun blocked(phone: PhoneState, refused: Boolean): Panel? = when (phone) {
    PhoneState.Ready -> null
    PhoneState.Checking -> Panel("Checking Bluetooth", "One moment", null)
    PhoneState.Refused -> Panel("Bluetooth cannot be used right now", "Android refused, although the app has permission. Switching Bluetooth off and on can help.",
        PanelAction.CheckAgain, PanelAction.OpenBluetooth)
    PhoneState.NoBluetooth -> Panel("No Bluetooth", "This phone has none that the app can use.", null)
    PhoneState.NeedsPermission -> Panel("Access needed", "The app needs access to nearby devices.", PanelAction.Allow,
        if (refused) PanelAction.AppSettings else null)
    PhoneState.Off -> Panel("Bluetooth is off", "Turn it on to connect.", PanelAction.OpenBluetooth)
    PhoneState.NothingPaired -> Panel("No paired adapter", "Pair the adapter with the phone first.", PanelAction.Pair)
    PhoneState.NothingChosen -> Panel("Choose the adapter", "Bluetooth is on.", PanelAction.Choose)
}

private val waiting = Panel("Waiting for the car", "Check the ignition. We’ll keep trying.", PanelAction.Disconnect)

internal fun connected(state: CarState, car: String?) = when (state) {
    CarState.Searching -> Panel("Looking for the car", "This can take half a minute.", PanelAction.Cancel)
    is CarState.Silent -> waiting
    is CarState.Quiet -> Panel("The car stopped answering", "Readings return by themselves.", PanelAction.Disconnect)
    is CarState.Unreadable -> Panel("Car not supported", "The app cannot read the protocol of this car yet.", PanelAction.Disconnect)
    is CarState.Answering -> Panel("Connected", car ?: UNKNOWN_CAR, PanelAction.Disconnect)
}

private fun reason(loss: LinkLoss) = when (loss) {
    LinkLoss.ClosedByApp -> "The app closed the connection."
    LinkLoss.Unreachable -> "The adapter does not answer. Is it plugged in, in range and free from other apps?"
    LinkLoss.ReleaseTimeout -> "Android has not released the last connection yet. Wait a moment."
    LinkLoss.Disconnected -> "The adapter lost power or went out of range."
    LinkLoss.NoPrompt -> "The adapter stopped answering."
    LinkLoss.Asleep -> "The adapter went to sleep."
    LinkLoss.NoHeaders -> "This adapter does not say which ECU answers, so its values would not be safe."
    LinkLoss.Unstable -> "The adapter keeps restarting. Usually its power is bad."
    LinkLoss.Abandoned, LinkLoss.Flooded, LinkLoss.Mismatch -> "The adapter's replies could not be trusted."
}

fun protocolName(protocol: Protocol) = when (protocol) {
    Protocol.J1850Pwm -> "J1850 PWM"
    Protocol.J1850Vpw -> "J1850 VPW"
    Protocol.Iso9141 -> "ISO 9141-2"
    Protocol.KwpSlowStart -> "KWP2000, slow start"
    Protocol.KwpFastStart -> "KWP2000, fast start"
    Protocol.Can11Fast -> "CAN 11-bit, 500 kbit/s"
    Protocol.Can29Fast -> "CAN 29-bit, 500 kbit/s"
    Protocol.Can11Slow -> "CAN 11-bit, 250 kbit/s"
    Protocol.Can29Slow -> "CAN 29-bit, 250 kbit/s"
}

const val UNKNOWN_CAR = "Unknown car"

// A decision with a null id explicitly rejects the automatic file.
internal fun CarRecord.savedFile(files: List<VehicleFile>): VehicleFile? {
    val decision = file
    val id = if (decision == null) noticeShownFor else decision.id
    return files.find { it.id == id }
}

fun carName(record: CarRecord?, used: VehicleFile?, files: List<VehicleFile> = emptyList()): String {
    return record?.name ?: used?.name ?: record?.savedFile(files)?.name ?: UNKNOWN_CAR
}

package com.avirup.elmobdscanner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal sealed interface OperationRequest {
    val title: String
    val diagnostic: Boolean
    val screen get() = if (diagnostic) "Diagnostics" else "Live data"

    data object Rediscover : OperationRequest {
        override val title = "Discovery"
        override val diagnostic = true
    }
}

internal sealed interface Admission {
    data object Started : Admission
    data object WaitingForPreview : Admission
    data class Denied(val reason: Refusal) : Admission
}

internal enum class Refusal(val message: String) {
    ACTIVE("Stop the current recording or test first."),
    PENDING("A start is already waiting for the scanner."),
    SCANNING("Wait for ECU discovery to finish."),
    FILES("Wait for file operations to finish."),
    DISABLED("Diagnostics is disabled in this build."),
    HIDDEN("Return to the app to start recording."),
    LOCATION("Allow precise location or deselect GPS for this drive."),
    PHONE("Enable a phone sensor or allow location access."),
    ACCESS("Allow Nearby devices access and reconnect."),
    CONNECTION("Connect to the ECU from Home first."),
    TARGETS("No supported readings. Rediscover the ECU."),
    RPM("This test requires RPM support."),
    SPEED("This test requires vehicle speed support."),
    CYCLE("Complete Before drive before starting a guided drive."),
    PAIRING("Verify the vehicle and scanner pairing first."),
    CALIBRATION("This test requires a matching Eon calibration."),
    VEHICLE_FILE("Connect a car with a matching vehicle file, or choose one under ECU research."),
    VEHICLE_CHECK("Run the parked check for this vehicle file first."),
    VEHICLE_CHANGED("The connected car or its vehicle file has changed. Open the test again."),
    NO_BLOCK("None of these blocks can be read now. The reasons are listed below."),
    REFERENCES("No selected references are supported. Choose different references or automatic selection."),
    PLAN("Select full capture or a compatible research comparison first."),
    STORAGE("Low storage · free up space before recording"),
    LEASE("Scanner unavailable. Reconnect and try again."),
    SERVICE("Recording could not start. Check app permissions.")
}

internal data class AdmissionState(
    val scanning: Boolean, val managingFiles: Boolean, val visible: Boolean,
    val phoneInput: Boolean, val needsAccess: Boolean, val connected: Boolean,
    val targets: List<Int>, val guidedReady: Boolean, val paired: Boolean,
    val eon: Boolean, val vehicle: TestVehicle?, val previewBusy: Boolean, val storageAvailable: Boolean, val locationGranted: Boolean
) {
    fun refusal(request: OperationRequest): Refusal? {
        if (scanning) return Refusal.SCANNING
        if (managingFiles) return Refusal.FILES
        if (request.diagnostic && !BuildConfig.DIAGNOSTICS) return Refusal.DISABLED
        if (request is CaptureOperation && request.background && !visible) return Refusal.HIDDEN
        if (request is CaptureOperation && !storageAvailable) return Refusal.STORAGE
        if (request == CaptureOperation.Phone) return if (phoneInput) null else Refusal.PHONE
        if (needsAccess) return Refusal.ACCESS
        if (!connected) return Refusal.CONNECTION
        if (request !is CaptureOperation) return null
        if (targets.isEmpty()) return Refusal.TARGETS
        if (request is CaptureOperation.Trial && 12 !in targets) return Refusal.RPM
        if (!request.background && 13 !in targets) return Refusal.SPEED
        if (request is CaptureOperation.VehicleTest) {
            if (request.plan.match !== vehicle?.match || request.plan.file.json != vehicle.file.json) return Refusal.VEHICLE_CHANGED
            if (request.streams.gps && !locationGranted) return Refusal.LOCATION
            return request.plan.refusal
        }
        if (request is CaptureOperation.Drive) {
            if (request.streams.gps && !locationGranted) return Refusal.LOCATION
            if (request.guided && 13 !in targets) return Refusal.SPEED
            if (request.guided && !guidedReady) return Refusal.CYCLE
            if (request.mode == CaptureOperation.DriveMode.COMPARISON && !eon) return Refusal.CALIBRATION
            if (!request.guided && request.mode == CaptureOperation.DriveMode.COMPARISON) {
                val available = targets.map { "01" + hex(it) }
                if (request.plan.blocks.all { request.plan.refs(it, available).isEmpty() })
                    return Refusal.REFERENCES
            }
        }
        if ((request == CaptureOperation.Verify || request is CaptureOperation.Optimize) && !paired)
            return Refusal.PAIRING
        if (request is CaptureOperation.Research && !eon)
            return Refusal.CALIBRATION
        return null
    }
}

// Main thread only. Discovery and capture share the one slot behind a preview prompt.
internal class OperationDispatcher(
    private val state: () -> AdmissionState,
    private val start: (OperationRequest) -> Admission,
    private val onDenied: (Refusal) -> Unit
) {
    var active by mutableStateOf<RecordingSession?>(null)
        private set
    var pending by mutableStateOf<OperationRequest?>(null)
        private set
    val occupied get() = active != null || pending != null

    fun deny(reason: Refusal): Admission.Denied {
        onDenied(reason)
        return Admission.Denied(reason)
    }

    // The same checks as request, without reserving the slot or reporting a denial.
    fun refusal(op: OperationRequest): Refusal? = when {
        active != null -> Refusal.ACTIVE
        pending != null -> Refusal.PENDING
        else -> state().refusal(op)
    }

    fun request(op: OperationRequest): Admission {
        if (active != null) return deny(Refusal.ACTIVE)
        if (pending != null) return deny(Refusal.PENDING)
        val current = state()
        current.refusal(op)?.let { return deny(it) }
        if (current.previewBusy) {
            pending = op
            return Admission.WaitingForPreview
        }
        val result = start(op)
        if (result is Admission.Denied) onDenied(result.reason)
        return result
    }

    fun previewFinished(): Admission? {
        val op = pending ?: return null
        pending = null
        return request(op)
    }

    fun cancelPending() { pending = null }

    fun begin(session: RecordingSession) {
        check(!occupied)
        active = session
    }

    fun complete(session: RecordingSession) {
        if (active === session) active = null
    }
}

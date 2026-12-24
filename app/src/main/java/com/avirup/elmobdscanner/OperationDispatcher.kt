package com.avirup.elmobdscanner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Main-thread admission. Reserve the operation while the last preview prompt drains.
internal class OperationDispatcher {
    var active by mutableStateOf<RecordingSession?>(null)
        private set
    var pending by mutableStateOf<CaptureOperation?>(null)
        private set

    fun request(op: CaptureOperation, link: AdapterLink, busy: Boolean, start: (CaptureOperation) -> Unit) {
        if (active != null || pending != null || link.scanning || link.managingFiles) return
        if (op.diagnostic && !BuildConfig.DIAGNOSTICS || op.background && !link.visible) return
        if (op == CaptureOperation.Phone) {
            if (!link.hasPhoneInput) return
        } else {
            if (!link.active || !link.ecuResponding || link.targets.isEmpty() || link.needsAccess) return
            if (op is CaptureOperation.Trial && 12 !in link.targets) return
            if (!op.background && 13 !in link.targets) return
            if ((op is CaptureOperation.Snapshot || op is CaptureOperation.Guided ||
                    op == CaptureOperation.Verify || op is CaptureOperation.Research) && 13 !in link.targets) return
            if (op is CaptureOperation.Guided && link.cycle?.drive != "") return
            if ((op == CaptureOperation.Verify || op is CaptureOperation.Optimize) && link.tuning == null) return
            if ((op is CaptureOperation.Research || op == CaptureOperation.Comparison) && !link.eon) return
        }
        if (busy) pending = op else start(op)
    }

    fun takePending(): CaptureOperation? = pending.also { pending = null }

    fun begin(session: RecordingSession) {
        check(active == null && pending == null)
        active = session
    }

    fun complete(session: RecordingSession) {
        if (active === session) active = null
    }
}

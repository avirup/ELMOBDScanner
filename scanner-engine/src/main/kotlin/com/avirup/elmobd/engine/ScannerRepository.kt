package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.VehicleFile
import com.avirup.elmobd.vehicles.fits
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

// The one object the app talks to. Everything it shows is worked out from the connection, what the car said,
// the file in use and the wishes. Give it a scope off the UI thread, because the first use reads a data file.
class ScannerRepository(scope: CoroutineScope, private val time: TimeSource = TimeSource.Monotonic,
                        logDispatcher: CoroutineDispatcher = Dispatchers.IO, log: ((WireEvent) -> Unit)? = null,
                        files: () -> List<VehicleFile> = { BundledFiles.all },
                        private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private var searchCurrent: (() -> Unit)? = null
    private val engine = ConnectionEngine(scope, time, logDispatcher, log)
    private val offered = MutableStateFlow<List<Capability>>(emptyList())
    private val shown = MutableStateFlow<Map<ValueKey, Reading>>(emptyMap())
    private val known = MutableStateFlow(DiscoveryResult(VehicleScope()))
    private val car = MutableStateFlow<CarIdentity>(CarIdentity.Unknown)
    private var slot = VehicleSlot()
    private var hasTarget = false
    private val main = MutableStateFlow<MainEcu>(MainEcu.Open(emptySet()))
    private val choices = MutableStateFlow(Choices())
    private val inUse = MutableStateFlow<SelectedFile?>(null)
    private val catalogue by lazy { files().toList() }
    // Keep only decisions made during this identity check if the adapter moved to another car.
    private var pending = Choices()
    // By VIN, until the app ends.
    private val remembered = mutableMapOf<String, Choices>()
    private val wishes = MutableStateFlow<Map<ValueKey, Duration>>(emptyMap())

    val connection: StateFlow<ScannerState> = engine.state
    // What this car has said so far, also after a reconnect.
    val discovered: StateFlow<DiscoveryResult> = known.asStateFlow()
    val identity: StateFlow<CarIdentity> = car.asStateFlow()
    // Open with several candidates means that the driver has to choose.
    val mainEcu: StateFlow<MainEcu> = main.asStateFlow()
    val selectedFile: StateFlow<SelectedFile?> = inUse.asStateFlow()
    // Everything that can be read now.
    val capabilities: StateFlow<List<Capability>> = offered.asStateFlow()
    val readings: StateFlow<Map<ValueKey, Reading>> = shown.asStateFlow()

    init {
        scope.launch {
            engine.state.map { (it as? ScannerState.Connected)?.session }.distinctUntilChanged()
                .collectLatest { session -> if (session != null) serve(session) }
        }
    }

    // Always a new car until its VIN is read. Then the driver's choices for it return.
    fun connect(transports: TransportFactory, hint: Protocol? = null) = synchronized(lock) {
        // A choice made while disconnected belongs to this car.
        if (hasTarget) forgetChoices()
        hasTarget = true
        slot = VehicleSlot()
        searchCurrent = null
        car.value = CarIdentity.Unknown
        main.value = MainEcu.Open(emptySet())
        shown.value = emptyMap()
        offered.value = emptyList()
        known.value = DiscoveryResult(slot.scope)
        engine.connect(transports, hint, slot)
    }

    fun disconnect() = synchronized(lock) {
        hasTarget = false
        forgetChoices()
        searchCurrent = null
        engine.disconnect()
    }

    private fun forgetChoices() {
        choices.value = Choices()
        inUse.value = null
        pending = Choices()
    }

    // A search belongs to the session on which it was requested.
    fun search() { synchronized(lock) { searchCurrent?.invoke() } }

    // Save a decision before returning, even when disconnect is the very next call.
    private fun decide(change: Choices) {
        val updated = change.or(choices.value)
        choices.value = updated
        if (!hasTarget) return
        val found = known.value
        if (!found.identity.complete) {
            pending = change.or(pending)
            return
        }
        val ecu = MainEcu.of(found, updated.mainEcu)
        found.identity.carVin((ecu as? MainEcu.Found)?.ecu)?.let { remembered[it] = updated.or(remembered[it]) }
    }

    // Null explicitly declines a file. Choosing the automatic selection confirms it.
    fun choose(file: VehicleFile?) = synchronized(lock) {
        decide(Choices(file = Choices.FileChoice(file)))
        inUse.value = file?.let { SelectedFile(it, byApp = false, noticeDue = false) }
    }

    fun chooseMainEcu(ecu: String) = synchronized(lock) {
        val open = main.value as? MainEcu.Open ?: return@synchronized
        if (hasTarget && ecu in open.candidates) decide(Choices(mainEcu = ecu))
    }

    // A delayed acknowledgement cannot dismiss a newer selection.
    fun noticeShown(selection: SelectedFile) = synchronized(lock) {
        if (inUse.value === selection && selection.noticeDue) inUse.value = selection.copy(noticeDue = false)
    }

    // Replaces the previous wishes. They stay when the car or the connection changes.
    fun want(wanted: Map<ValueKey, Duration>) {
        require(wanted.values.all { it.isPositive() && it.isFinite() }) { "An interval must be finite and positive" }
        wishes.value = wanted.toMap()
    }

    private class Offer(val vehicle: VehicleScope, val capabilities: List<Capability>, val main: String?) {
        fun locate(key: ValueKey) = if (key.ecu != null) key else main?.let { key.copy(ecu = it) }
    }

    private fun fileFor(found: DiscoveryResult, files: List<VehicleFile>): SelectedFile? {
        choices.value.file?.let { choice -> return choice.file?.let { SelectedFile(it, byApp = false, noticeDue = false) } }
        // Calibration can arrive before a remembered "no file" decision is restored.
        if (!found.identity.complete) return inUse.value
        val bus = (found.protocol as? Evidence.Known)?.value ?: return null
        val codes = found.identity.calibrationsByEcu
        if (codes.isEmpty()) return null
        val match = files.singleOrNull { it.fits(bus, codes) } ?: return null
        return inUse.value?.takeIf { it.byApp && it.file === match }
            ?: SelectedFile(match, byApp = true, noticeDue = true)
    }

    private suspend fun serve(session: ScannerSession) {
        val before = synchronized(lock) {
            if (!hasTarget || slot !== session.slot) return
            known.value
        }
        val resolver = CapabilityResolver()
        val identity = IdentityResolver(before)
        val discovery = DiscoveryEngine(session, before, now)
        val monitor = LiveMonitor(session, time, now)
        val offer = MutableStateFlow(Offer(before.vehicle, emptyList(), null))

        // Explicit connect can replace the car before collectLatest cancels this session.
        fun publish(change: () -> Unit) = synchronized(lock) { if (slot === session.slot) change() }
        fun show() = publish {
            val samples = monitor.readings.value
            shown.value = buildMap {
                for (key in wishes.value.keys) samples[offer.value.locate(key)]
                    ?.takeIf { it.capability.vehicle === known.value.vehicle }?.let { put(key, it) }
            }
        }
        // Reads the current state itself, so a late signal cannot bring back an older one. True when the move uncovered missing pages.
        fun evaluate(files: List<VehicleFile>): Boolean = synchronized(lock) {
            // A closing session must not bring back the choices that disconnect() removed.
            if (!hasTarget || slot !== session.slot) return false
            var found = discovery.result.value
            var ecu = MainEcu.of(found, choices.value.mainEcu)
            var needsPages = false
            if (identity.isOtherCar(found, ecu)) {
                choices.value = pending
                inUse.value = null
                needsPages = discovery.startOver()
                found = discovery.result.value
                ecu = MainEcu.of(found, choices.value.mainEcu)
            }
            val resolved = identity.identity(found, ecu)
            if (found.identity.complete) {
                if (resolved is CarIdentity.Known) {
                    val restored = choices.value.or(remembered[resolved.vin])
                    if (restored.mainEcu != choices.value.mainEcu) ecu = MainEcu.of(found, restored.mainEcu)
                    choices.value = restored
                    remembered[resolved.vin] = restored
                }
                pending = Choices()
            }
            known.value = found
            main.value = ecu
            car.value = resolved
            inUse.value = fileFor(found, files)
            // Standard readings can begin immediately. An inherited file must wait for the car check.
            val checking = before.protocol is Evidence.Known && !found.identity.complete
            val available = resolver.resolve(found, if (checking) null else inUse.value?.file)
            offered.value = available
            offer.value = Offer(found.vehicle, available, (ecu as? MainEcu.Found)?.ecu)
            show()
            needsPages
        }

        try {
            coroutineScope {
                publish { searchCurrent = { launch { discovery.run() } } }
                launch { monitor.run() }
                launch { combine(monitor.readings, wishes) { _, _ -> }.collect { show() } }
                launch {
                    combine(discovery.result, choices) { found, _ -> found }.collect { snapshot ->
                        // Loading the catalogue can read resources. Keep it outside the repository lock.
                        val files = if (snapshot.identity.calibrationsByEcu.isEmpty()) emptyList() else catalogue
                        if (evaluate(files)) launch { discovery.fillAfterMove() }
                    }
                }
                launch {
                    combine(offer, wishes) { offer, wanted ->
                        val places = offer.capabilities.associateBy { it.key }
                        offer.vehicle to buildMap {
                            for ((key, every) in wanted) places[offer.locate(key)]?.let { merge(it, every, ::minOf) }
                        }
                    }.distinctUntilChanged().collect { (vehicle, wanted) -> monitor.want(wanted, vehicle) }
                }
                combine(session.car, session.pageZero) { car, page ->
                    (car as? CarState.Answering)?.let { it.protocol to page?.sequence }
                }.distinctUntilChanged().collect { if (it != null) launch { discovery.run() } }
            }
        } finally {
            // The monitor has cleared its samples, even when the application scope was cancelled.
            publish {
                searchCurrent = null
                offered.value = emptyList()
                pending = Choices()
                known.value = discovery.result.value.reopened()
                show()
            }
        }
    }
}

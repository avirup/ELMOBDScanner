package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.vehicles.VehicleFile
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

// One value of one ECU. It names no car, so a screen can keep its choice when the car changes.
data class ValueKey(val ecu: String, val id: String)

// The one object the app talks to. Everything it shows is worked out from the connection, what the car said,
// the chosen file and the wishes. Give it a scope off the UI thread, because the first use reads a data file.
class ScannerRepository(scope: CoroutineScope, private val time: TimeSource = TimeSource.Monotonic,
                        logDispatcher: CoroutineDispatcher = Dispatchers.IO, log: ((WireEvent) -> Unit)? = null,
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
    private var selection = MutableStateFlow<VehicleFile?>(null)
    private val wishes = MutableStateFlow<Map<ValueKey, Duration>>(emptyMap())

    val connection: StateFlow<ScannerState> = engine.state
    // What this car has said so far, also after a reconnect.
    val discovered: StateFlow<DiscoveryResult> = known.asStateFlow()
    val identity: StateFlow<CarIdentity> = car.asStateFlow()
    // Everything that can be read now.
    val capabilities: StateFlow<List<Capability>> = offered.asStateFlow()
    val readings: StateFlow<Map<ValueKey, Reading>> = shown.asStateFlow()

    init {
        scope.launch {
            engine.state.map { (it as? ScannerState.Connected)?.session }.distinctUntilChanged()
                .collectLatest { session -> if (session != null) serve(session) }
        }
    }

    // Always a new car, because nobody has recognised it yet.
    fun connect(transports: TransportFactory, hint: Protocol? = null) = synchronized(lock) {
        // Each explicit target owns its choice, including one made while disconnected.
        if (hasTarget) selection = MutableStateFlow(null)
        hasTarget = true
        slot = VehicleSlot()
        searchCurrent = null
        car.value = CarIdentity.Unknown
        shown.value = emptyMap()
        offered.value = emptyList()
        known.value = DiscoveryResult(slot.scope)
        engine.connect(transports, hint, slot)
    }

    fun disconnect() = synchronized(lock) {
        hasTarget = false
        selection = MutableStateFlow(null)
        searchCurrent = null
        engine.disconnect()
    }

    // A search belongs to the session on which it was requested.
    fun search() { synchronized(lock) { searchCurrent?.invoke() } }

    // The driver's choice. Null means that no file fits.
    fun choose(file: VehicleFile?) = synchronized(lock) { selection.value = file }

    // Replaces the previous wishes. They stay when the car or the connection changes.
    fun want(wanted: Map<ValueKey, Duration>) {
        require(wanted.values.all { it.isPositive() && it.isFinite() }) { "An interval must be finite and positive" }
        wishes.value = wanted.toMap()
    }

    private class Offer(val vehicle: VehicleScope, val capabilities: List<Capability>)

    private suspend fun serve(session: ScannerSession) {
        val (before, file) = synchronized(lock) {
            if (!hasTarget || slot !== session.slot) return
            known.value to selection
        }
        val resolver = CapabilityResolver()
        val identity = IdentityResolver(before)
        val discovery = DiscoveryEngine(session, before, now)
        val monitor = LiveMonitor(session, time, now)
        val offer = MutableStateFlow(Offer(before.vehicle, emptyList()))

        // Explicit connect can replace the car before collectLatest cancels this session.
        fun publish(change: () -> Unit) = synchronized(lock) { if (slot === session.slot) change() }
        fun show() = publish {
            shown.value = monitor.readings.value.filterValues { it.capability.vehicle === known.value.vehicle }
        }
        // Reads the current state itself, so a late signal cannot bring back an older one. True for another car.
        fun evaluate(): Boolean = synchronized(lock) {
            if (slot !== session.slot) return false
            var found = discovery.result.value
            val other = identity.isOtherCar(found, MainEcu.of(found))
            if (other) {
                file.value = null
                discovery.startOver()
                found = discovery.result.value
            }
            val available = resolver.resolve(found, file.value)
            known.value = found
            car.value = identity.identity(found, MainEcu.of(found))
            offered.value = available
            offer.value = Offer(found.vehicle, available)
            show()
            other
        }

        try {
            coroutineScope {
                publish { searchCurrent = { launch { discovery.run() } } }
                launch { monitor.run() }
                launch { monitor.readings.collect { show() } }
                launch {
                    combine(discovery.result, file) { _, _ -> }.collect {
                        // Pages that were known of the first car are missing now. The first call may only join
                        // the pass that is ending.
                        if (evaluate()) launch { repeat(2) { discovery.run() } }
                    }
                }
                launch {
                    combine(offer, wishes) { offer, wanted ->
                        offer.vehicle to buildMap {
                            for (one in offer.capabilities) wanted[one.key]?.let { put(one, it) }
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
                known.value = discovery.result.value.reopened()
                show()
            }
        }
    }
}

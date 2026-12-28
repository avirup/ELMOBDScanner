package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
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
val Capability.key get() = ValueKey(ecu, measurement.id)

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
    private val file = MutableStateFlow<VehicleFile?>(null)
    private val wishes = MutableStateFlow<Map<ValueKey, Duration>>(emptyMap())

    private val resolver by lazy { CapabilityResolver() }

    val connection: StateFlow<ScannerState> = engine.state
    // What this car has said so far, also after a reconnect.
    val discovered: StateFlow<DiscoveryResult> = known.asStateFlow()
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
        val vehicle = VehicleScope()
        searchCurrent = null
        shown.value = emptyMap()
        offered.value = emptyList()
        known.value = DiscoveryResult(vehicle)
        engine.connect(transports, hint, vehicle)
    }

    fun disconnect() = engine.disconnect()

    // A search belongs to the session on which it was requested.
    fun search() { synchronized(lock) { searchCurrent?.invoke() } }

    // The driver's choice. Null means that no file fits.
    fun choose(file: VehicleFile?) { this.file.value = file }

    // Replaces the previous wishes. They stay when the car or the connection changes.
    fun want(wanted: Map<ValueKey, Duration>) {
        wanted.checkIntervals()
        wishes.value = wanted.toMap()
    }

    private suspend fun serve(session: ScannerSession) {
        val vehicle = session.vehicle
        val before = known.value.takeIf { it.vehicle === vehicle } ?: return
        val discovery = DiscoveryEngine(session, before, now)
        val monitor = LiveMonitor(session, vehicle, time, now)

        // Explicit connect can replace the vehicle before collectLatest cancels this session.
        fun publish(change: () -> Unit) = synchronized(lock) {
            if (known.value.vehicle === vehicle) change()
        }
        fun samples() = buildMap {
            for (reading in monitor.readings.value.values) put(reading.capability.key, reading)
        }

        try {
            coroutineScope {
                publish { searchCurrent = { launch { discovery.run() } } }
                launch { monitor.run() }
                launch { monitor.readings.collect { publish { shown.value = samples() } } }
                launch {
                    combine(discovery.result, file) { found, chosen ->
                        val available = resolver.resolve(found, chosen)
                        publish {
                            known.value = found
                            offered.value = available
                        }
                        available
                    }.combine(wishes) { available, wanted ->
                        buildMap {
                            for (one in available) wanted[one.key]?.let { put(one, it) }
                        }
                    }.collect { monitor.want(it) }
                }
                session.car.map { (it as? CarState.Answering)?.protocol }.distinctUntilChanged()
                    .collect { if (it != null) discovery.run() }
            }
        } finally {
            // The monitor has cleared its samples, even when the application scope was cancelled.
            publish {
                searchCurrent = null
                shown.value = samples()
                offered.value = emptyList()
                known.value = discovery.result.value.reopened()
            }
        }
    }
}

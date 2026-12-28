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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// One value of one ECU. It names no car, so a screen can keep its choice when the car changes.
data class ValueKey(val ecu: String, val id: String)
val Capability.key get() = ValueKey(ecu, measurement.id)

// The one object the app talks to. Everything it shows is worked out from the connection, what the car said,
// the chosen file and the wishes. Give it a scope off the UI thread, because the first use reads a data file.
@OptIn(ExperimentalCoroutinesApi::class)
class ScannerRepository(private val scope: CoroutineScope, private val time: TimeSource = TimeSource.Monotonic,
                        logDispatcher: CoroutineDispatcher = Dispatchers.IO, log: ((WireEvent) -> Unit)? = null,
                        private val now: () -> Long = System::currentTimeMillis) {
    // What runs on one connection. The last one stays, so that its cleared values can still be listed.
    private class Live(val vehicle: VehicleScope, val monitor: LiveMonitor, val discovery: DiscoveryEngine)

    private val engine = ConnectionEngine(scope, time, logDispatcher, log)
    private val live = MutableStateFlow<Live?>(null)
    private val known = MutableStateFlow(DiscoveryResult(VehicleScope()))
    private val file = MutableStateFlow<VehicleFile?>(null)
    private val wishes = MutableStateFlow<Map<ValueKey, Duration>>(emptyMap())

    private val resolver by lazy { CapabilityResolver() }

    val connection: StateFlow<ScannerState> = engine.state
    // What this car has said so far, also after a reconnect.
    val discovered: StateFlow<DiscoveryResult> = known.asStateFlow()
    // Everything that can be read now.
    val capabilities: StateFlow<List<Capability>> = combine(known, file) { found, chosen -> resolver.resolve(found, chosen) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    // Only wanted values that this car offers. A value that is missing here cannot be read.
    val readings: StateFlow<Map<ValueKey, Reading>> = live.flatMapLatest { it?.monitor?.readings ?: flowOf(emptyMap()) }
        .map { all -> all.mapKeys { (fact) -> ValueKey(fact.ecu, fact.measurementId) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    init {
        scope.launch {
            engine.state.map { (it as? ScannerState.Connected)?.session }.distinctUntilChanged()
                .collectLatest { session -> if (session != null) serve(session) }
        }
        scope.launch {
            combine(capabilities, wishes, live) { offered, wanted, now -> Triple(offered, wanted, now) }
                .collect { (offered, wanted, now) ->
                    // While the car changes, these can briefly belong to different ones.
                    now?.monitor?.want(buildMap {
                        for (one in offered) if (one.vehicle === now.vehicle) wanted[one.key]?.let { put(one, it) }
                    })
                }
        }
    }

    // Always a new car, because nobody has recognised it yet.
    fun connect(transports: TransportFactory, hint: Protocol? = null) {
        val vehicle = VehicleScope()
        known.value = DiscoveryResult(vehicle)
        engine.connect(transports, hint, vehicle)
    }

    fun disconnect() = engine.disconnect()

    // Looks for a car that did not answer, and asks again for what is still missing.
    fun search() {
        scope.launch { live.value?.discovery?.run() }
    }

    // The driver's choice. Null means that no file fits.
    fun choose(file: VehicleFile?) { this.file.value = file }

    // Replaces the previous wishes. They stay when the car or the connection changes.
    fun want(wanted: Map<ValueKey, Duration>) {
        require(wanted.values.all { it.isPositive() && it.isFinite() }) { "An interval must be positive" }
        wishes.value = wanted.toMap()
    }

    private suspend fun serve(session: ScannerSession): Unit = coroutineScope {
        val vehicle = session.vehicle
        val before = known.value.takeIf { it.vehicle === vehicle } ?: DiscoveryResult(vehicle)
        val discovery = DiscoveryEngine(session, before.reopened(), now)
        val monitor = LiveMonitor(session, vehicle, time, now)
        live.value = Live(vehicle, monitor, discovery)
        launch { monitor.run() }
        // A late result of the previous car must not replace the new one.
        launch { discovery.result.collect { result -> known.update { if (it.vehicle === vehicle) result else it } } }
        // The session finds the car by itself. This also runs again when a silent car comes back.
        launch { session.car.map { it is CarState.Answering }.distinctUntilChanged().collect { if (it) discovery.run() } }
    }
}

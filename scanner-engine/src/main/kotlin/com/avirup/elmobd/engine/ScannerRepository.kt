package com.avirup.elmobd.engine

import com.avirup.elmobd.core.AdapterScope
import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.AdapterRecord
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.CarStore
import com.avirup.elmobd.vehicles.GaugeLimits
import com.avirup.elmobd.vehicles.Garage
import com.avirup.elmobd.vehicles.Tuning
import com.avirup.elmobd.vehicles.VehicleFile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
                        store: CarStore? = null, tripStore: TripStore? = null, scanStore: ScanStore? = null,
                        private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private var searchCurrent: (() -> Unit)? = null
    private var declineCurrent: (() -> Boolean)? = null
    private val engine = ConnectionEngine(scope, time, logDispatcher, log)
    private val offered = MutableStateFlow<List<Capability>>(emptyList())
    private val shown = MutableStateFlow<Map<ValueKey, Reading>>(emptyMap())
    private val known = MutableStateFlow(DiscoveryResult(VehicleScope()))
    private val car = MutableStateFlow<CarIdentity>(CarIdentity.Unknown)
    private var slot = VehicleSlot()
    private var hasTarget = false
    private val main = MutableStateFlow<MainEcu>(MainEcu.Open(emptySet()))
    private val saved = SavedCars(scope, logDispatcher, store)
    private val mine = CurrentCar(saved)
    private var adapterName: String? = null
    private val catalogue by lazy { files().toList() }
    private val wishes = MutableStateFlow(Wanted())

    val trip = TripSession(scope, logDispatcher, time, tripStore, now)
    val diagnostics = DiagnosticSession(scope, logDispatcher, trip, scanStore, now)
    val connection: StateFlow<ScannerState> = engine.state
    // What this car has said so far, also after a reconnect.
    val discovered: StateFlow<DiscoveryResult> = known.asStateFlow()
    val identity: StateFlow<CarIdentity> = car.asStateFlow()
    // Open with several candidates means that the driver has to choose.
    val mainEcu: StateFlow<MainEcu> = main.asStateFlow()
    val selectedFile: StateFlow<SelectedFile?> = mine.inUse.asStateFlow()
    // Limits and gearing of the connected car. See gaugeLimits.
    val tuning: StateFlow<Tuning> = mine.tuning.asStateFlow()
    // Null until they were read from the disk.
    val cars: StateFlow<Map<String, CarRecord>?> = saved.all
    // The record of the connected car. Null for a car that is not saved.
    val currentCar: StateFlow<String?> = mine.id.asStateFlow()
    val storageProblem: StateFlow<StorageProblem?> = saved.problem
    // Everything that can be read now.
    val capabilities: StateFlow<List<Capability>> = offered.asStateFlow()
    val readings: StateFlow<Map<ValueKey, Reading>> = shown.asStateFlow()
    val history = LiveHistory(time)
    private val learner = GearLearner()

    init {
        scope.launch {
            engine.state.map { (it as? ScannerState.Connected)?.session }.distinctUntilChanged()
                .collectLatest { session -> if (session != null) serve(session) }
        }
    }

    // Always a new car until it is recognised. Then what is saved about it returns. The address lets the app
    // remember the adapter.
    fun connect(transports: TransportFactory, address: String? = null, name: String? = null) = synchronized(lock) {
        if (trip.state.value.active) return@synchronized
        trip.ready(null)
        diagnostics.ready(null)
        // A choice made while disconnected belongs to this car.
        if (hasTarget) mine.clear() else mine.leave()
        hasTarget = true
        slot = VehicleSlot(adapter = address?.let(::AdapterScope))
        adapterName = name
        searchCurrent = null
        declineCurrent = null
        car.value = CarIdentity.Unknown
        main.value = MainEcu.Open(emptySet())
        shown.value = emptyMap()
        offered.value = emptyList()
        known.value = DiscoveryResult(slot.scope)
        history.follow(slot.scope)
        engine.connect(transports, address?.let(saved::hint), slot)
    }

    fun disconnect() = synchronized(lock) {
        trip.stop()
        trip.ready(null)
        diagnostics.ready(null)
        hasTarget = false
        mine.clear()
        searchCurrent = null
        declineCurrent = null
        engine.disconnect()
    }

    // A search belongs to the session on which it was requested.
    fun search() { synchronized(lock) { searchCurrent?.invoke() } }

    private fun decide(change: Choices) {
        if (hasTarget) mine.decide(change, known.value, slot.adapter?.address)
        else mine.choices.value = change.or(mine.choices.value)
    }

    // Null explicitly declines a file. Choosing the automatic selection confirms it.
    fun choose(file: VehicleFile?) = synchronized(lock) {
        mine.inUse.value = file?.let { SelectedFile(it, byApp = false, noticeDue = false) }
        decide(Choices(file = Choices.FileChoice(file)))
    }

    fun chooseMainEcu(ecu: String) = synchronized(lock) {
        val open = main.value as? MainEcu.Open ?: return@synchronized
        if (hasTarget && ecu in open.candidates) decide(Choices(mainEcu = ecu))
    }

    // A delayed acknowledgement cannot dismiss a newer selection.
    fun noticeShown(selection: SelectedFile) = synchronized(lock) { mine.noticeShown(selection) }

    private val mainEcuNow get() = (main.value as? MainEcu.Found)?.ecu

    // "This is my car", for one without a VIN. It becomes a new saved car, or the existing one with this id.
    // False when the VIN belongs to another car, or when the car has not been asked yet.
    fun confirmCar(id: String? = null): Boolean = synchronized(lock) {
        hasTarget && mine.confirm(known.value, mainEcuNow, slot.adapter?.address, id)
    }

    // "This is another car", for one that was recognised without a VIN.
    fun declineCar(): Boolean = synchronized(lock) { hasTarget && declineCurrent?.invoke() == true }

    // The driver's own limits of one gauge, for the connected car. Null returns to those of the vehicle file.
    fun setLimits(id: String, limits: GaugeLimits?): Boolean = synchronized(lock) {
        if (!hasTarget || limits != null && !limits.possible) return@synchronized false
        val now = mine.tuning.value
        mine.tune(now.copy(limits = if (limits == null) now.limits - id else now.limits + (id to limits)))
        true
    }

    fun updateGarage(id: String, before: Garage, after: Garage): Boolean = synchronized(lock) {
        val car = saved.all.value?.get(id) ?: return@synchronized false
        if (car.garage != before) return@synchronized false
        saved.put(car.copy(garage = after))
        true
    }

    // A blank name removes it.
    fun renameCar(id: String, name: String) = synchronized(lock) {
        saved.all.value?.get(id)?.let { saved.put(it.copy(name = name.trim().ifEmpty { null })) }
        Unit
    }

    // A connected car stays forgotten until the next connection.
    fun forgetCar(id: String) = synchronized(lock) { mine.forget(id) }

    // Replaces the previous wishes. They stay when the car or the connection changes.
    // How often each value is asked follows from the priority list.
    fun want(wanted: Wanted) { wishes.value = wanted }
    fun want(shown: Set<ValueKey>) = want(Wanted(shown.toSet()))

    // Learning starts again from nothing.
    fun forgetGearing() = synchronized(lock) {
        learner.clear()
        mine.tune(mine.tuning.value.copy(gearing = emptyList(), progress = null))
    }

    // The gear right now. It gets old within seconds, so a screen asks again and again. It needs the wish for GEAR,
    // ENGINE_SPEED and ROAD_SPEED of the main ECU.
    fun gear(): Gear = synchronized(lock) {
        GearResolver.reported(shown.value[ValueKey(null, GEAR)])?.let { return Gear(it) }
        val ecu = mainEcuNow ?: return Gear()
        val ratios = gearing(mine.tuning.value, mine.inUse.value?.file)
        val offers = offered.value
        // Learning needs both speeds, and is not needed when the ECU knows the gear.
        if (ratios.isEmpty()) return Gear(learning = offers.none { it.measurement.id == GEAR } &&
            listOf(ENGINE_SPEED, ROAD_SPEED).all { id -> offers.any { it.key == ValueKey(ecu, id) } })
        Gear(GearResolver.calculated(history.points(ValueKey(ecu, ENGINE_SPEED), 5.seconds), history.points(ValueKey(ecu, ROAD_SPEED), 5.seconds),
            history.now, ratios)?.toString())
    }

    private class Offer(val vehicle: VehicleScope, val capabilities: List<Capability>, val main: String?) {
        // Often only the gearbox knows the gear.
        private val gear = capabilities.filter { it.measurement.id == GEAR }.let { all -> all.find { it.ecu == main } ?: all.singleOrNull() }?.key
        fun locate(key: ValueKey) = if (key.ecu != null) key else if (key.id == GEAR) gear else main?.let { key.copy(ecu = it) }
        fun locate(wanted: Wanted) = Wanted(wanted.shown.mapNotNull { locate(it) }.toSet(), wanted.large?.let { locate(it) })
    }

    // Loading the catalogue can read resources. Do it outside the lock, and only when it is needed.
    private fun filesFor(found: DiscoveryResult) =
        if (found.identity.calibrationsByEcu.isEmpty() && saved.list.none { it.file?.id != null }) emptyList() else catalogue

    private fun rememberAdapter(found: DiscoveryResult) {
        val address = slot.adapter?.address ?: return
        val bus = found.protocol as? Evidence.Known ?: return
        saved.put(AdapterRecord(address, adapterName, bus.origin.adapter?.text, bus.value, bus.origin.at ?: return))
    }

    private suspend fun serve(session: ScannerSession) {
        val before = synchronized(lock) {
            if (!hasTarget || slot !== session.slot) return
            known.value
        }
        val resolver = CapabilityResolver()
        var refresh = {}
        // Asking for the VIN first can only help when a car with a VIN is saved.
        val discovery = DiscoveryEngine(session, before, { saved.list.any { it.vin != null } }, { refresh() }, now)
        // The scope whose saved facts were added.
        var joined: VehicleScope? = null
        val monitor = LiveMonitor(session, time, now).also {
            it.trip = trip
            it.history = history
        }
        val offer = MutableStateFlow(Offer(before.vehicle, emptyList(), null))

        // Explicit connect can replace the car before collectLatest cancels this session.
        fun publish(change: () -> Unit) = synchronized(lock) { if (slot === session.slot) change() }
        fun show() = publish {
            val samples = monitor.readings.value
            shown.value = buildMap {
                for (key in wishes.value.all) samples[offer.value.locate(key)]
                    ?.takeIf { it.capability.vehicle === known.value.vehicle }?.let { put(key, it) }
            }
        }
        fun grow() = publish {
            val rpm = offer.value.locate(ValueKey(null, ENGINE_SPEED)) ?: return@publish
            val now = mine.tuning.value
            if (gaugeLimits(ENGINE_SPEED, now.copy(rpmTop = null), mine.inUse.value?.file).high != null) return@publish
            grownTop(history.points(rpm, 5.seconds).map { it.value }, now.rpmTop)?.let { mine.tune(now.copy(rpmTop = it)) }
        }
        fun learn() = publish {
            val main = mainEcuNow
            if (!hasTarget || !known.value.identity.complete || !saved.loaded) return@publish
            val now = mine.tuning.value
            learner.follow(known.value.vehicle, main, now.progress, mine.id.value)
            // The file knows better.
            if (main == null || !mine.inUse.value?.file?.gearing.isNullOrEmpty()) return@publish
            if (!learner.read(history.points(ValueKey(main, ENGINE_SPEED), 10.seconds), history.points(ValueKey(main, ROAD_SPEED), 10.seconds))) return@publish
            val ratios = learner.gearing(now.gearing)
            // Once confident, save ratios alone to avoid rewriting the car on every shift.
            mine.tune(now.copy(gearing = ratios, progress = if (ratios.isEmpty()) learner.progress() else null))
        }
        // Reads the current state itself, so a late signal cannot bring back an older one.
        fun evaluate(files: List<VehicleFile>): Unit = synchronized(lock) {
            // A closing session must not bring back the choices that disconnect() removed.
            if (!hasTarget || slot !== session.slot) return
            var found = discovery.result.value
            var ecu = MainEcu.of(found, mine.choices.value.mainEcu)
            if (IdentityResolver.isOtherCar(known.value, found, ecu)) {
                trip.stop(TripEnd.Changed)
                mine.clear()
                found = discovery.startOver()
                ecu = MainEcu.of(found, mine.choices.value.mainEcu)
            }
            val record = mine.recognise(found, (ecu as? MainEcu.Found)?.ecu, slot.adapter?.address)
            if (record != null) {
                if (joined !== found.vehicle) {
                    joined = found.vehicle
                    discovery.join(record.facts)
                    found = discovery.result.value
                }
                mine.restore(record, files)
                ecu = MainEcu.of(found, mine.choices.value.mainEcu)
            }
            known.value = found
            history.follow(found.vehicle)
            main.value = ecu
            car.value = IdentityResolver.identity(found, ecu)
            mine.select(found, files)
            // Standard readings can begin immediately. An inherited file must wait for the car check.
            val checking = before.protocol is Evidence.Known && !found.identity.complete
            val available = resolver.resolve(found, if (checking) null else mine.inUse.value?.file)
            val search = discovery.completedSearch
            val link = if (found.identity.complete && search != 0L && session.pageZero.value?.search == search &&
                session.car.value is CarState.Answering && available.any { it.request.isStandard }) {
                TripLink(session, search, found.vehicle, record?.id,
                    record?.name ?: mine.inUse.value?.file?.name ?: "Unknown car", mainEcuNow) {
                    record?.id?.let { saved.all.value?.get(it)?.garage?.model }
                }
            } else null
            trip.ready(link)
            diagnostics.ready(link?.let { ScanTarget(it, found) })
            if (found.identity.complete) {
                if (record != null) mine.save(record, found)
                rememberAdapter(found)
            }
            offered.value = available
            offer.value = Offer(found.vehicle, available, (ecu as? MainEcu.Found)?.ecu)
            show()
        }

        try {
            coroutineScope {
                publish {
                    searchCurrent = { launch { discovery.run() } }
                    declineCurrent = {
                        val found = discovery.result.value
                        if (!found.identity.complete || !mine.decline(found, mainEcuNow)) false else {
                            // A new confirmation can follow immediately. Drop the old copy before returning.
                            trip.stop(TripEnd.Changed)
                            val fresh = discovery.startOver()
                            known.value = fresh
                            history.follow(fresh.vehicle)
                            main.value = MainEcu.of(fresh)
                            car.value = IdentityResolver.identity(fresh, main.value)
                            shown.value = emptyMap()
                            offered.value = emptyList()
                            monitor.want(emptyMap(), fresh.vehicle)
                            if (fresh.unresolved.isNotEmpty()) launch { discovery.run() }
                            true
                        }
                    }
                }
                launch { monitor.run() }
                launch {
                    combine(monitor.readings, wishes) { _, _ -> }.collect {
                        show()
                        grow()
                        learn()
                    }
                }
                refresh = { evaluate(filesFor(discovery.result.value)) }
                launch {
                    combine(discovery.result, mine.choices, mine.refused, mine.id, saved.all) { _, _, _, _, _ -> }
                        .collect { refresh() }
                }
                launch {
                    combine(offer, wishes, trip.state.map { it.polling }.distinctUntilChanged()) { offer, wanted, recording ->
                        offer.vehicle to PollingDemand.of(offer.capabilities, offer.locate(wanted), recording)
                    }.distinctUntilChanged().collect { (vehicle, demand) ->
                        monitor.want(demand, vehicle)
                    }
                }
                launch {
                    session.car.collect { state ->
                        if (state !is CarState.Answering) publish { diagnostics.ready(null) }
                        when (state) {
                            is CarState.Answering -> refresh()
                            is CarState.Quiet -> trip.lost(false)
                            else -> trip.lost(true)
                        }
                    }
                }
                val workers = this
                launch {
                    session.car.collectLatest { state ->
                        if (state is CarState.Silent || state is CarState.Searching || state is CarState.Unreadable) {
                            while (session.slot.recording.value) {
                                delay(Timing.RETRY)
                                if (session.slot.recording.value) workers.launch { discovery.run() }
                            }
                        }
                    }
                }
                combine(session.car, session.pageZero) { car, page ->
                    (car as? CarState.Answering)?.let { it.protocol to page?.sequence }
                }.distinctUntilChanged().collect { if (it != null) launch { discovery.run() } }
            }
        } finally {
            // The monitor has cleared its samples, even when the application scope was cancelled.
            publish {
                trip.lost(true)
                diagnostics.ready(null)
                searchCurrent = null
                declineCurrent = null
                offered.value = emptyList()
                known.value = discovery.result.value.reopened()
                show()
            }
        }
    }
}

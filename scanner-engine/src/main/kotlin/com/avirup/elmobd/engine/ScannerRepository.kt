package com.avirup.elmobd.engine

import com.avirup.elmobd.core.IdentityRequests
import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.vehicles.BlockSearch
import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.AdapterRecord
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.CarStore
import com.avirup.elmobd.vehicles.FindingsStore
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
                        playgroundStore: PlaygroundStore? = null, findingsStore: FindingsStore? = null,
                        private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private val engine = ConnectionEngine(scope, time, logDispatcher, log)
    private val offered = MutableStateFlow<List<Capability>>(emptyList())
    private val shown = MutableStateFlow<Map<ValueKey, Reading>>(emptyMap())
    private val finished = MutableStateFlow(false)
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
    val playground = PlaygroundSession(scope, logDispatcher, time, trip, playgroundStore, now)
    val findings = FindingsBook(scope, logDispatcher, findingsStore, saved.all)
    // A trip or a recording of the Playground. It keeps the connection when the driver leaves the app.
    val recording get() = trip.state.value.active || playground.state.value.recording
    val connection: StateFlow<ScannerState> = engine.state
    val discoveryComplete = finished.asStateFlow()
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
    fun retryStorage() = saved.retry()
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
        if (recording) return@synchronized
        trip.ready(null)
        playground.lost(true)
        discoveryLost()
        // A choice made while disconnected belongs to this car.
        if (hasTarget) mine.clear() else mine.leave()
        hasTarget = true
        slot = VehicleSlot(address = address)
        adapterName = name
        car.value = CarIdentity.Unknown
        main.value = MainEcu.Open(emptySet())
        shown.value = emptyMap()
        offered.value = emptyList()
        known.value = DiscoveryResult(slot.scope)
        history.follow(slot.scope)
        engine.connect(transports, address?.let(saved::hint), slot)
    }

    private fun discoveryLost() {
        finished.value = false
        diagnostics.ready(null)
    }

    fun disconnect() = synchronized(lock) {
        trip.stop()
        trip.ready(null)
        playground.stop()
        playground.lost(true)
        discoveryLost()
        hasTarget = false
        mine.clear()
        engine.disconnect()
    }

    private fun decide(change: Choices) {
        if (hasTarget) mine.decide(change, known.value, slot.address)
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
        hasTarget && mine.confirm(known.value, mainEcuNow, slot.address, id)
    }

    // The driver's own limits of one gauge, for the connected car. Null returns to those of the vehicle file.
    fun setLimits(id: String, limits: GaugeLimits?): Boolean = synchronized(lock) {
        if (!hasTarget || limits != null && !limits.possible) return@synchronized false
        val now = mine.tuning.value
        mine.tune(now.copy(limits = if (limits == null) now.limits - id else now.limits + (id to limits)))
        true
    }

    // Store the complete edit before applying any live file change.
    class FileEdit(val file: VehicleFile?)

    fun editCar(before: CarRecord, garage: Garage, name: String, choice: FileEdit?): Boolean = synchronized(lock) {
        val car = saved.all.value?.get(before.id) ?: return@synchronized false
        if (car.garage != before.garage || car.name != before.name || car.file != before.file) return@synchronized false
        val decision = choice?.let { CarRecord.FileDecision(it.file?.id) } ?: car.file
        saved.put(car.copy(garage = garage, name = name.trim().ifEmpty { null }, file = decision))
        if (choice != null && mine.id.value == car.id) choose(choice.file)
        true
    }

    fun updateGarage(id: String, before: Garage, after: Garage): Boolean = synchronized(lock) {
        val car = saved.all.value?.get(id) ?: return@synchronized false
        if (car.garage != before) return@synchronized false
        saved.put(car.copy(garage = after))
        true
    }

    // A connected car stays forgotten until the next connection.
    fun forgetCar(id: String) = synchronized(lock) { mine.forget(id) }

    // Looks for blocks that no vehicle file lists, in every ECU that answers. Only for a saved car, because what it finds
    // belongs to one. It goes on where it was stopped. False when it cannot start.
    suspend fun findBlocks(): Boolean {
        val ecus = synchronized(lock) { known.value.ecus.sortedBy { it != mainEcuNow } }
        return scan(ecus.flatMap { ecu -> BlockCourse.services.map { ecu to it } }, null)
    }

    // Every block number of one service, which can take hours. What was already tried is left out unless "again" is set.
    suspend fun checkBlocks(ecu: String, service: Int, check: FullCheck): Boolean =
        ecu in known.value.ecus && scan(listOf(ecu to service), check)

    private suspend fun scan(what: List<Pair<String, Int>>, full: FullCheck?): Boolean {
        val car = synchronized(lock) { mine.id.value } ?: return false
        val before = findings.open(car)?.searches ?: return false
        val searches = what.map { (ecu, service) -> before.find { it.ecu == ecu && it.service == service } ?: BlockSearch(ecu, service) }
        // The driver may have changed the car in the meantime.
        return synchronized(lock) {
            mine.id.value == car && playground.scan(searches, full) { search -> findings.change(car) { it.searched(search) } }
        }
    }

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

    // What the polling engine gets: values, and whole blocks for the Playground.
    private data class Asked(val values: Map<Capability, Urgency>, val blocks: Map<Block, Urgency> = emptyMap())

    private class Offer(val capabilities: List<Capability>, val main: String?) {
        // Often only the gearbox knows the gear.
        private val gear = capabilities.filter { it.measurement.id == GEAR }.let { all -> all.find { it.ecu == main } ?: all.singleOrNull() }?.key
        fun locate(key: ValueKey) = if (key.ecu != null) key else if (key.id == GEAR) gear else main?.let { key.copy(ecu = it) }
        fun locate(wanted: Wanted) = Wanted(wanted.shown.mapNotNull { locate(it) }.toSet(), wanted.large?.let { locate(it) })
    }

    // Loading the catalogue can read resources. Do it outside the lock, and only when it is needed.
    private fun filesFor(found: DiscoveryResult) =
        if (found.identity.calibrationsByEcu.isEmpty() && saved.list.none { car ->
            car.file?.id != null || car.facts.ecus.values.any { it.calibrations != null }
        }) emptyList() else catalogue

    private fun rememberAdapter(found: DiscoveryResult) {
        val address = slot.address ?: return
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
        // Address the same engine for discovery and matching when the driver resolved a tie before.
        fun chosenEcu(snapshot: DiscoveryResult) = mine.choices.value.mainEcu ?:
            snapshot.identity.freshVin(null)?.let { saved.byVin(it)?.mainEcu }
        val discovery = DiscoveryEngine(session, before, { mine.retryFile?.identity ?: IdentityRequests() }, { refresh() }, ::chosenEcu, now)
        // Whether the saved facts of this car were added.
        var joined = false
        var awaitingVin = false
        val monitor = LiveMonitor(session, time, now).also {
            it.trip = trip
            it.history = history
            it.playground = playground
        }
        val offer = MutableStateFlow(Offer(emptyList(), null))

        // Explicit connect can replace the car before collectLatest cancels this session.
        fun publish(change: () -> Unit) = synchronized(lock) { if (slot === session.slot) change() }
        fun show() = publish {
            val samples = monitor.readings.value
            shown.value = buildMap {
                for (key in wishes.value.all) samples[offer.value.locate(key)]?.let { put(key, it) }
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
            var ecu = MainEcu.of(found, chosenEcu(found))
            val engine = (ecu as? MainEcu.Found)?.ecu
            if (awaitingVin && found.engineSerial(engine) == null && !mine.refused.value) mine.clear()
            val record = mine.recognise(found, engine, slot.address)
            val provisional = !found.identity.complete && found.identity.freshVin(engine) == null
            awaitingVin = record != null && provisional
            if (record != null) {
                if (!joined && !provisional) {
                    joined = true
                    discovery.join(record.facts)
                    found = discovery.result.value
                }
                mine.restore(record, files)
                ecu = MainEcu.of(found, mine.choices.value.mainEcu)
            }
            known.value = found
            main.value = ecu
            car.value = IdentityResolver.identity(found, ecu, record != null)
            // A late VIN can still select another car. Use a temporary view for file matching.
            val forFile = if (awaitingVin && record != null) found.joined(record.facts.restored(found.vehicle)) else found
            mine.select(forFile, files)
            val available = resolver.resolve(found, mine.inUse.value?.file)
            val search = discovery.searchNumber
            val link = if ((record != null || found.identity.complete) && search != 0L && session.pageZero.value?.search == search &&
                session.car.value is CarState.Answering && available.any { it.request.isStandard }) {
                TripLink(session, search, record?.id,
                    record?.name ?: mine.inUse.value?.file?.name ?: "Unknown car", mainEcuNow,
                    available.any { it.ecu == mainEcuNow && it.measurement.id == ENGINE_SPEED }) {
                    record?.id?.let { saved.all.value?.get(it)?.garage?.model }
                }
            } else null
            trip.ready(link)
            playground.ready(link, found.privateIds + record?.privateIds.orEmpty())
            finished.value = search != 0L && discovery.completedSearch == search && session.pageZero.value?.search == search
            diagnostics.ready(link?.takeIf { finished.value }?.let { ScanTarget(it, found) })
            if (record != null && found.identity.complete) mine.save(record, found)
            if (finished.value) rememberAdapter(found)
            offered.value = available
            offer.value = Offer(available, (ecu as? MainEcu.Found)?.ecu)
            show()
        }

        try {
            coroutineScope {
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
                    val blocks = playground.state.map { now -> now.blocks.takeIf { now.running } }.distinctUntilChanged()
                    combine(offer, wishes, trip.state.map { it.polling }.distinctUntilChanged(), blocks) { offer, wanted, recording, blocks ->
                        if (blocks == null) Asked(PollingDemand.of(offer.capabilities, offer.locate(wanted), recording))
                        // Nothing before this connection has found the car again.
                        else if (offer.capabilities.isEmpty()) Asked(emptyMap())
                        else Asked(PollingDemand.known(offer.capabilities, offer.main), blocks.associateWith { PollingDemand.block })
                    }.distinctUntilChanged().collect { monitor.want(it.values, it.blocks) }
                }
                launch {
                    session.car.collect { state ->
                        if (state !is CarState.Answering) publish { discoveryLost() }
                        when (state) {
                            is CarState.Answering -> refresh()
                            is CarState.Quiet -> {
                                trip.lost(false)
                                playground.lost(false)
                            }
                            else -> {
                                trip.lost(true)
                                playground.lost(true)
                            }
                        }
                    }
                }
                val workers = this
                launch {
                    session.car.collectLatest { state ->
                        if (state is CarState.Silent || state is CarState.Searching || state is CarState.Unreadable) {
                            // A silent car may wake when the ignition turns on. Stay in this session.
                            fun retry() = state is CarState.Silent || session.slot.recording.value
                            while (retry()) {
                                delay(Timing.RETRY)
                                if (retry() && session.car.value == state) workers.launch { discovery.run() }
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
                playground.lost(true)
                discoveryLost()
                offered.value = emptyList()
                known.value = discovery.result.value.reopened()
                show()
            }
        }
    }
}

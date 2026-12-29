package com.avirup.elmobd.engine

import com.avirup.elmobd.core.DiscoveryResult
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.MainEcu
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.Tuning
import com.avirup.elmobd.vehicles.VehicleFile
import com.avirup.elmobd.vehicles.fits
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow

// Which saved car this is, and what the driver decided about it. Not safe for several threads: the repository
// calls it under its lock.
internal class CurrentCar(private val cars: SavedCars) {
    // The record of the connected car.
    val id = MutableStateFlow<String?>(null)
    val choices = MutableStateFlow(Choices())
    @Volatile var retryFile: VehicleFile? = null
        private set
    val inUse = MutableStateFlow<SelectedFile?>(null)
    // The driver forgot this car. Lasts until the next connection.
    val refused = MutableStateFlow(false)
    // Limits and gearing. An unsaved car keeps them until it is disconnected.
    val tuning = MutableStateFlow(Tuning())

    private val record get() = id.value?.let { cars.all.value?.get(it) }

    fun clear() {
        choices.value = Choices()
        tuning.value = Tuning()
        retryFile = null
        inUse.value = null
        leave()
    }

    fun leave() {
        id.value = null
        refused.value = false
    }

    // Wait for calibration before committing an ECU serial. Some modules echo the calibration ID.
    fun recognise(found: DiscoveryResult, main: String?, adapter: String?): CarRecord? {
        if (!cars.loaded || refused.value) return null
        val vin = found.identity.freshVin(main)
        val serial = found.engineSerial(main)
        val owner = cars.list.bySerial(serial)
        if (vin != null) {
            val known = cars.byVin(vin)
            if (!found.identity.complete) {
                if (known != null) return known
                // A new VIN may belong to a manually saved car. Wait for the serial and calibration.
                if (cars.list.any { it.vin == null && (it.engineSerial != null || adapter in it.confirmedWith) }) return null
                return CarRecord(UUID.randomUUID().toString(), vin).linked(adapter).also(cars::put)
            }
            val car = known ?: owner?.takeIf { it.vin == null }
                ?: confirmedMatch(found, adapter, serial?.value) ?: CarRecord(UUID.randomUUID().toString(), vin)
            val updated = car.copy(vin = vin, engineSerial = serial ?: car.engineSerial).linked(adapter)
            if (owner != null && owner.id != car.id) cars.transfer(updated)
            return updated
        }
        if (serial != null) {
            val match = owner ?: record?.takeIf { it.engineSerial?.value == serial.value }
            return if (found.identity.complete) match?.linked(adapter) else match
        }
        if (!found.identity.complete) return null
        return record ?: cars.list.singleOrNull { adapter in it.confirmedWith }
    }

    private fun CarRecord.linked(adapter: String?) =
        if (adapter == null || adapter in confirmedWith) this else copy(confirmedWith = confirmedWith + adapter)

    private fun confirmedMatch(found: DiscoveryResult, adapter: String?, serial: String?): CarRecord? {
        if (adapter == null) return null
        val now = found.saved()
        return cars.list.singleOrNull { car ->
            car.vin == null && adapter in car.confirmedWith &&
                (serial == null || car.engineSerial == null || car.engineSerial?.value == serial) &&
                car.facts.looksLike(now)
        }
    }

    fun restore(record: CarRecord, files: List<VehicleFile>) {
        if (id.value != null && id.value != record.id) clear()
        id.value = record.id
        tuning.value = tuning.value.over(record.tuning)
        choices.value = choices.value.or(Choices(record.file?.let { decision ->
            // A decision about a file that no longer exists counts as undecided.
            if (decision.id == null) Choices.FileChoice(null) else files.find { it.id == decision.id }?.let(Choices::FileChoice)
        }, record.mainEcu))
    }

    fun save(record: CarRecord, found: DiscoveryResult) {
        val now = choices.value
        // Before that, nothing has been selected yet.
        val sure = found.identity.complete
        cars.put(record.copy(file = now.file?.let { CarRecord.FileDecision(it.file?.id) } ?: record.file,
            mainEcu = now.mainEcu ?: record.mainEcu,
            noticeShownFor = if (sure) inUse.value?.takeIf { it.byApp && !it.noticeDue }?.file?.id else record.noticeShownFor,
            facts = if (sure) found.saved() else record.facts, tuning = tuning.value.over(record.tuning)))
    }

    // Saves it at once, even when disconnect is the very next call.
    fun tune(next: Tuning) {
        if (next == tuning.value) return
        tuning.value = next
        record?.let { cars.put(it.copy(tuning = next)) }
    }

    // Save a decision before returning, even when disconnect is the very next call.
    fun decide(change: Choices, found: DiscoveryResult, adapter: String?) {
        choices.value = change.or(choices.value)
        val main = MainEcu.of(found, choices.value.mainEcu) as? MainEcu.Found
        val record = recognise(found, main?.ecu, adapter)
        if (record != null) {
            id.value = record.id
            save(record, found)
        }
    }

    fun select(found: DiscoveryResult, files: List<VehicleFile>) {
        val choice = choices.value.file
        val candidate = if (choice != null) choice.file else matchingFile(found, files)
        // Only the retry selector can use an automatic match before saved preferences return.
        retryFile = candidate
        inUse.value = when {
            candidate == null -> null
            choice != null -> SelectedFile(candidate, byApp = false, noticeDue = false)
            !cars.loaded || (id.value == null && !found.identity.complete) -> null
            else -> inUse.value?.takeIf { it.byApp && it.file === candidate }
                ?: SelectedFile(candidate, byApp = true, noticeDue = record?.noticeShownFor != candidate.id)
        }
    }

    private fun matchingFile(found: DiscoveryResult, files: List<VehicleFile>): VehicleFile? {
        val bus = (found.protocol as? Evidence.Known)?.value ?: return null
        val codes = found.identity.calibrationsByEcu
        return if (codes.isEmpty()) null else files.singleOrNull { it.fits(bus, codes) }
    }

    // The app never selects a file silently, but once for each car and file is enough.
    fun noticeShown(selection: SelectedFile) {
        if (inUse.value !== selection || !selection.noticeDue) return
        inUse.value = selection.copy(noticeDue = false)
        record?.let { cars.put(it.copy(noticeShownFor = selection.file.id)) }
    }

    // "This is my car". False when the VIN belongs to another one.
    fun confirm(found: DiscoveryResult, main: String?, adapter: String?, with: String?): Boolean {
        if (!cars.loaded || !found.identity.complete) return false
        if (id.value != null && id.value != with) return false
        val old = with?.let { cars.all.value?.get(it) ?: return false }
        val vin = found.identity.freshVin(main)
        val serial = found.engineSerial(main)
        if (vin != null && ((old?.vin ?: vin) != vin || cars.byVin(vin)?.id?.let { it != with } == true)) return false
        if (serial != null && (cars.list.bySerial(serial)?.id?.let { it != with } == true ||
            old?.engineSerial?.let { it.value != serial.value } == true)) return false
        if (adapter == null && vin == null && serial == null) return false
        val record = old ?: CarRecord(UUID.randomUUID().toString(), facts = found.saved())
        // Learning may have begun before the driver confirmed. Confirming twice must not count it twice.
        if (id.value == null) tuning.value = tuning.value.let { it.copy(progress = it.progress?.after(record.tuning.progress)) }
        // A disconnect can beat the repository's next evaluation.
        val chosen = choices.value
        val confirmed = record.linked(adapter).copy(vin = vin ?: record.vin, engineSerial = serial ?: record.engineSerial,
            file = chosen.file?.let { CarRecord.FileDecision(it.file?.id) } ?: record.file,
            mainEcu = chosen.mainEcu ?: record.mainEcu, tuning = tuning.value.over(record.tuning),
            noticeShownFor = inUse.value?.takeIf { it.byApp && !it.noticeDue }?.file?.id ?: record.noticeShownFor)
        cars.put(confirmed)
        refused.value = false
        id.value = record.id
        return true
    }

    fun forget(forgotten: String) {
        cars.remove(forgotten)
        if (id.value != forgotten) return
        id.value = null
        tuning.value = Tuning()
        refused.value = true
    }
}

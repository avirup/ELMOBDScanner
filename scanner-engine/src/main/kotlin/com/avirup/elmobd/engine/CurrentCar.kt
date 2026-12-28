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
    val inUse = MutableStateFlow<SelectedFile?>(null)
    // The driver forgot this car or said that it is another one. Lasts until the next car or connection.
    val refused = MutableStateFlow(false)
    // Limits and gearing. An unsaved car keeps them until it is disconnected.
    val tuning = MutableStateFlow(Tuning())
    // Decisions made while it is not yet certain which car this is. They belong to the car in front of the driver.
    private var pending = Choices()

    private val record get() = id.value?.let { cars.all.value?.get(it) }

    fun clear() {
        choices.value = Choices()
        tuning.value = Tuning()
        inUse.value = null
        pending = Choices()
        leave()
    }

    // The adapter reached another car. Only decisions about that one stay.
    fun moved() {
        choices.value = pending
        tuning.value = Tuning()
        inUse.value = null
        leave()
    }

    fun leave() {
        id.value = null
        refused.value = false
    }

    fun endCheck() { pending = Choices() }

    // Null as long as this car is not certain, or not worth saving. A new record is not stored yet.
    fun recognise(found: DiscoveryResult, main: String?, adapter: String?): CarRecord? {
        if (!cars.loaded || refused.value) return null
        val sure = found.identity.complete
        val vin = if (sure) found.identity.carVin(main) else found.identity.freshVin(main)
        if (vin != null) cars.byVin(vin)?.let { return it }
        if (!sure) return null
        val here = record ?: lookalike(found, adapter)
        // A confirmed car can give its VIN later.
        return if (vin == null) here else here?.takeIf { it.vin == null }?.copy(vin = vin) ?: CarRecord(UUID.randomUUID().toString(), vin)
    }

    // The only car confirmed with this adapter that gives the same facts.
    fun lookalike(found: DiscoveryResult, adapter: String?): CarRecord? {
        val now = found.saved()
        return cars.list.singleOrNull { adapter in it.confirmedWith && it.facts.looksLike(now) }
    }

    fun restore(record: CarRecord, files: List<VehicleFile>) {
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
        } else if (!found.identity.complete) pending = change.or(pending)
    }

    fun select(found: DiscoveryResult, files: List<VehicleFile>) { inUse.value = fileFor(found, files) }

    private fun fileFor(found: DiscoveryResult, files: List<VehicleFile>): SelectedFile? {
        choices.value.file?.let { choice -> return choice.file?.let { SelectedFile(it, byApp = false, noticeDue = false) } }
        // Calibration can arrive before a remembered "no file" decision is restored.
        if (!found.identity.complete) return inUse.value
        val bus = (found.protocol as? Evidence.Known)?.value ?: return null
        val codes = found.identity.calibrationsByEcu
        if (codes.isEmpty()) return null
        val match = files.singleOrNull { it.fits(bus, codes) } ?: return null
        return inUse.value?.takeIf { it.byApp && it.file === match }
            ?: SelectedFile(match, byApp = true, noticeDue = record?.noticeShownFor != match.id)
    }

    // The app never selects a file silently, but once for each car and file is enough.
    fun noticeShown(selection: SelectedFile) {
        if (inUse.value !== selection || !selection.noticeDue) return
        inUse.value = selection.copy(noticeDue = false)
        record?.let { cars.put(it.copy(noticeShownFor = selection.file.id)) }
    }

    // "This is my car". False when the VIN belongs to another one.
    fun confirm(found: DiscoveryResult, main: String?, adapter: String?, with: String?): Boolean {
        if (adapter == null || !cars.loaded || !found.identity.complete) return false
        if (id.value != null && id.value != with) return false
        val old = with?.let { cars.all.value?.get(it) ?: return false }
        val vin = found.identity.carVin(main)
        if (vin != null && ((old?.vin ?: vin) != vin || cars.byVin(vin).let { it != null && it.id != with })) return false
        val record = old ?: CarRecord(UUID.randomUUID().toString(), facts = found.saved())
        // A disconnect can beat the repository's next evaluation.
        val chosen = choices.value
        cars.put(record.copy(vin = vin ?: record.vin, confirmedWith = record.confirmedWith + adapter,
            file = chosen.file?.let { CarRecord.FileDecision(it.file?.id) } ?: record.file,
            mainEcu = chosen.mainEcu ?: record.mainEcu, tuning = tuning.value.over(record.tuning),
            noticeShownFor = inUse.value?.takeIf { it.byApp && !it.noticeDue }?.file?.id ?: record.noticeShownFor))
        refused.value = false
        id.value = record.id
        return true
    }

    // "This is another car". A VIN settles it, so then the answer is no.
    fun decline(found: DiscoveryResult, main: String?): Boolean {
        if (id.value == null || found.identity.freshVin(main) != null) return false
        clear()
        refused.value = true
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

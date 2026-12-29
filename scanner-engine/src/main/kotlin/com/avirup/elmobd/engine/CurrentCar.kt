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
    val review = MutableStateFlow<IdentityReview?>(null)
    val suggestion = MutableStateFlow<String?>(null)
    // The driver forgot this car. Lasts until the next connection.
    val refused = MutableStateFlow(false)
    // Limits and gearing. An unsaved car keeps them until it is disconnected.
    val tuning = MutableStateFlow(Tuning())

    private val record get() = id.value?.let { cars.all.value?.get(it) }

    fun clear() {
        choices.value = Choices()
        tuning.value = Tuning()
        inUse.value = null
        leave()
    }

    fun leave() {
        id.value = null
        refused.value = false
        review.value = null
        suggestion.value = null
    }

    // Null as long as this car is not certain, or not worth saving. A new record is not stored yet.
    fun recognise(found: DiscoveryResult, main: String?, adapter: String?): CarRecord? {
        if (!cars.loaded || refused.value) return null
        val vin = found.identity.freshVin(main)
        // An early VIN can spare support pages only if no stored serial could contradict it.
        if (!found.identity.complete) {
            if (vin == null || cars.list.any { it.engineSerial != null }) return null
            return cars.list.singleOrNull { it.vin == vin }
        }
        val serial = found.engineSerial(main)
        val keys = CarMatch(cars.list, vin, serial)
        review.value = keys.review
        if (keys.review != null) return null
        // An automatic reconnect keeps the already selected record, even without fresh replies.
        val here = keys.match ?: record
        if (here != null) return here.copy(vin = vin ?: here.vin, engineSerial = serial ?: here.engineSerial)
        val candidates = cars.list.filter { adapter in it.confirmedWith }
        val suggested = candidates.singleOrNull() ?: candidates.singleOrNull { it.facts.looksLike(found.saved()) }
        suggestion.value = suggested?.id
        if (vin != null && suggested != null && suggested.vin == null && suggested.engineSerial == null &&
            suggested.facts.looksLike(found.saved())) {
            review.value = IdentityReview.Link
            return null
        }
        if (vin == null) return null
        return CarRecord(UUID.randomUUID().toString(), vin, engineSerial = serial)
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
        }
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
    fun confirm(found: DiscoveryResult, main: String?, adapter: String?, with: String?,
                approved: IdentityReview? = null): Boolean {
        if (!cars.loaded || !found.identity.complete) return false
        if (id.value != null && id.value != with) return false
        val old = with?.let { cars.all.value?.get(it) ?: return false }
        val vin = found.identity.freshVin(main)
        val serial = found.engineSerial(main)
        val keys = CarMatch(cars.list, vin, serial)
        if (approved != review.value || approved == IdentityReview.Ambiguous) return false
        if (approved == IdentityReview.Link) {
            if (keys.review != null || with != null && with != suggestion.value) return false
        } else if (keys.review != approved) return false
        if (vin != null && ((old?.vin ?: vin) != vin || keys.vinOwner?.let { it.id != with } == true)) return false
        if (keys.match != null && keys.match.id != with) return false
        if (serial != null && old?.engineSerial?.let { it.value != serial.value } == true && approved == null) return false
        if (adapter == null && vin == null && serial == null) return false
        val record = old ?: CarRecord(UUID.randomUUID().toString(), facts = found.saved())
        // Learning may have begun before the driver confirmed. Confirming twice must not count it twice.
        if (id.value == null) tuning.value = tuning.value.let { it.copy(progress = it.progress?.after(record.tuning.progress)) }
        // A disconnect can beat the repository's next evaluation.
        val chosen = choices.value
        val confirmed = record.copy(vin = vin ?: record.vin, engineSerial = serial ?: record.engineSerial,
            confirmedWith = if (adapter == null) record.confirmedWith else record.confirmedWith + adapter,
            file = chosen.file?.let { CarRecord.FileDecision(it.file?.id) } ?: record.file,
            mainEcu = chosen.mainEcu ?: record.mainEcu, tuning = tuning.value.over(record.tuning),
            noticeShownFor = inUse.value?.takeIf { it.byApp && !it.noticeDue }?.file?.id ?: record.noticeShownFor)
        if (approved == IdentityReview.Transfer) cars.transfer(confirmed) else cars.put(confirmed)
        review.value = null
        suggestion.value = null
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

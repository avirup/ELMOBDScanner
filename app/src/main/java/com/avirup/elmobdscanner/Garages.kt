package com.avirup.elmobdscanner

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.avirup.elmobdscanner.vehicles.CatalogueEntry
import java.util.UUID

private const val FIRST = "garage"

// The driver's local profiles, the vehicle chosen on Home and its comparison with the connected car.
// Main thread only. Reads local data and sends nothing.
internal class Garages(context: Context, private val entries: () -> List<CatalogueEntry>) {
    private val context = context.applicationContext
    private val index = context.getSharedPreferences("vehicles",Context.MODE_PRIVATE)
    private fun prefs(name: String) = context.getSharedPreferences(name,Context.MODE_PRIVATE)
    private val first = prefs(FIRST)

    // Profiles with at least one saved detail, trip or remembered car.
    var all by mutableStateOf(emptyList<Garage>())
        private set
    // The vehicle in use. Without a choice this is an empty profile that saves nothing.
    var garage by mutableStateOf(Garage(this.context,"",prefs("$FIRST-"),false,null))
        private set
    var check by mutableStateOf<CarCheck>(CarCheck.Idle)
        private set
    private var later by mutableStateOf("")
    private var match: VehicleMatch? = null
    // Set once by the owner. Called when the choice or the comparison changes on an open connection.
    var changed: () -> Unit = {}

    init {
        // Details from before Alpha 30H4 become the first local profile, where they are.
        if (!index.contains("profiles") && first.all.isNotEmpty()) {
            val id = first.getString("profile",null) ?: UUID.randomUUID().toString().also { first.edit().putString("profile",it).apply() }
            index.edit().putString("profiles",id).putString("chosen",id).apply()
        }
        all = index.getString("profiles","").orEmpty().split(',').filter { it.isNotEmpty() }.map(::open)
        val chosen = index.getString("chosen","").orEmpty()
        if (chosen.isNotEmpty()) garage = all.find { it.id == chosen } ?: draft(chosen,index.getString("file","").orEmpty(),index.getString("model","").orEmpty())
    }

    private fun open(id: String): Garage {
        val original = id == first.getString("profile",null)
        return Garage(context,id,if (original) first else prefs("$FIRST-$id"),original,::register)
    }
    private fun draft(id: String, file: String, model: String) = open(id).also { it.link(file,model) }

    private fun register(garage: Garage) {
        if (all.any { it.id == garage.id }) return
        all = all + garage
        index.edit().putString("profiles",all.joinToString(",") { it.id }).apply()
    }

    // True while the connected car may not be the chosen one. Personal details of the chosen car stay unused.
    val mismatch get() = check is CarCheck.Different
    val unconfirmed get() = check is CarCheck.Different || check == CarCheck.Ask
    // Personal details for a recording or a gauge. Null without a choice or during a mismatch.
    val usable get() = garage.takeIf { it.chosen && !mismatch }

    // The profile ID for a new recording. Empty means Unassigned. The first trip creates the profile.
    fun recordingProfile() = usable?.also { it.save() }?.id.orEmpty()

    // Details from before Alpha 30H4 whose vehicle is not known yet.
    val unlinked get() = all.find { it.file == null }

    fun use(next: Garage) {
        garage = next
        index.edit().putString("chosen",next.id).putString("file",next.file).putString("model",next.model).apply()
        evaluate()
        changed()
    }

    // A null entry is a car without a file. A vehicle with details keeps them.
    fun pick(entry: CatalogueEntry?) = use(all.find { it.file == entry?.id.orEmpty() } ?: fresh(entry))
    fun addAnother() = use(draft(UUID.randomUUID().toString(),garage.file.orEmpty(),garage.model))
    fun fresh(entry: CatalogueEntry?) = draft(UUID.randomUUID().toString(),entry?.id.orEmpty(),entry?.short ?: OTHER_VEHICLE)

    fun link(target: Garage, entry: CatalogueEntry?) {
        target.link(entry?.id.orEmpty(),entry?.short ?: OTHER_VEHICLE)
        target.save()
        if (target.id == garage.id) use(target)
    }

    fun remove(target: Garage) {
        all = all.filter { it.id != target.id }
        index.edit().putString("profiles",all.joinToString(",") { it.id }).apply()
        val entry = target.file
        target.clear()
        if (target.id == garage.id) use(draft(UUID.randomUUID().toString(),entry.orEmpty(),target.model))
        else {
            evaluate()
            changed()
        }
    }

    // Call before anything uses the new connection.
    fun connected(next: VehicleMatch?) {
        match = next
        evaluate()
    }

    // The list of files was loaded or changed.
    fun recheck() {
        val names = entries().associate { it.id to it.short }
        for (g in all + garage) names[g.file]?.let { g.rename(it) }
        if (match == null) return
        evaluate()
        changed()
    }

    private fun evaluate() {
        val now = match?.carIdentity
        val file = garage.file
        check = if (match == null || !garage.chosen || file == null) CarCheck.Idle
            else compareCar(file,garage.identity,now,all.filter { it.id != garage.id },entries())
        if (check is CarCheck.Match && now != null) garage.remember(garage.identity?.update(now) ?: now)
    }

    // The driver says that the connected car is the chosen one.
    fun confirm() {
        val now = match?.carIdentity ?: return
        if (!unconfirmed) return
        // One real car belongs to one profile.
        if (now.vehicleId != null) all.filter { it.id != garage.id && it.identity?.vehicleId == now.vehicleId }.forEach { it.remember(null) }
        garage.remember(now)
        evaluate()
        changed()
    }

    fun switchTo(next: Suggestion) {
        val entry = next.entry
        // A profile that already remembers a car is another car of this model.
        use(next.garage ?: all.find { it.id != garage.id && it.file == entry?.id && it.identity == null } ?: fresh(entry))
    }

    private val question get() = garage.id + "|" + match?.carIdentity?.encode()
    // Lasts until the app closes, for this car and this choice.
    val postponed get() = unconfirmed && later == question
    fun decideLater() { later = question }

    // Without a VIN, replies stay with the profile as two cars can look identical.
    // The first profile keeps what was saved before there were several.
    val scope: String? get() = match?.let { m ->
        val key = m.scopeKey
        if (key == null || m.known?.vehicleId != null || !garage.chosen || garage.first) key else digest("$key|${garage.id}")
    }

    // The owner of a recording. Null means Unassigned.
    fun owner(id: String?) = all.find { it.id == id }
}

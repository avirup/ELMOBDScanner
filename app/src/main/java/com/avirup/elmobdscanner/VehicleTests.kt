package com.avirup.elmobdscanner

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.avirup.elmobdscanner.vehicles.*
import java.util.concurrent.Executors

// The files that fit the connected car. A confirmed match needs the driver to pick one by name.
internal class FittingFiles(val level: MatchLevel, val entries: List<CatalogueEntry>)

// An earlier answer to one block on this car with this scanner.
internal class EarlierReply(val send: String, val read: String, val session: String, val at: Long, val outcome: String,
                            val medianMs: Long, val payload: String?)

// The vehicle files on this phone and the one that applies to the connected car. Reads local data only and sends nothing.
internal class VehicleTests(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it,"Vehicle-files").apply { isDaemon = true } }
    val store = VehicleFileStore(context.applicationContext)
    @Volatile private var entries = emptyList<CatalogueEntry>()
    val garages = Garages(context) { entries }
    private var match: VehicleMatch? = null
    private var request = 0

    // Null until loaded.
    var list by mutableStateOf<VehicleList?>(null)
        private set
    var listFailed by mutableStateOf(false)
        private set
    var fits by mutableStateOf<FittingFiles?>(null)
        private set
    var vehicle by mutableStateOf<TestVehicle?>(null)
        private set
    var earlier by mutableStateOf(emptyList<EarlierReply>())
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    init { loadFiles() }

    private fun loadFiles() = worker.execute {
        val next = runCatching { store.list() }.getOrNull()
        if (next != null) entries = next.vehicles.map { it.current }
        main.post {
            listFailed = next == null
            if (next != null) list = next
            garages.recheck()
        }
    }

    // Worker thread. The first comparison needs the list.
    fun awaitFiles() { worker.submit {}.get() }

    fun connected(next: VehicleMatch?) {
        match = next
        garages.connected(next)
        fits = null
        vehicle = null
        earlier = emptyList()
        failed = false
        if (next == null) {
            request++
            loading = false
        } else load()
    }

    fun filesChanged() {
        // The old choice must not start a test while the new list loads.
        vehicle = null
        loading = match?.known != null
        loadFiles()
    }

    // The vehicle chosen on Home, or its comparison with the car, has changed.
    fun refresh() {
        vehicle = null
        load()
    }

    // The driver names the connected car. This is the same choice as on Home.
    fun choose(id: String) {
        val entry = entries.find { it.id == id } ?: return
        val garage = garages.garage
        if (garage.chosen && garage.file == null) garages.link(garage,entry)
        else if (garage.file != id) garages.pick(entry)
        garages.confirm()
    }

    // Worker thread, after the recording has closed.
    fun save(plan: FrozenTest, session: String, at: Long, results: List<BlockResult>, passed: Boolean) {
        val scope = plan.scope ?: return
        store.save(scope,plan.file,session,at,results,
            passed = if (plan.drive) emptyList() else results.filter { it.fits }.map { it.request.id },check = passed)
    }

    fun reload() = load()
    fun recordingsRemoved(names: Set<String>) {
        if (names.isNotEmpty()) load { store.forget(names) }
    }

    private fun load(before: () -> Unit = {}) {
        val current = match
        val file = garages.garage.file
        val check = garages.check
        val scope = garages.scope
        val id = ++request
        loading = current?.known != null
        worker.execute {
            val result = runCatching {
                before()
                val facts = current?.known?.facts ?: return@runCatching null
                val best = bestMatches(entries,facts) ?: return@runCatching null
                val exact = best.first == MatchLevel.Exact
                val chosen = best.second.find { it.id == file }
                val entry = when (check) {
                    // No vehicle is chosen on Home. Only an exact match, or a choice from before Alpha 30H4, counts.
                    CarCheck.Idle -> best.second.singleOrNull()?.takeIf { exact }
                        ?: scope?.let(store::chosen)?.let { old -> best.second.find { it.id == old } }
                    is CarCheck.Match -> chosen
                    CarCheck.Ask, CarCheck.Unknown -> chosen?.takeIf { exact }
                    is CarCheck.Different -> null
                }
                Triple(FittingFiles(best.first,best.second),entry?.let(store::open)?.let {
                    TestVehicle(it,best.first,current,scope != null && store.checked(scope,it),
                        scope?.let { s -> store.passed(s,it) }.orEmpty(),scope)
                },scope?.let(store::earlier).orEmpty())
            }
            main.post {
                if (request == id) {
                    loading = false
                    failed = result.isFailure
                    val found = result.getOrNull()
                    fits = found?.first
                    vehicle = found?.second
                    earlier = found?.third.orEmpty()
                }
            }
        }
    }
}

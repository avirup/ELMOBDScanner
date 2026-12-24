package com.avirup.elmobdscanner

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.avirup.elmobdscanner.vehicles.*
import java.util.concurrent.Executors

// The files that fit the connected car. A confirmed match needs the driver to pick one by name.
internal class FittingFiles(val level: MatchLevel, val entries: List<CatalogueEntry>)

// An earlier answer to one block on this car with this scanner.
internal class EarlierReply(val send: String, val read: String, val session: String, val at: Long, val outcome: String,
                            val medianMs: Long, val payload: String?)

// Owns the choice of vehicle file for the connected car. Reads local data only and sends nothing.
internal class VehicleTests(context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it,"Vehicle-files").apply { isDaemon = true } }
    val store = VehicleFileStore(context.applicationContext)
    private var match: VehicleMatch? = null
    private var request = 0

    // Grows when the list of files changes.
    var revision by mutableIntStateOf(0)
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

    fun connected(next: VehicleMatch?) {
        match = next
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
        revision++
        // The old choice must not start a test while the new list loads.
        vehicle = null
        load()
    }

    fun choose(id: String) {
        val scope = match?.scopeKey ?: return
        vehicle = null
        load { store.choose(scope,id) }
    }

    // Worker thread, after the recording has closed.
    fun save(plan: FrozenTest, session: String, at: Long, results: List<BlockResult>, passed: Boolean) {
        val scope = plan.match.scopeKey ?: return
        store.save(scope,plan.file,session,at,results,
            passed = if (plan.drive) emptyList() else results.filter { it.fits }.map { it.request.id },check = passed)
    }

    fun reload() = load()
    fun recordingsRemoved(names: Set<String>) {
        if (names.isNotEmpty()) load { store.forget(names) }
    }

    private fun load(before: () -> Unit = {}) {
        val current = match
        val id = ++request
        loading = current?.known != null
        worker.execute {
            val result = runCatching {
                before()
                val facts = current?.known?.facts ?: return@runCatching null
                val best = bestMatches(store.list().vehicles.map { it.current },facts) ?: return@runCatching null
                val scope = current.scopeKey
                val chosen = scope?.let(store::chosen)
                val fit = FittingFiles(best.first,best.second)
                val entry = best.second.singleOrNull()?.takeIf { best.first == MatchLevel.Exact }
                    ?: best.second.find { it.id == chosen }
                val file = entry?.let(store::open)
                Triple(fit,file?.let {
                    TestVehicle(it,best.first,current,scope != null && store.checked(scope,it),
                        scope?.let { s -> store.passed(s,it) }.orEmpty())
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

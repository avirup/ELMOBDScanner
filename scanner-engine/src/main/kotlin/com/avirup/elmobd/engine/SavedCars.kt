package com.avirup.elmobd.engine

import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.vehicles.AdapterRecord
import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.CarStore
import com.avirup.elmobd.vehicles.SavedRecords
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class StorageProblem {
    // A saved record could not be read. That car counts as new.
    Damaged,
    // The last change is not on the disk. It is tried again at the next change.
    NotSaved
}

// The saved cars and adapters in memory, with one writer for the disk. Without a store they last until the app ends.
internal class SavedCars(scope: CoroutineScope, dispatcher: CoroutineDispatcher, private val store: CarStore?) {
    // Null until they were read. Nothing waits for that.
    private val cars = MutableStateFlow<Map<String, CarRecord>?>(if (store == null) emptyMap() else null)
    private val adapters = MutableStateFlow<Map<String, AdapterRecord>>(emptyMap())
    private val trouble = MutableStateFlow<StorageProblem?>(null)
    private val changed = Channel<Unit>(Channel.CONFLATED)

    val all: StateFlow<Map<String, CarRecord>?> = cars.asStateFlow()
    val problem: StateFlow<StorageProblem?> = trouble.asStateFlow()
    val loaded get() = cars.value != null
    val list get() = cars.value.orEmpty().values

    init { if (store != null) scope.launch(dispatcher) { keep(store) } }

    fun byVin(vin: String) = list.find { it.vin == vin }
    fun hint(address: String): Protocol? = adapters.value[address]?.protocol

    fun put(car: CarRecord) = change { it + (car.id to car) }
    // One in-memory change. A duplicate left by an interrupted disk write cannot match automatically.
    fun transfer(car: CarRecord) = change { all ->
        val serial = requireNotNull(car.engineSerial).value
        all.mapValues { (_, old) ->
            if (old.engineSerial?.value == serial) old.copy(engineSerial = null) else old
        } + (car.id to car)
    }

    fun retry() {
        if (trouble.value == StorageProblem.NotSaved) changed.trySend(Unit)
    }

    fun remove(id: String) = change { it - id }
    fun put(adapter: AdapterRecord) {
        adapters.update { it + (adapter.address to adapter) }
        changed.trySend(Unit)
    }

    private fun change(edit: (Map<String, CarRecord>) -> Map<String, CarRecord>) {
        cars.update { it?.let(edit) }
        changed.trySend(Unit)
    }

    private suspend fun keep(store: CarStore) {
        var problem: StorageProblem? = null
        val found = try { store.load() } catch (_: IOException) { SavedRecords(damaged = 1) }
        if (found.damaged > 0) problem = StorageProblem.Damaged
        trouble.value = problem
        // What the disk holds. Comparing with it also repeats a failed write.
        var savedAdapters = found.adapters.associateBy { it.address }
        val saved = found.cars.associateByTo(mutableMapOf()) { it.id }
        adapters.update { savedAdapters + it }
        cars.value = saved.toMap()
        for (signal in changed) {
            var result = problem
            // One failed file must not block the others, including a request to forget a car.
            fun write(action: () -> Unit) {
                try {
                    action()
                } catch (_: IOException) {
                    result = StorageProblem.NotSaved
                }
            }
            val now = cars.value.orEmpty()
            for ((id, car) in now) if (saved[id] != car) write {
                store.save(car)
                saved[id] = car
            }
            for (id in saved.keys - now.keys) write {
                store.delete(id)
                saved -= id
            }
            val known = adapters.value
            if (known != savedAdapters) write {
                store.save(known.values.toList())
                savedAdapters = known
            }
            trouble.value = result
        }
    }
}

package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.CarRecord
import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.FindingsStore
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// What the Playground found, for each saved car. One writer, and nothing is shown that is not on the disk.
class FindingsBook internal constructor(scope: CoroutineScope, private val io: CoroutineDispatcher, private val store: FindingsStore?,
                                        private val cars: StateFlow<Map<String, CarRecord>?>) {
    private val known = MutableStateFlow<Map<String, Findings>>(emptyMap())
    private val trouble = MutableStateFlow<String?>(null)
    private val access = Mutex()
    // By car. Only those that were opened.
    val all: StateFlow<Map<String, Findings>> = known.asStateFlow()
    val problem: StateFlow<String?> = trouble.asStateFlow()

    init {
        // The file of a forgotten car is deleted by CarStore.
        scope.launch { cars.collect { now -> if (now != null) known.update { it.filterKeys(now::containsKey) } } }
    }

    suspend fun open(car: String): Findings? = withContext(io) { access.withLock { read(car) } }

    // False when it could not be saved. Then nothing changed.
    suspend fun change(car: String, edit: (Findings) -> Findings): Boolean = withContext(io) {
        access.withLock {
            val before = read(car) ?: return@withLock false
            val after = edit(before)
            if (after == before) return@withLock true
            try {
                store?.save(after)
                known.update { it + (car to after) }
                trouble.value = null
                true
            } catch (_: IOException) {
                trouble.value = "The findings could not be saved"
                false
            }
        }
    }

    private fun read(car: String): Findings? {
        if (cars.value?.containsKey(car) != true) return null
        known.value[car]?.let { return it }
        return try {
            (store?.load(car) ?: Findings(car)).also { found -> known.update { it + (car to found) } }
        } catch (failure: IOException) {
            trouble.value = failure.message ?: "The findings could not be read"
            null
        }
    }
}

package com.avirup.elmobd.dashboard

import com.avirup.elmobd.core.MeasurementCatalogue
import com.avirup.elmobd.engine.StorageProblem
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// The dashboards in memory, with one writer for the disk.
class DashboardStore(scope: CoroutineScope, file: File) {
    private val current = MutableStateFlow<Dashboards?>(null)
    private val trouble = MutableStateFlow<StorageProblem?>(null)

    // Null until they were read.
    val dashboards: StateFlow<Dashboards?> = current.asStateFlow()
    val problem: StateFlow<StorageProblem?> = trouble.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            // The screen needs its names and units at once, and must not read a file itself.
            MeasurementCatalogue.standard
            val disk = DashboardFile(file)
            var saved = disk.load()
            trouble.value = disk.problem
            current.value = saved
            current.filterNotNull().collect { now ->
                if (now == saved) return@collect
                disk.save(now)
                if (disk.problem != StorageProblem.NotSaved) saved = now
                trouble.value = disk.problem
            }
        }
    }

    fun change(edit: (Dashboards) -> Dashboards) = current.update { it?.let(edit) }
}

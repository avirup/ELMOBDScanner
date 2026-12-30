package com.avirup.elmobd.ui.design

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class ThemeChoice(val preset: AppPreset, val failed: Boolean = false)

// One writer for the app lifetime. A slow save must never undo a newer tap.
internal class ThemeStore(scope: CoroutineScope, initial: String?, save: (String) -> Boolean) {
    private val choice = MutableStateFlow(ThemeChoice(AppPreset.resolve(initial)))
    val state = choice.asStateFlow()

    init {
        val first = choice.value.preset
        scope.launch(Dispatchers.IO) {
            var saved = first
            choice.collect { request ->
                if (request.preset == saved) return@collect
                if (runCatching { save(request.preset.key) }.getOrDefault(false)) {
                    saved = request.preset
                } else {
                    choice.compareAndSet(request, ThemeChoice(saved, failed = true))
                }
            }
        }
    }

    fun choose(preset: AppPreset) { choice.value = ThemeChoice(preset) }

    fun acknowledge() {
        val current = choice.value
        if (current.failed) choice.compareAndSet(current, current.copy(failed = false))
    }
}

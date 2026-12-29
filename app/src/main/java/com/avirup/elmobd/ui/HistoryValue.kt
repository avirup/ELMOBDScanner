package com.avirup.elmobd.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// A different trip or time interval must never show the previous query while loading.
@Composable
internal fun <T> historyValue(vararg keys: Any?, load: suspend () -> T): T? {
    val result = remember(*keys) { mutableStateOf<T?>(null) }
    LaunchedEffect(*keys) { result.value = withContext(Dispatchers.IO) { load() } }
    return result.value
}

package com.avirup.elmobd.recording

import android.content.Context
import android.net.Uri
import android.widget.Toast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// Keep a save running through rotation and leaving the history screen.
internal class TripFiles(private val context: Context, private val history: TripHistory, private val scope: CoroutineScope) {
    private val writing = MutableStateFlow(false)
    val busy = writing.asStateFlow()

    fun save(uri: Uri, trip: Journey, channel: Long?, zip: Boolean) {
        if (!writing.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            val message = try {
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                    history.export(trip, channel, zip, it)
                }
                "Trip exported"
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                "Export failed. Discard any incomplete file."
            } finally {
                writing.value = false
            }
            withContext(Dispatchers.Main) { Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
        }
    }
}

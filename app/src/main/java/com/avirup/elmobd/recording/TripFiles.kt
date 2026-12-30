package com.avirup.elmobd.recording

import android.content.Context
import android.net.Uri
import java.io.OutputStream
import android.widget.Toast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// Keep a save running through rotation and leaving the history screen.
internal class TripFiles(private val context: Context, private val history: TripHistory, private val scope: CoroutineScope) {
    private val writing = MutableStateFlow(false)
    val busy = writing.asStateFlow()

    fun save(uri: Uri, trip: Journey) = write(uri) { history.export(trip, it) }

    private fun write(uri: Uri, export: (OutputStream) -> Unit) {
        if (!writing.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            val message = try {
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use {
                    export(it)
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

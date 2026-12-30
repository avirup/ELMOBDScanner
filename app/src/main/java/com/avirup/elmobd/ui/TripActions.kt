package com.avirup.elmobd.ui

import com.avirup.elmobd.ui.design.Layout
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Modifier
import com.avirup.elmobd.R
import com.avirup.elmobd.recording.Journey

internal fun canOpenNote(note: String, editable: Boolean) = editable || note.isNotBlank()

@Composable
internal fun TripMenu(trip: Journey, note: () -> Unit, editable: Boolean, delete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton({ menu = true }) { Picture(R.drawable.ic_more, "Trip options") }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text("Private note") }, { menu = false; note() },
                enabled = canOpenNote(trip.note, editable))
            DropdownMenuItem({ Text("Delete trip", color = MaterialTheme.colorScheme.error) },
                { menu = false; confirming = true }, enabled = editable)
        }
    }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false },
        title = { Text("Delete this trip?") },
        text = { Column {
            TripTime(trip)
            Text("All readings and private notes for this trip will be permanently deleted.", Modifier.padding(top = Layout.gap))
        } },
        confirmButton = { TextButton({ confirming = false; delete() }, enabled = editable) {
            Text("Delete", color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton({ confirming = false }) { Text("Cancel") } })
}

// Only the draft survives recreation. A suspended writer belongs to the old screen.
internal class TripEdit(initial: String? = null, initialFailed: Boolean = false) {
    var draft by mutableStateOf(initial)
        private set
    var failed by mutableStateOf(initialFailed)
        private set
    var saving by mutableStateOf(false)
        private set

    fun change(text: String?) {
        if (saving) return
        draft = text
        failed = false
    }

    suspend fun submit(write: suspend () -> Unit): Boolean {
        if (saving) return false
        saving = true
        failed = false
        try {
            write()
            draft = null
            return true
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            failed = true
            return false
        } finally {
            saving = false
        }
    }

    companion object {
        val saver = listSaver<TripEdit, Any?>(
            save = { listOf(it.draft, it.failed) },
            restore = { TripEdit(it[0] as String?, it[1] as Boolean) }
        )
    }
}

@Composable
internal fun NoteEditor(draft: String, original: String, saving: Boolean, available: Boolean,
                        failed: Boolean, change: (String) -> Unit, cancel: () -> Unit, save: () -> Unit) {
    val editable = available && !saving
    AlertDialog(onDismissRequest = { if (!saving) cancel() }, title = { Text("Private note") }, text = {
        Column {
            OutlinedTextField(draft, { if (it.length <= 4000) change(it) }, Modifier.fillMaxWidth(),
                readOnly = !editable, minLines = 3, maxLines = 6)
            if (failed) Text("Could not save this note. Your draft is still here.", color = MaterialTheme.colorScheme.error)
            if (!available) Note("Finish recording or exporting before changing a trip.")
        }
    }, confirmButton = {
        TextButton(save, enabled = editable && draft != original) {
            Text(when {
                saving -> "Saving…"
                failed -> "Retry"
                else -> "Save note"
            })
        }
    }, dismissButton = { TextButton(cancel, enabled = !saving) { Text("Cancel") } })
}

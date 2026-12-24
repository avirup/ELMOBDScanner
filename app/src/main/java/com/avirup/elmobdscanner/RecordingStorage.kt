package com.avirup.elmobdscanner

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

private val Recording.diskSize get() = (parts + limited).distinctBy { it.file }.sumOf { it.bytes }
private val Recording.motionSize get() = parts.filter { it.file.isMotionLog() }.sumOf { it.bytes }

@Composable
internal fun StorageScreen(link: AdapterLink, all: List<Recording>, title: (String) -> String,
                           refresh: (Set<String>) -> Unit) {
    val context = LocalContext.current
    var selection by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var motionOnly by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    val busy = link.managingFiles
    val rows = remember(all, motionOnly) {
        if (motionOnly) all.filter { it.parts.any { p -> p.file.isMotionLog() } }.sortedByDescending { it.motionSize }
        else all.sortedByDescending { it.diskSize }
    }
    val chosen = rows.filter { it.name in selection }
    val parts = chosen.flatMap { it.parts }.filter { !motionOnly || it.file.isMotionLog() }
    val bytes = chosen.sumOf { if (motionOnly) it.motionSize else it.diskSize }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK)
            result.data?.data?.let { link.export(parts.map { part -> part.file }, it) }
    }
    fun choose(names: List<String>) {
        selection = ArrayList(names)
        link.clearExportStatus()
        message = ""
    }
    Column(Modifier.fillMaxSize()) {
        val free = remember(all) { context.filesDir.usableSpace }
        Text("${sizeLabel(all.sumOf { it.diskSize })} recorded · ${"%.1f".format(free / 1e9)} GB free",
            Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
        OldFilesSection(link)
        ToggleRow("Motion files only · ${sizeLabel(all.sumOf { it.motionSize })}", motionOnly, !busy) {
            motionOnly = it
            choose(emptyList())
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Largest first", Modifier.weight(1f), color = colors.onSurfaceVariant)
            TextButton(enabled = !busy && rows.isNotEmpty(), onClick = {
                choose(if (chosen.size == rows.size) emptyList() else rows.map { it.name })
            }) { Text(if (chosen.size == rows.size && rows.isNotEmpty()) "Clear all" else "Select all") }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (rows.isEmpty()) item { Text(if (motionOnly) "No motion files" else "No saved recordings") }
            items(rows, key = { it.name }) { r ->
                val selected = r.name in selection
                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) {
                    choose(if (selected) selection - r.name else selection + r.name)
                }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(selected, onCheckedChange = null)
                    Column(Modifier.weight(1f)) {
                        Text(title(r.name), style = MaterialTheme.typography.titleMedium)
                        Text("${r.date} · ${r.time}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text(sizeLabel(if (motionOnly) r.motionSize else r.diskSize))
                }
                HorizontalDivider()
            }
        }
        Text("${chosen.size} selected · ${sizeLabel(bytes)} on device", Modifier.padding(top = 8.dp))
        Text(if (motionOnly) "Only accelerometer and gyroscope files. Export disconnects Bluetooth."
            else "Exports include original files, GPS and vehicle IDs where recorded. Opening Files disconnects Bluetooth.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (message.isNotEmpty()) Text(message)
        if (link.exportStatus.isNotEmpty()) Text(link.exportStatus)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(enabled = parts.isNotEmpty() && !busy, onClick = { confirm = true }) {
                Text("Delete", color = colors.error)
            }
            Button(enabled = parts.isNotEmpty() && !busy, onClick = {
                val single = parts.singleOrNull()?.file
                link.clearExportStatus()
                save.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = if (single != null) "text/csv" else "application/zip"
                    putExtra(Intent.EXTRA_TITLE, single?.exportName ?: "OBD-recordings.zip")
                })
            }) { Text(when (parts.size) {
                0 -> "Export"
                1 -> "Save CSV"
                else -> "Save ZIP · ${parts.size} files"
            }) }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(if (motionOnly) "Delete motion files?" else "Delete ${chosen.size} recordings?") },
        text = {
            Text(if (motionOnly) "Permanently remove ${parts.size} motion files (${sizeLabel(bytes)})? ECU logs, GPS and notes will remain."
                else "Permanently remove the selected recordings, all companion files and notes (${sizeLabel(bytes)})? Exported copies will remain.")
        }, confirmButton = {
            TextButton(onClick = {
                confirm = false
                link.clearExportStatus()
                val targets = chosen.map { it.name }.toSet()
                val motion = motionOnly
                link.deleteRecordings(targets, motion) { completed ->
                    refresh(if (motion) emptySet() else completed)
                    selection = arrayListOf()
                    message = if (completed == targets) "Deleted · ${sizeLabel(bytes)}"
                        else "Some files could not be deleted. Check the list."
                }
            }) { Text("Delete permanently", color = colors.error) }
        }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}

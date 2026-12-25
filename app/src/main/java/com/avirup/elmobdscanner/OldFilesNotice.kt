package com.avirup.elmobdscanner

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private const val SEEN = "oldFilesSeen"

@Composable
private fun OldFilesActions(link: AdapterLink) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        it?.let(link::saveOldFiles)
    }
    val enabled = !link.managingFiles && !link.recording && !link.pendingStart
    if (link.oldStatus.isNotBlank()) Text(link.oldStatus)
    if (link.recording || link.pendingStart) Text("Finish the recording first.")
    Button(enabled = enabled, onClick = { save.launch("OBD-older-recordings.zip") }, modifier = Modifier.fillMaxWidth()) { Text("Save as one ZIP") }
    OutlinedButton(enabled = enabled, onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text("Delete old files", color = colors.error) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Delete old files?") },
        text = { Text("Permanently delete the older recordings, their notes and the research results. A ZIP you saved elsewhere remains.") },
        confirmButton = { TextButton(onClick = { confirm = false; link.deleteOldFiles() }) { Text("Delete permanently", color = colors.error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}

// Shown once. Afterwards the same choice stays under Recordings, Manage. "next" waits until this is answered.
@Composable
internal fun OldFilesNotice(link: AdapterLink, next: @Composable () -> Unit) {
    val bytes = link.oldFiles ?: return next()
    val prefs = LocalContext.current.getSharedPreferences("discovery", 0)
    var open by remember { mutableStateOf(!prefs.getBoolean(SEEN, false)) }
    if (!open) return next()
    fun close() {
        prefs.edit().putBoolean(SEEN, true).apply()
        open = false
    }
    AlertDialog(onDismissRequest = {}, title = { Text("Older recordings") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("This version cannot open recordings and research made by earlier versions. They are still on this phone (${sizeLabel(bytes)}). Nothing is deleted unless you choose it.")
                Text("Your settings, dashboard layouts, vehicle details, fuel log and service records are kept.")
                Text("The ZIP can contain locations and vehicle identifiers.", style = MaterialTheme.typography.bodySmall)
                OldFilesActions(link)
            }
        }, confirmButton = { TextButton(enabled = !link.managingFiles, onClick = ::close) { Text("Decide later") } })
}

@Composable
internal fun OldFilesSection(link: AdapterLink) {
    val bytes = link.oldFiles ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    TestRow("Older recordings", "${sizeLabel(bytes)} · cannot be opened by this version", open) { open = !open }
    if (open) OldFilesActions(link)
}

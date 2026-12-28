package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.SelectedFile
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

// Tells the driver that the app selected a car by itself. It closes without a tap, and the time counts only
// while the app is in front.
@Composable
internal fun SelectionNotice(scanner: ScannerRepository, modifier: Modifier, change: () -> Unit) {
    var notice by remember { mutableStateOf<SelectedFile?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(scanner, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            scanner.selectedFile.collectLatest { selection ->
                notice = selection?.takeIf { it.noticeDue }
                if (selection != null && selection.noticeDue) {
                    delay(8.seconds)
                    scanner.noticeShown(selection)
                }
            }
        }
    }
    val shown = notice ?: return
    Surface(modifier.safeDrawingPadding().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 8.dp) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${shown.file.name} was selected automatically. Check that this is your car.",
                Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyMedium)
            Action("Change", secondary = true) {
                scanner.noticeShown(shown)
                change()
            }
        }
    }
}

package com.avirup.elmobd.ui

import com.avirup.elmobd.ui.design.Layout
import androidx.compose.foundation.layout.Column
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

// The same selection can survive a pause or rotation. Another car can select the same file.
internal class NoticeTimer {
    private var current: SelectedFile? = null
    private var left = Duration.ZERO

    fun remaining(selection: SelectedFile): Duration {
        if (selection !== current) {
            current = selection
            left = 8.seconds
        }
        return left
    }

    fun elapsed(selection: SelectedFile, visible: Duration) {
        if (selection === current) left = (left - visible).coerceAtLeast(Duration.ZERO)
    }
}

// Tells the driver that the app selected a car by itself. It closes without a tap, and the time counts only
// while the app is in front.
@Composable
internal fun SelectionNotice(scanner: ScannerRepository, timer: NoticeTimer, modifier: Modifier, change: () -> Unit) {
    var notice by remember { mutableStateOf<SelectedFile?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(scanner, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            scanner.selectedFile.collectLatest { selection ->
                notice = selection?.takeIf { it.noticeDue }
                if (selection != null && selection.noticeDue) {
                    val started = TimeSource.Monotonic.markNow()
                    try {
                        delay(timer.remaining(selection))
                    } finally {
                        timer.elapsed(selection, started.elapsedNow())
                    }
                    scanner.noticeShown(selection)
                }
            }
        }
    }
    val shown = notice ?: return
    Surface(modifier.safeDrawingPadding().padding(Layout.inset).semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 8.dp) {
        Row(Modifier.fillMaxWidth().padding(Layout.inset), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = Layout.gap)) {
                Text("${shown.file.name} was selected automatically", style = MaterialTheme.typography.bodyMedium)
                Note("Check that this is your car.")
            }
            Action("Change", secondary = true) {
                scanner.noticeShown(shown)
                change()
            }
        }
    }
}

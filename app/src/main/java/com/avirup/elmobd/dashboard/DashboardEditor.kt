package com.avirup.elmobd.dashboard

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.avirup.elmobd.R
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.ui.Picture
import kotlin.math.roundToInt

private const val UNDO_STEPS = 25

// Every change is saved at once, so nothing is lost when the editor closes because the car moves.
@Composable
internal fun DashboardEditor(scanner: ScannerRepository, at: LayoutKey, layout: List<Tile>, save: (List<Tile>) -> Unit, done: () -> Unit) {
    val grid = DashGrid(at.wide)
    val accent = Color(at.style.accent)
    val undo = remember { mutableStateListOf<List<Tile>>() }
    var message by remember { mutableStateOf<String?>(null) }
    // The tile whose settings are open. One past the last is a new tile.
    var open by remember { mutableStateOf<Int?>(null) }
    var resetting by remember { mutableStateOf(false) }
    fun change(next: List<Tile>) {
        if (next == layout) return
        if (undo.size == UNDO_STEPS) undo.removeAt(0)
        undo.add(layout)
        message = null
        save(next)
    }
    BackHandler { done() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(done) { Picture(R.drawable.ic_arrow_left, "Back") }
            TextButton({
                if (grid.space(layout, "") == null) message = "Shrink or remove a tile first" else open = layout.size
            }) { Text("Add") }
            TextButton({ resetting = true }) { Text("Reset") }
            TextButton({
                message = null
                save(undo.removeAt(undo.lastIndex))
            }, enabled = undo.isNotEmpty()) { Text("Undo") }
            Spacer(Modifier.weight(1f))
            TextButton(done) { Text("Done") }
        }
        HorizontalDivider()
        Text(message ?: "Tap to change · Drag to move · Drag the corner to resize", style = MaterialTheme.typography.bodySmall, color = accent, maxLines = 1)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val width = maxWidth / grid.cols
            val height = maxHeight / grid.rows
            Canvas(Modifier.fillMaxSize()) {
                for (row in 1 until grid.rows) for (col in 1 until grid.cols)
                    drawCircle(accent.copy(alpha = .42f), 1.dp.toPx(), Offset(width.toPx() * col, height.toPx() * row))
            }
            for ((i, tile) in layout.withIndex()) key(i, tile) {
                EditTile(grid, layout, i, width, height, accent, { message = it }, { open = i }, ::change) { DashTile(scanner, tile, at.style) }
            }
        }
    }

    open?.let { index ->
        val tile = layout.getOrNull(index) ?: grid.space(layout, "engine.coolant")
        if (tile != null) TileSettings(scanner, tile, removable = index < layout.size && layout.size > 1, close = { open = null }) { next ->
            change(layout.toMutableList().apply {
                if (next == null) removeAt(index) else if (index < size) set(index, next) else add(next)
            })
            open = null
        }
    }
    if (resetting) AlertDialog(onDismissRequest = { resetting = false }, title = { Text("Reset this layout?") },
        text = { Text("${at.style.title} gets its original tiles back in this position of the phone. The other layouts stay.") },
        confirmButton = {
            TextButton({
                change(preset(at.style, at.wide))
                resetting = false
            }) { Text("Reset") }
        },
        dismissButton = { TextButton({ resetting = false }) { Text("Cancel") } })
}

// A tile that can be dragged. The outline snaps to the grid while the tile itself stays, so the touch area never moves
// under the finger.
@Composable
private fun EditTile(grid: DashGrid, layout: List<Tile>, index: Int, cellWidth: Dp, cellHeight: Dp, accent: Color,
                     say: (String?) -> Unit, open: () -> Unit, change: (List<Tile>) -> Unit, content: @Composable () -> Unit) {
    val tile = layout[index]
    // The gesture outlives a recomposition, so it must not keep the first of these.
    val latest by rememberUpdatedState(layout)
    val commit by rememberUpdatedState(change)
    var moved by remember { mutableStateOf(Offset.Zero) }
    var resizing by remember { mutableStateOf(false) }
    // The movement in whole cells.
    var cells by remember { mutableStateOf(0 to 0) }
    fun wished(): Tile {
        val (dx, dy) = cells
        return if (resizing) tile.copy(w = (tile.w + dx).coerceIn(DashGrid.MIN_WIDTH, grid.cols - tile.x), h = (tile.h + dy).coerceIn(DashGrid.MIN_HEIGHT, grid.rows - tile.y))
        else tile.copy(x = (tile.x + dx).coerceIn(0, grid.cols - tile.w), y = (tile.y + dy).coerceIn(0, grid.rows - tile.h))
    }
    fun stop() {
        moved = Offset.Zero
        cells = 0 to 0
    }

    if (moved != Offset.Zero) {
        val result = grid.change(layout, index, wished())
        val outline = result?.get(index) ?: wished()
        val edge = if (result == null) MaterialTheme.colorScheme.error else accent
        Box(Modifier.offset(cellWidth * outline.x, cellHeight * outline.y).size(cellWidth * outline.w, cellHeight * outline.h).zIndex(2f)
            .padding(2.dp).background(edge.copy(alpha = .18f)).border(2.dp, edge))
    }
    Box(Modifier.offset(cellWidth * tile.x, cellHeight * tile.y).size(cellWidth * tile.w, cellHeight * tile.h).padding(2.dp)
        .border(1.dp, accent.copy(alpha = .55f))
        .clickable(onClickLabel = "Change", onClick = open)
        .pointerInput(tile, cellWidth, cellHeight) {
            detectDragGestures(onDragStart = { from ->
                val corner = 32.dp.toPx()
                resizing = from.x >= size.width - corner && from.y >= size.height - corner
                say(null)
            }, onDragCancel = {
                stop()
                say(null)
            }, onDragEnd = {
                val next = grid.change(latest, index, wished())
                if (next != null) commit(next) else say("No room there. Shrink a neighbour first")
                stop()
            }) { event, amount ->
                event.consume()
                moved += amount
                cells = (moved.x / cellWidth.toPx()).roundToInt() to (moved.y / cellHeight.toPx()).roundToInt()
                val wish = wished()
                val result = grid.change(latest, index, wish)
                say(if (result == null) "No room there" else if (result.indices.any { it != index && result[it] != latest[it] }) "Swap the two tiles"
                    else "${wish.w} × ${wish.h}")
            }
        }) {
        content()
        Canvas(Modifier.align(Alignment.BottomEnd).size(24.dp)) {
            for (f in listOf(.28f, .58f)) drawLine(accent, Offset(size.width * f, size.height * .86f), Offset(size.width * .86f, size.height * f), 2.dp.toPx())
        }
    }
}

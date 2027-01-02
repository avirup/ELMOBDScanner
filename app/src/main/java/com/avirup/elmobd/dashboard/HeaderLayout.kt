package com.avirup.elmobd.dashboard

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat

// The part of the top edge that the camera takes, in pixels from the left of the header.
internal data class Hole(val left: Int, val right: Int, val bottom: Int)

// Where the two halves of the header go: the distance from the top, and the width left for the words.
internal data class HeaderPlace(val top: Int, val words: Int)

// The halves go beside the camera. Where one does not fit, both go below it. "least" is the narrowest useful width of the words.
internal fun headerPlace(width: Int, controls: Int, least: Int, hole: Hole?): HeaderPlace {
    val room = (width - controls).coerceAtLeast(0)
    return when {
        hole == null || hole.right <= 0 || hole.left >= width -> HeaderPlace(0, room)
        hole.left >= least && room >= hole.right -> HeaderPlace(0, hole.left)
        else -> HeaderPlace(hole.bottom, room)
    }
}

// Words on the left, clock and buttons on the right, around the camera of an upright phone.
@Composable
internal fun HeaderLayout(hole: Hole?, words: @Composable () -> Unit, controls: @Composable () -> Unit) =
    Layout(contents = listOf(words, controls)) { (left, right), limits ->
        val loose = Constraints(maxWidth = limits.maxWidth)
        val end = right.first().measure(loose)
        val place = headerPlace(limits.maxWidth, end.width, 108.dp.roundToPx(), hole)
        val start = left.first().measure(Constraints.fixedWidth(place.words))
        val height = maxOf(48.dp.roundToPx(), start.height, end.height)
        layout(limits.maxWidth, place.top + height) {
            // Not mirrored for a right-to-left language, because the camera is not either.
            start.place(0, place.top + (height - start.height) / 2)
            end.place(limits.maxWidth - end.width, place.top + (height - end.height) / 2)
        }
    }

// Null for a phone without a camera in the top edge. "start" is where the header begins in the window.
@Composable
internal fun cameraHole(start: Int): Hole? {
    val density = LocalDensity.current
    // Also reads the cutout again when the phone is turned.
    val top = WindowInsets.displayCutout.getTop(density)
    if (top == 0) return null
    val cutout = ViewCompat.getRootWindowInsets(LocalView.current)?.displayCutout ?: return null
    val margin = with(density) { 2.dp.roundToPx() }
    val rects = cutout.boundingRects.filter { it.top < top }
    if (rects.isEmpty()) return null
    return Hole(rects.minOf { it.left } - start - margin, rects.maxOf { it.right } - start + margin, top)
}

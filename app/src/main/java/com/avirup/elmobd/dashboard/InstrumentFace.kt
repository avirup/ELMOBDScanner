package com.avirup.elmobd.dashboard

import android.graphics.Paint
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.avirup.elmobd.R

internal fun accent(tile: Tile, style: DashStyle) = Color((DashStyle.entries.getOrNull(tile.tint - 1) ?: style).accent)

// Draws one tile. "trace" is only read by a trend.
@Composable
internal fun InstrumentFace(state: TileState, style: DashStyle, accent: Color, modifier: Modifier = Modifier, trace: () -> Trace = { Trace() }) {
    val context = LocalContext.current
    val ink = remember(accent, style) {
        FaceInk(accent, style == DashStyle.Sport, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = context.resources.getFont(R.font.barlow_semibold)
            textAlign = Paint.Align.CENTER
        })
    }
    // Only the drawing follows each frame. Without a value the animation is dropped, so a needle that returns never
    // sweeps up from zero.
    val target = state.value?.let(state.scale::position)
    val motion = if (target != null && (state.face == Face.Dial || state.face == Face.Bar)) key(state.id) {
        animateFloatAsState(target, tween(MOVE_MS, easing = LinearEasing), label = "Gauge position")
    } else null
    Canvas(modifier.semantics { contentDescription = state.spoken }) {
        when (state.face) {
            Face.Dial -> dial(state, motion?.value, ink)
            Face.Bar -> bar(state, motion?.value, ink)
            Face.Number -> number(state, ink)
            Face.Trend -> trend(state, trace(), ink)
        }
    }
}

// Shorter than the quickest pace, so the needle arrives before the next reading.
private const val MOVE_MS = 300

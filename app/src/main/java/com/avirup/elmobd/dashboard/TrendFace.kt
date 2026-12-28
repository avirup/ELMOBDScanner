package com.avirup.elmobd.dashboard

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.avirup.elmobd.engine.HistoryPoint
import kotlin.math.min
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal val TREND_SPAN = 60.seconds

// The points at one moment.
internal class Trace(val points: List<HistoryPoint> = emptyList(), val now: Duration = Duration.ZERO)

// The ends of a line's area. Small noise must not fill the whole height, so a tenth of the scale is always shown.
internal fun lineRange(values: List<Double>, scale: GaugeScale): ClosedFloatingPointRange<Double> {
    if (values.isEmpty()) return scale.low..scale.high
    val low = values.min()
    val high = values.max()
    val missing = (scale.high - scale.low) / 10 - (high - low)
    return if (missing <= 0) low..high else low - missing / 2..high + missing / 2
}

internal fun DrawScope.trend(state: TileState, trace: Trace, ink: FaceInk) {
    val w = size.width
    val h = size.height
    val d = min(w, h)
    write(ink, state.title.uppercase(), w * .5f, h * .13f, d * .15f, muted, w * .92f)
    write(ink, "${state.text} ${state.unit.orEmpty()}", w * .5f, h * .37f, d * .3f, ink.main(state), w * .9f, ink.sport)
    if (trace.points.isEmpty()) return
    val values = trace.points.map { it.value }
    val range = lineRange(values, state.scale)
    val area = Rect(w * .05f, h * .56f, w * .8f, h * .92f)
    line(trace.points, trace.now, TREND_SPAN, range.start, range.endInclusive, area, ink.accent, 2.dp.toPx())
    val step = (range.endInclusive - range.start) / 10
    write(ink, state.scale.text(values.max(), step), w * .9f, area.top + h * .03f, d * .09f, muted, w * .17f)
    write(ink, state.scale.text(values.min(), step), w * .9f, area.bottom - h * .03f, d * .09f, muted, w * .17f)
}

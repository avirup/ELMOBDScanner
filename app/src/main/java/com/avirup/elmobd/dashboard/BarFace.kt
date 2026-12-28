package com.avirup.elmobd.dashboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope

// "position" is the moving end of the bar, from 0 to 1. Null lights no segment.
internal fun DrawScope.bar(state: TileState, position: Float?, ink: FaceInk) {
    val scale = state.scale
    val w = size.width
    val h = size.height
    val red = scale.red
    val segments = if (scale.thousands) 70 else 50
    val width = w * .92f / segments
    for (i in 0 until segments) {
        val f = i.toFloat() / segments
        val color = if (red != null && f >= red - .001f) alarm else ink.accent
        // The unlit red zone stays visible.
        val fill = if (position != null && f < position) color else if (color == alarm) alarm.copy(alpha = .34f) else track
        val x = w * .04f + width * i
        if (ink.sport) {
            val lean = minOf(h * .08f, w * .028f)
            drawPath(Path().apply {
                moveTo(x, h * .51f)
                lineTo(x + lean, h * .25f)
                lineTo(x + lean + width * .8f, h * .25f)
                lineTo(x + width * .8f, h * .51f)
                close()
            }, fill)
        } else drawRect(fill, Offset(x, h * .27f), Size(width * .72f, h * if (i % 10 == 0) .29f else .24f))
    }
    val step = scale.step(if (scale.thousands) 9 else 5)
    for (mark in scale.marks(step)) {
        val f = scale.position(mark)
        write(ink, scale.text(mark, step), w * (.04f + .92f * f), h * .13f, h * .16f,
            if (red != null && f >= red - .001f) alarm else muted, w * .08f, ink.sport)
    }
    val title = if (state.reason == null && scale.thousands) "RPM ×1000" else state.title.uppercase()
    write(ink, title, w * .24f, h * .75f, h * .21f, muted, w * .42f)
    write(ink, "${state.text} ${state.unit.orEmpty()}", w * .74f, h * .75f, h * .34f, ink.coloured(state), w * .46f, ink.sport)
}

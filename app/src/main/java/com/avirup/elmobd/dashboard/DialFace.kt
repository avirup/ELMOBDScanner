package com.avirup.elmobd.dashboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private const val START = 145f
private const val SWEEP = 250f

// "position" is the moving needle, from 0 to 1. Null draws none.
internal fun DrawScope.dial(state: TileState, position: Float?, ink: FaceInk) {
    val scale = state.scale
    val d = min(size.width, size.height)
    val radius = d * .48f
    fun at(degrees: Float, length: Float): Offset {
        val angle = Math.toRadians(degrees.toDouble())
        return center + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (radius * length)
    }
    drawCircle(Brush.radialGradient(listOf(Color(0xFF1B2B38), Color(0xFF081119)), center, radius), radius)
    drawCircle(Brush.linearGradient(listOf(Color(0xFFB0CCD6), track, Color(0xFF617986))), radius, style = Stroke(d * .006f))
    val ring = radius * .96f
    fun arc(from: Float, to: Float, color: Color) = drawArc(color, START + from * SWEEP, (to - from) * SWEEP, false,
        center - Offset(ring, ring), Size(ring * 2, ring * 2), style = Stroke(d * .012f))
    drawCircle(track, ring, style = Stroke(d * .008f))
    if (position != null) arc(0f, position, ink.accent)
    val red = scale.red
    if (red != null) arc(red, 1f, alarm)

    val step = scale.step(9)
    val numbers = scale.marks(step)
    for (mark in scale.marks(step / 5)) {
        val f = scale.position(mark)
        val number = numbers.any { kotlin.math.abs(it - mark) < step / 10 }
        val color = if (red != null && f >= red) alarm else if (position != null && f <= position) ink.accent else if (number) bright else muted
        val angle = START + f * SWEEP
        drawLine(color, at(angle, .92f), at(angle, if (number) .81f else .87f), d * if (number) .008f else .003f)
    }
    for (number in numbers) {
        val f = scale.position(number)
        val place = at(START + f * SWEEP, .69f)
        write(ink, scale.text(number, step), place.x, place.y, d * .068f, if (red != null && f >= red) alarm else bright, d * .15f)
    }
    val note = state.reason ?: if (scale.thousands) "×1000 ${state.unit.orEmpty()}" else "${state.label} ${state.unit.orEmpty()}"
    write(ink, note, center.x, center.y + d * .125f, d * .047f, muted, d * .44f)
    write(ink, state.text, center.x, center.y + d * .276f, d * .17f, ink.main(state), d * .46f)

    // Last, so that it lies above the numbers.
    if (position != null) {
        val angle = START + position * SWEEP
        val tip = at(angle, .91f)
        val left = at(angle - 90, .027f)
        val right = at(angle + 90, .027f)
        drawPath(Path().apply {
            moveTo(tip.x, tip.y)
            lineTo(left.x, left.y)
            lineTo(right.x, right.y)
            close()
        }, alarm)
        drawLine(Color(0xFFFFB098), center, at(angle, .88f), d * .003f)
        drawLine(alarm, center, at(angle, -.16f), d * .016f)
    }
    drawCircle(Color(0xFF536D7C), d * .044f)
    drawCircle(Color(0xFF0D171F), d * .034f)
}

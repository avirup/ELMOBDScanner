package com.avirup.elmobd.dashboard

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.avirup.elmobd.engine.HistoryPoint
import kotlin.time.Duration

internal val bright = Color(0xFFF2F7FA)
internal val muted = Color(0xFFADBDCC)
internal val alarm = Color(0xFFFF5A47)
internal val track = Color(0xFF283741)

// The colour of one tile and the shared paint for its text.
internal class FaceInk(val accent: Color, val sport: Boolean, val paint: Paint) {
    fun main(state: TileState) = if (state.old) muted.copy(alpha = 0.6f) else bright
    fun coloured(state: TileState) = if (state.old) muted.copy(alpha = 0.6f) else accent
}

// Centred on x and y, and made smaller when it is wider than "width".
internal fun DrawScope.write(ink: FaceInk, text: String, x: Float, y: Float, height: Float, color: Color, width: Float, slant: Boolean = false) {
    if (text.isBlank() || height <= 0f || width <= 0f) return
    val paint = ink.paint
    paint.color = color.toArgb()
    paint.textSkewX = if (slant) -.12f else 0f
    paint.textSize = height
    val natural = paint.measureText(text)
    if (natural > width) paint.textSize = height * width / natural
    drawContext.canvas.nativeCanvas.drawText(text, x, y - (paint.ascent() + paint.descent()) / 2, paint)
}

// The line of a trend or graph. It breaks where readings are missing. "low" and "high" are the ends of the area.
internal fun DrawScope.line(points: List<HistoryPoint>, now: Duration, span: Duration, low: Double, high: Double, area: Rect, color: Color, width: Float) {
    var last: Offset? = null
    for (point in points) {
        val here = Offset(area.right - area.width * ((now - point.at) / span).coerceIn(0.0, 1.0).toFloat(),
            area.bottom - area.height * ((point.value - low) / (high - low)).coerceIn(0.0, 1.0).toFloat())
        val before = last
        if (before != null && point.joined) drawLine(color, before, here, width)
        // Alone between two gaps it would be invisible.
        else drawCircle(color, width * .6f, here)
        last = here
    }
    last?.let { drawCircle(color, width * 1.2f, it) }
}

package com.avirup.elmobd.dashboard

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.avirup.elmobd.engine.GEAR
import com.avirup.elmobd.engine.ROAD_SPEED
import kotlin.math.min

internal fun DrawScope.number(state: TileState, ink: FaceInk) {
    val w = size.width
    val h = size.height
    // Road speed is the largest number of every style. Its label is the unit below it.
    if (state.id == ROAD_SPEED) {
        write(ink, state.text, w * .5f, h * .41f, h * .96f, ink.main(state), w * .9f, ink.sport)
        write(ink, state.reason?.uppercase() ?: state.unit.orEmpty(), w * .5f, h * .895f, h * .117f, muted, w * .92f)
        return
    }
    val gear = state.id == GEAR
    val block = gear && ink.sport
    if (block) drawRoundRect(ink.accent, cornerRadius = CornerRadius(min(w, h) * .045f))
    val color = if (block) Color.Black else if (gear) ink.coloured(state) else ink.main(state)
    write(ink, state.title.uppercase(), w * .5f, h * if (block) .84f else .18f, min(h * .19f, w * .13f), if (block) Color.Black else muted, w * .92f)
    val unit = state.unit
    if (unit != null) {
        write(ink, state.text, w * .405f, h * .615f, h * .62f, color, w * .65f, ink.sport)
        write(ink, unit, w * .85f, h * .69f, h * .205f, ink.accent, w * .21f)
        return
    }
    val parts = lines(state.text)
    val height = if (parts.size == 1) h * .62f else h * .6f / parts.size
    val middle = h * if (block) .4f else .615f
    for ((i, line) in parts.withIndex())
        write(ink, line, w * .5f, middle + (i - (parts.size - 1) / 2f) * height, height, color, w * if (gear) .48f else .9f, ink.sport)
}

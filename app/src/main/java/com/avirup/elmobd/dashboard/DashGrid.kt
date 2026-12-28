package com.avirup.elmobd.dashboard

import com.avirup.elmobd.engine.ValueKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class DashStyle(val title: String, val accent: Long, val background: Long) {
    @SerialName("digital") Digital("Modern Digital", 0xFF64EACB, 0xFF071516),
    @SerialName("sport") Sport("Motorsport", 0xFFFFB633, 0xFF0D0E12),
    @SerialName("classic") Classic("OEM Classic", 0xFF56D7FF, 0xFF090F16)
}

@Serializable
enum class Face(val title: String) {
    @SerialName("number") Number("Number"), @SerialName("dial") Dial("Analogue dial"),
    @SerialName("bar") Bar("Segmented bar"), @SerialName("trend") Trend("Trend")
}

// "ecu" is null for the main ECU. "tint" is 0 for the colour of the style, else the accent of style 1 to 3.
@Serializable
data class Tile(val id: String, val face: Face, val x: Int, val y: Int, val w: Int, val h: Int, val tint: Int = 0, val ecu: String? = null) {
    val key get() = ValueKey(ecu, id)

    fun overlaps(other: Tile) = x < other.x + other.w && x + w > other.x && y < other.y + other.h && y + h > other.y
}

// The rules of one layout. The screen is always 12 by 24 cells, or 24 by 12 when it is wide.
class DashGrid(val wide: Boolean) {
    val cols = if (wide) 24 else 12
    val rows = if (wide) 12 else 24

    fun fits(tile: Tile, layout: List<Tile>, ignore: Int = -1) =
        tile.w in MIN_WIDTH..cols && tile.h in MIN_HEIGHT..rows && tile.x in 0..cols - tile.w && tile.y in 0..rows - tile.h &&
            tile.tint in 0..DashStyle.entries.size && layout.indices.none { it != ignore && layout[it].overlaps(tile) }

    fun valid(layout: List<Tile>) = layout.indices.all { fits(layout[it], layout, it) }

    // The first free place for a tile of the smallest size.
    fun space(layout: List<Tile>, id: String): Tile? {
        for (y in 0..rows - MIN_HEIGHT) for (x in 0..cols - MIN_WIDTH) {
            val tile = Tile(id, Face.Number, x, y, MIN_WIDTH, MIN_HEIGHT)
            if (fits(tile, layout)) return tile
        }
        return null
    }

    // The layout after moving or resizing one tile. Tiles of equal size swap places. Null when there is no room.
    fun change(layout: List<Tile>, index: Int, tile: Tile): List<Tile>? {
        val next = layout.toMutableList()
        if (fits(tile, layout, index)) {
            next[index] = tile
            return next
        }
        val old = layout[index]
        val swap = layout.indices.firstOrNull { it != index && layout[it].overlaps(tile) } ?: return null
        val other = layout[swap]
        if (tile.w != old.w || tile.h != old.h || other.w != old.w || other.h != old.h) return null
        next[index] = tile.copy(x = other.x, y = other.y)
        next[swap] = other.copy(x = old.x, y = old.y)
        return next
    }

    companion object {
        const val MIN_WIDTH = 3
        const val MIN_HEIGHT = 2
    }
}

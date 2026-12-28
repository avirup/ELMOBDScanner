package com.avirup.elmobd.dashboard

import com.avirup.elmobd.engine.StorageProblem
import com.avirup.elmobd.vehicles.MAX_SAVED_BYTES
import com.avirup.elmobd.vehicles.replaceSafely
import com.avirup.elmobd.vehicles.setAside
import java.io.File
import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

@Serializable
enum class Turn(val title: String) {
    @SerialName("upright") Upright("Portrait"), @SerialName("sideways") Sideways("Landscape"), @SerialName("automatic") Automatic("Automatic")
}

data class LayoutKey(val style: DashStyle, val wide: Boolean)

// Shared by all cars. Only changed layouts are in "layouts", so a better preset reaches everyone else.
data class Dashboards(val style: DashStyle = DashStyle.Digital, val turn: Turn = Turn.Upright, val layouts: Map<LayoutKey, List<Tile>> = emptyMap()) {
    fun layout(key: LayoutKey) = layouts[key] ?: preset(key.style, key.wide)
    fun with(key: LayoutKey, layout: List<Tile>) =
        copy(layouts = if (layout == preset(key.style, key.wide)) layouts - key else layouts + (key to layout))
}

@Serializable
private class LayoutJson(val style: DashStyle, val wide: Boolean, val tiles: List<Tile>)

@Serializable
private class DashboardsJson(val format: Int, val style: DashStyle, val turn: Turn, val layouts: List<LayoutJson> = emptyList())

// One JSON file. Not safe for several threads, so it needs one owner.
class DashboardFile(private val file: File) {
    var problem: StorageProblem? = null
        private set
    // A newer version of the app made it, or it could not be read. It is never overwritten.
    private var locked = false

    fun load(): Dashboards {
        if (!file.isFile) return Dashboards()
        try {
            require(file.length() <= MAX_SAVED_BYTES)
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            val format = requireNotNull((root["format"] as? JsonPrimitive)?.intOrNull)
            if (format > FORMAT) {
                locked = true
                problem = StorageProblem.NotSaved
                return Dashboards()
            }
            require(format == FORMAT)
            val json = Json.decodeFromJsonElement<DashboardsJson>(root)
            val layouts = json.layouts.associate { LayoutKey(it.style, it.wide) to it.tiles }
            require(layouts.size == json.layouts.size)
            // An ID that this version does not know keeps its tile and its place.
            for ((key, tiles) in layouts) require(tiles.isNotEmpty() && DashGrid(key.wide).valid(tiles))
            return Dashboards(json.style, json.turn, layouts)
        } catch (_: IOException) {
            // A read failure is not proof of damage.
            locked = true
        } catch (_: IllegalArgumentException) {
            file.setAside()
        }
        problem = StorageProblem.Damaged
        return Dashboards()
    }

    fun save(dashboards: Dashboards) {
        if (locked) return
        problem = try {
            file.replaceSafely(Json.encodeToString(DashboardsJson(FORMAT, dashboards.style, dashboards.turn,
                dashboards.layouts.map { (key, tiles) -> LayoutJson(key.style, key.wide, tiles) })))
            problem.takeIf { it == StorageProblem.Damaged }
        } catch (_: IOException) {
            StorageProblem.NotSaved
        }
    }

    private companion object { const val FORMAT = 1 }
}

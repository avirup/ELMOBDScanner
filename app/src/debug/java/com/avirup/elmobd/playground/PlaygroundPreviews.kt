package com.avirup.elmobd.playground

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.MapBlock
import com.avirup.elmobd.engine.MapEcu
import com.avirup.elmobd.engine.MapReading
import com.avirup.elmobd.ui.design.ScannerTheme

private fun value(id: String, name: String) = Measurement(id, name, width = 8, unit = "x")
private val engine = MapEcu("7E8", "Engine", main = true, answered = true, complete = false,
    readings = listOf(
        MapReading(RequestItem.standard(0x05), listOf(value("engine.coolant", "Coolant temperature")), Source.Connection),
        MapReading(RequestItem.standard(0x2F), listOf(value("fuel.level", "Fuel level")), Source.VehicleFile),
        MapReading(RequestItem.standard(0x24), emptyList(), Source.Connection)),
    blocks = listOf(MapBlock(RequestItem(0x21, 1), 38, listOf(value("engine.checked", "Engine speed")), listOf(value("engine.idle", "Idle speed target")))))
private val gearbox = MapEcu("7E9", null, main = false, answered = false, complete = true, readings = emptyList(), blocks = emptyList())

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun HomePreview() = ScannerTheme { PlaygroundHome("My car", true, CarMap(listOf(engine, gearbox)), {}, {}) }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun EcuPreview() = ScannerTheme { CarMapScreen(engine, true) {} }

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun EmptyPreview() = ScannerTheme { PlaygroundHome("My car", false, CarMap(emptyList()), {}, {}) }

package com.avirup.elmobd.playground

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.engine.Block
import com.avirup.elmobd.engine.BlockRecording
import com.avirup.elmobd.engine.CarMap
import com.avirup.elmobd.engine.LiveBlock
import com.avirup.elmobd.engine.MapBlock
import com.avirup.elmobd.engine.MapEcu
import com.avirup.elmobd.engine.MapReading
import com.avirup.elmobd.engine.PlaygroundPhase
import com.avirup.elmobd.engine.PlaygroundState
import com.avirup.elmobd.engine.RecordedRequest
import com.avirup.elmobd.engine.RecordingHeader
import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.engine.TripOutcome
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
private fun HomePreview() = ScannerTheme { PlaygroundHome("My car", true, CarMap(listOf(engine, gearbox)), 3, {}, {}, {}, {}) }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun EcuPreview() = ScannerTheme { CarMapScreen(engine, true) {} }

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun EmptyPreview() = ScannerTheme { PlaygroundHome("My car", false, CarMap(emptyList()), 0, {}, {}, {}, {}) }

private val blocks = listOf(1, 2).map { Block(Protocol.Can11Fast, "7E8", RequestItem(0x21, it), 38) }
private val bytes = mapOf(blocks[0] to LiveBlock(List(38) { it * 7 % 256 }, TripOutcome.Value, setOf(3, 4, 9, 17, 30), setOf(4, 17)))

@Composable
private fun Watch(state: PlaygroundState, moving: Boolean = false) = ScannerTheme {
    WatchPage(state, blocks, setOf(blocks[0].mark), bytes, mapOf("7E8" to "Engine ECU"), "", moving, null, {}, { _, _ -> }, {}, {}, {})
}

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun WatchPreview() = Watch(PlaygroundState(PlaygroundPhase.Watching, opened = true, ready = true, blocks = blocks))

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun MovingPreview() = Watch(PlaygroundState(PlaygroundPhase.Recording, opened = true, ready = true, blocks = blocks,
    label = "City drive", elapsed = 83_000), moving = true)

private val recording = BlockRecording(RecordingHeader("one", null, "My car", "Idle, then rev", 1_700_000_000_000, "7E8"), 125_000, TripEnd.Lost, 1,
    listOf(RecordedRequest("7E8", "2101", 340, 2), RecordedRequest("7E8", "010C", 351, 0)))

@Preview(widthDp = 360, heightDp = 760)
@Composable
private fun RecordingsPreview() = ScannerTheme { RecordingList(listOf(recording), null, {}) {} }

@Preview(widthDp = 360, heightDp = 760)
@Preview(widthDp = 320, heightDp = 640, fontScale = 1.5f)
@Composable
private fun RecordingPreview() = ScannerTheme { RecordingPage(recording, null, {}, {}) {} }

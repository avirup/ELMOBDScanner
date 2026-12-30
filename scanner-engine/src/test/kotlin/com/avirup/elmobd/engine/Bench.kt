package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import com.avirup.elmobd.vehicles.CarStore
import com.avirup.elmobd.vehicles.VehicleFile
import com.avirup.elmobd.vehicles.VehicleFileReader
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

internal val rpm = ValueKey("7E8", "engine.rpm")
internal val coolant = ValueKey("7E8", "engine.coolant")
internal val fuel = ValueKey("7E8", "fuel.level")
internal val idle = ValueKey("7E8", "engine.idleTarget")
internal val replies = mapOf("0100" to "7E806410008100001", "0120" to "7E806412000020000", "010C" to "7E804410C1AF8",
    "0105" to "7E803410564", "012F" to "7E803412F80", "2101" to "7E803610154")

internal fun file(protocol: String = "6", id: String = "example.car", calibration: String = "EXAMPLE-001") = VehicleFileReader().read("""
    {"format": 3, "id": "$id", "version": 1, "name": "Example", "source": "Test", "licence": "None",
     "protocol": "$protocol", "ecus": [{"address": "7E8", "calibrations": ["$calibration"], "supports": ["05", "2F"], "reads": [
       {"request": "2101", "bytes": 1, "values": [
         {"id": "engine.idleTarget", "name": "Idle", "width": 8, "factor": 10, "unit": "rpm", "confirmed": false}]}]}]}""")

// The app's side of a connection to a simulated car.
@OptIn(ExperimentalCoroutinesApi::class)
internal class Bench(val test: TestScope, files: List<VehicleFile> = emptyList(), store: CarStore? = null, tripStore: TripStore? = null,
                     scanStore: ScanStore? = null, playgroundStore: PlaygroundStore? = null) {
    val adapter = SimulatedAdapter(test.backgroundScope).also { car(it, replies) }
    val transports = TransportFactory { adapter.transport() }
    val scanner = ScannerRepository(test.backgroundScope, test.testTimeSource, StandardTestDispatcher(test.testScheduler), files = { files }, store = store, tripStore = tripStore, scanStore = scanStore,
        playgroundStore = playgroundStore) { 5 }

    fun car(adapter: SimulatedAdapter, replies: Map<String, String>) {
        adapter.replies.clear()
        for ((wire, text) in replies) adapter.replies[wire] = SimulatedAdapter.Answer(text)
        adapter.replies["ATDPN"] = SimulatedAdapter.Answer("A6")
    }
    fun pass(time: Duration) { test.advanceTimeBy(time); test.runCurrent() }
    fun want(vararg keys: ValueKey) = scanner.want(keys.toSet())
    fun number(key: ValueKey) = ((scanner.readings.value[key]?.sample as? Evidence.Known)?.value as? MeasuredValue.Number)?.value
    fun source(key: ValueKey) = scanner.capabilities.value.find { it.key == key }?.source
    fun support(pid: Int) = scanner.discovered.value.support("7E8", pid)
    fun asked(wire: String) = adapter.received.count { it == wire }
    val vehicle get() = scanner.discovered.value.vehicle

    // Unplugs the adapter and plugs it into a car with these replies.
    fun replug(replies: Map<String, String>) {
        car(adapter, replies)
        adapter.unplug()
        pass(500.milliseconds)
        adapter.taken()
        pass(8.seconds)
    }
}
internal fun bench(vararg files: VehicleFile, body: suspend Bench.() -> Unit) = runTest { Bench(this, files.toList()).body() }

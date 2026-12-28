package com.avirup.elmobd.engine

import com.avirup.elmobd.core.*
import com.avirup.elmobd.vehicles.VehicleEcu
import com.avirup.elmobd.vehicles.VehicleFile
import com.avirup.elmobd.vehicles.BundledFiles
import com.avirup.elmobd.vehicles.BundledTestData
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

// Connects to an imitation of each car that comes with the app, built from its own file.
@OptIn(ExperimentalCoroutinesApi::class)
class BundledFilesTest {
    private val files = BundledFiles.all.filter { it.protocol?.isCan == true }
    private val standard = MeasurementCatalogue.standard

    private fun connect(file: VehicleFile, supports: (VehicleEcu) -> Set<Int>, chosen: Boolean = true, check: (ScannerRepository) -> Unit) = runTest {
        val adapter = SimulatedAdapter(backgroundScope)
        fun reply(wire: String, text: String) { adapter.replies[wire] = SimulatedAdapter.Answer(text) }
        reply("ATDPN", "A${file.protocol?.code}")
        for (page in 0..0xE0 step 0x20) {
            val answers = file.ecus.mapNotNull { ecu ->
                val last = supports(ecu).maxOrNull() ?: 0
                if (page > last) return@mapNotNull null
                val bits = (1..32).map { if (page + it in supports(ecu) || it == 32 && last > page + 32) 1 else 0 }
                frames(ecu.address, listOf(0x41, page) + bits.chunked(8).map { it.joinToString("").toInt(2) })
            }
            if (answers.isNotEmpty()) reply("01%02X".format(page), answers.joinToString("\r"))
        }
        for (ecu in file.ecus) for (read in ecu.reads) {
            val wire = read.request.wire
            val prefix = wire.chunked(2).map { it.toInt(16) }.toMutableList()
            prefix[0] += 0x40
            val data = BundledTestData.bytes(BundledTestData.samples(file, ecu, read).first())
            adapter.addressed[AdapterCommands.askOnly(ecu.address).wire to wire] =
                SimulatedAdapter.Answer(frames(ecu.address, prefix + data))
        }
        val scanner = ScannerRepository(backgroundScope, testTimeSource, StandardTestDispatcher(testScheduler)) { 5 }
        val codes = file.ecus.mapNotNull { ecu -> ecu.calibrations.firstOrNull()?.let { calibrationReply(ecu.address, it) } }
        if (codes.isNotEmpty()) reply("0904", codes.joinToString("\r"))
        if (chosen) scanner.choose(file)
        scanner.want(file.ecus.flatMap { ecu -> ecu.reads.flatMap { it.layout.fields }.map { ValueKey(ecu.address, it.id) } }.associateWith { 1.seconds })
        scanner.connect(TransportFactory { adapter.transport() })
        advanceTimeBy(15.seconds)
        runCurrent()
        check(scanner)
    }

    @Test fun theCarOffersItsStandardReadingsAndItsOwn() {
        assertTrue(files.isNotEmpty())
        for (file in files) connect(file, { it.supports }) { scanner ->
            val expected = file.ecus.flatMap { ecu ->
                val listed = ecu.supports.flatMap { standard.layouts.getValue(it).fields }.map { it.id }
                val special = ecu.reads.flatMap { it.layout.fields }.map { it.id }
                    // Such a copy stands aside for a standard reading that the car has.
                    .filter { it !in listed }
                (listed + special).map { ValueKey(ecu.address, it) }
            }.toSet()
            assertEquals(expected, scanner.capabilities.value.map { it.key }.toSet(), file.id)
            assertEquals(expected.size, scanner.capabilities.value.size, file.id)
        }
    }

    // Without standard readings the car's own copies take over, so every value of the file is read.
    @Test fun everyValueOfTheFileArrives() {
        for (file in files) connect(file, { emptySet() }) { scanner ->
            for (ecu in file.ecus) for (read in ecu.reads) {
                for (field in read.layout.fields) {
                    val sample = scanner.readings.value[ValueKey(ecu.address, field.id)]?.sample
                    assertIs<Evidence.Known<MeasuredValue>>(sample, "${file.id} ${field.id}")
                }
                BundledTestData.checkValues(BundledTestData.samples(file, ecu, read).first()) { id ->
                    (scanner.readings.value[ValueKey(ecu.address, id)]?.sample as? Evidence.Known)?.value
                }
            }
        }
    }

    // From the car's answers alone.
    @Test fun theAppFindsTheFileOfEachCar() {
        for (file in files.filter { file -> file.ecus.any { it.calibrations.isNotEmpty() } })
            connect(file, { it.supports }, chosen = false) { scanner ->
                val selected = assertNotNull(scanner.selectedFile.value, file.id)
                assertEquals(file.id, selected.file.id)
                assertTrue(selected.byApp && selected.noticeDue)
                for (ecu in file.ecus) for (read in ecu.reads) for (field in read.layout.fields) {
                    val actual = scanner.capabilities.value.single { it.ecu == ecu.address && it.measurement.id == field.id }
                    val standardPid = ecu.supports.find { pid -> standard.layouts.getValue(pid).fields.any { it.id == field.id } }
                    assertEquals(standardPid?.let(RequestItem::standard) ?: read.request, actual.request)
                }
            }
    }
}

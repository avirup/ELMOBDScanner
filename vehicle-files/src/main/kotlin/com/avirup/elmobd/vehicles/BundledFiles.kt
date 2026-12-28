package com.avirup.elmobd.vehicles

import com.avirup.elmobd.core.Protocol

// The vehicle files that come with the app. Android cannot list a folder inside it, so index.txt names them.
object BundledFiles {
    // Reads the files on first use.
    val all: List<VehicleFile> by lazy {
        val reader = VehicleFileReader()
        val ids = mutableSetOf<String>()
        buildList {
            for (id in text("index.txt").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
                check(ids.add(id)) { "Duplicate vehicle file: $id" }
                val file = reader.read(text("$id.json"))
                check(file.id == id) { "Vehicle file name does not match its id: $id" }
                add(file)
            }
        }
    }

    private fun text(name: String) = checkNotNull(javaClass.getResourceAsStream("/vehicles/$name")) { "Missing file: $name" }
        .bufferedReader().use { it.readText() }
}

// The bus, one ECU and its software must all agree. "calibrations" is what each ECU of the car reported.
fun VehicleFile.fits(bus: Protocol, calibrations: Map<String, Set<String>>) = protocol == bus && ecus.any { ecu ->
    calibrations[ecu.address].orEmpty().any { it in ecu.calibrations }
}

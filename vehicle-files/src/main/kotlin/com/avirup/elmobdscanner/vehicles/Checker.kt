package com.avirup.elmobdscanner.vehicles

import java.io.File
import kotlin.system.exitProcess

private val safePath = Regex("[a-z0-9-]+/[a-z0-9.-]+\\.json")

// check <file or folder>...   Checks files and prints what they contain.
// bundle <folder> <folder>    Checks every file, then copies them with the short list.
fun main(args: Array<String>) {
    val action = args.firstOrNull()
    if (action == "check" && args.size > 1) exitProcess(check(args.drop(1).map(::File)))
    if (action == "bundle" && args.size == 3) exitProcess(bundle(File(args[1]), File(args[2])))
    System.err.println("Use: check <file or folder>... or bundle <from folder> <to folder>")
    exitProcess(2)
}

private fun read(file: File): VehicleFile? = try {
    parseVehicleFile(file.readBytes())
} catch (e: VehicleFileException) {
    System.err.println("$file: ${e.message}")
    null
}

private fun File.vehicleFiles() = walkTopDown().filter { it.isFile && it.extension == "json" }.sortedBy { it.path }.toList()

private fun check(paths: List<File>): Int {
    val files = paths.flatMap { if (it.isDirectory) it.vehicleFiles() else listOf(it) }
    var bad = if (files.isEmpty()) 1.also { System.err.println("No vehicle files found") } else 0
    for (file in files) {
        val v = read(file)
        if (v == null) { bad++; continue }
        println("${file.path}: ${v.name}, ${v.tag}, ${v.status}, ${v.modules.size} modules, ${v.requests.size} reads, " +
            "${v.fields.size} fields, ${v.tests.size} tests, ${file.length()} bytes")
    }
    return if (bad == 0) 0 else 1
}

private fun bundle(from: File, to: File): Int {
    val sources = from.vehicleFiles()
    val files = sources.map { it.relativeTo(from).invariantSeparatorsPath to read(it) }
    val problems = files.count { it.second == null } + files.count { (path, _) ->
        !safePath.matches(path).also { ok -> if (!ok) System.err.println("$path: use <make>/<file>.json in lowercase") }
    } + files.mapNotNull { it.second }.groupBy { it.id }.values.count { same ->
        (same.size > 1).also { if (it) System.err.println("${same[0].id}: used by two files") }
    }
    if (problems > 0) return 1
    to.deleteRecursively()
    for ((path, v) in files) File(to, path).apply { parentFile.mkdirs() }.writeText(v!!.json)
    File(to.apply { mkdirs() }, "index.json").writeText(writeIndex(files.map { (path, v) -> v!!.entry(path) }))
    println("Bundled ${files.size} vehicle files")
    return 0
}

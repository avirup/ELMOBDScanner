package com.avirup.elmobd.vehicles

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

// Everything found in the folder. "damaged" counts files that were set aside.
class SavedRecords(val cars: List<CarRecord> = emptyList(), val adapters: List<AdapterRecord> = emptyList(), val damaged: Int = 0)

// One file for each car and one for all adapters. Not safe for several threads, so it needs one owner.
// Writing throws IOException.
class CarStore(private val folder: File) {
    private var adaptersLocked = false

    fun load(): SavedRecords {
        var damaged = 0
        fun <T> File.readAs(read: (String) -> T): T? = try {
            if (length() > MAX_BYTES) throw RecordError("The file is too large")
            read(readText())
        } catch (_: NewerRecord) {
            // A newer version of the app made it. Leave it for that version.
            if (name == ADAPTERS) adaptersLocked = true
            null
        } catch (_: RecordError) {
            damaged++
            // If this fails, the file is simply found again next time.
            runCatching { Files.move(toPath(), File(folder, "$name.damaged").toPath(), REPLACE_EXISTING) }
            null
        }
        val cars = folder.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(CAR) && it.name.endsWith(".json") }.sortedBy { it.name }
            .mapNotNull { file -> file.readAs { text ->
                RecordJson.car(text).also { if (nameOf(it.id) != file.name) throw RecordError("The name does not match") }
            } }
        val adapters = File(folder, ADAPTERS).takeIf { it.isFile }?.readAs(RecordJson::adapters).orEmpty()
        return SavedRecords(cars, adapters, damaged)
    }

    fun save(car: CarRecord) = write(nameOf(car.id), RecordJson.text(car))
    fun save(adapters: List<AdapterRecord>) { if (!adaptersLocked) write(ADAPTERS, RecordJson.text(adapters)) }
    fun delete(id: String) { Files.deleteIfExists(File(folder, nameOf(id)).toPath()) }

    private fun nameOf(id: String): String {
        require(plain.matches(id)) { "Not a record id" }
        return "$CAR$id.json"
    }

    // The new text replaces the old only when it is complete on the disk.
    private fun write(name: String, text: String) {
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) throw IOException("The folder cannot be made")
        val part = File(folder, "$name.part")
        try {
            FileOutputStream(part).use {
                it.write(text.encodeToByteArray())
                it.fd.sync()
            }
            Files.move(part.toPath(), File(folder, name).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            part.delete()
        }
    }

    private companion object {
        const val MAX_BYTES = 256 * 1024L
        const val CAR = "car-"
        const val ADAPTERS = "adapters.json"
        val plain = Regex("[A-Za-z0-9-]{1,64}")
    }
}

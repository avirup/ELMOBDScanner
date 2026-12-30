package com.avirup.elmobd.vehicles

import java.io.File
import java.io.IOException
import java.nio.file.Files

// Everything found in the folder. "damaged" counts files that could not be read.
class SavedRecords(val cars: List<CarRecord> = emptyList(), val adapters: List<AdapterRecord> = emptyList(), val damaged: Int = 0)

// One file for each car and one for all adapters. Not safe for several threads, so it needs one owner.
// Writing throws IOException.
class CarStore(private val folder: File) {
    private val lockedFiles = mutableSetOf<String>()

    fun load(): SavedRecords {
        var damaged = 0
        fun <T> File.readAs(read: (String) -> T): T? = try {
            if (length() > MAX_SAVED_BYTES) throw RecordError("The file is too large")
            read(readText())
        } catch (_: NewerRecord) {
            // A newer version of the app made it. Leave it for that version.
            lockedFiles += name
            null
        } catch (_: IOException) {
            // A read failure is not proof of damage. Leave the original in place.
            lockedFiles += name
            damaged++
            null
        } catch (_: RecordError) {
            damaged++
            setAside()
            null
        }
        val cars = folder.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(CAR) && it.name.endsWith(".json") }.sortedBy { it.name }
            .mapNotNull { file -> file.readAs { text ->
                RecordJson.car(text).also { if (!plain.matches(it.id) || nameOf(it.id) != file.name) throw RecordError("The name does not match") }
            } }
        val adapters = File(folder, ADAPTERS).takeIf { it.isFile }?.readAs(RecordJson::adapters).orEmpty()
        return SavedRecords(cars, adapters, damaged)
    }

    fun save(car: CarRecord) = write(nameOf(car.id), RecordJson.text(car))
    fun save(adapters: List<AdapterRecord>) = write(ADAPTERS, RecordJson.text(adapters))
    fun delete(id: String) {
        val name = nameOf(id)
        if (name !in lockedFiles) Files.deleteIfExists(File(folder, name).toPath())
        FindingsStore.delete(folder, id)
    }

    private fun nameOf(id: String): String {
        require(plain.matches(id)) { "Not a record id" }
        return "$CAR$id.json"
    }

    private fun write(name: String, text: String) {
        if (name !in lockedFiles) File(folder, name).replaceSafely(text)
    }

    private companion object {
        const val CAR = "car-"
        const val ADAPTERS = "adapters.json"
        val plain = Regex("[A-Za-z0-9-]{1,64}")
    }
}

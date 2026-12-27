package com.avirup.elmobd.core

// LocalCopy means that the car itself said it during an earlier connection.
enum class Source { VehicleFile, LocalCopy, Connection }

// "at" is the phone's date and time in milliseconds. A vehicle file has neither a time nor an adapter.
data class Origin(val ecu: String, val source: Source, val at: Long? = null, val adapter: Firmware? = null) {
    init {
        require(ecu.isNotBlank())
        require(if (fromCar) at != null else at == null && adapter == null) { "$source has the wrong details" }
    }

    val fromCar: Boolean get() = source != Source.VehicleFile
}

// What is known about one fact of one ECU. Not data classes, because printing one must never reveal a VIN.
sealed interface Evidence<out T> {
    val origin: Origin? get() = null

    data object NotAsked : Evidence<Nothing>
    // Nothing came, or the ECU refused for now. It can be asked again.
    class NotAnswered(val refusal: Int? = null) : Evidence<Nothing>
    // Something came, but it was damaged or belonged to another request.
    data object Invalid : Evidence<Nothing>
    // The refusal is null when the ECU's own list leaves this out.
    class Unsupported(override val origin: Origin, val refusal: Int? = null) : Evidence<Nothing>
    class Known<T>(val value: T, override val origin: Origin) : Evidence<T>

    companion object {
        // Service not supported, item not supported, item out of range. Other reasons may pass.
        private val permanent = setOf(0x11, 0x12, 0x31)

        // The answer must be about this fact alone. A refused group of readings says nothing about each one.
        // Null means that this ECU was not heard.
        fun <T> of(answer: EcuAnswer<T>?, at: Long, adapter: Firmware? = null): Evidence<T> = when (answer) {
            null, is EcuAnswer.Waiting -> NotAnswered()
            is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> Invalid
            is EcuAnswer.Refused ->
                if (answer.code in permanent) Unsupported(Origin(answer.ecu, Source.Connection, at, adapter), answer.code)
                else NotAnswered(answer.code)
            is EcuAnswer.Data -> Known(answer.value, Origin(answer.ecu, Source.Connection, at, adapter))
        }
    }
}

// Puts newer evidence over older. The order of the calls decides, not the times, because the phone's clock can
// be set back. A difference is not reported: the newest valid reply simply wins.
fun <T> Evidence<T>.over(older: Evidence<T>): Evidence<T> {
    val before = older.origin ?: return if (this is Evidence.NotAsked) older else this
    val now = origin ?: return older
    requireSameEcu(now, before)
    // The car has answered this before, so a refusal does not erase its answer.
    val refused = this is Evidence.Unsupported && refusal != null
    return if (refused && older is Evidence.Known && before.fromCar) older else this
}

// Applies the ECU's own list of what it supports, as given by SupportBitmap.supports.
fun <T> Evidence<T>.withSupport(supported: Boolean?, listedBy: Origin): Evidence<T> {
    origin?.let { requireSameEcu(listedBy, it) }
    return when {
        supported == false -> Evidence.Unsupported(listedBy)
        // Now listed, so it is worth asking again.
        supported == true && this is Evidence.Unsupported -> Evidence.NotAsked
        else -> this
    }
}

// The starting point of a new connection. What the car said stays. Everything else comes from the vehicle file
// as it is now, so a new version of the file never replaces what the car reported.
fun <T> Evidence<T>.reopened(file: Evidence<T> = Evidence.NotAsked): Evidence<T> {
    require(file is Evidence.NotAsked || file.origin?.fromCar == false) { "This is not from a vehicle file" }
    val before = origin?.takeIf { it.fromCar } ?: return file
    file.origin?.let { requireSameEcu(it, before) }
    val saved = before.copy(source = Source.LocalCopy)
    return when (this) {
        is Evidence.Known -> Evidence.Known(value, saved)
        is Evidence.Unsupported -> Evidence.Unsupported(saved, refusal)
        else -> file
    }
}

private fun requireSameEcu(one: Origin, other: Origin) =
    require(one.ecu == other.ecu) { "Evidence of ${one.ecu} and ${other.ecu} must stay apart" }

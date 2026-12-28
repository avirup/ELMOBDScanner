package com.avirup.elmobd.core

// An opaque handle supplied by the owner. Reuse it only for the same car.
class VehicleScope
// Firmware does not tell two adapters apart, but the Bluetooth address does.
data class AdapterScope(val address: String)

sealed class Fact(address: String?) {
    abstract val vehicle: VehicleScope
    abstract val ecu: String?
    init { require(address == null || address.isNotBlank()) }

    // A vehicle-wide discovery such as protocol has no ECU address.
    data class Discovery(override val vehicle: VehicleScope, override val ecu: String?, val id: String) : Fact(ecu) {
        init { require(id.isNotBlank()) }
    }

    data class Support(override val vehicle: VehicleScope, override val ecu: String, val pid: Int) : Fact(ecu) {
        init { require(SupportBitmap.isReading(pid)) }
    }

    data class Live(override val vehicle: VehicleScope, override val ecu: String, val measurementId: String) : Fact(ecu) {
        init { require(measurementId.isNotBlank()) }
    }

    final override fun toString() = "Fact"
}

enum class Source(private val priority: Int) {
    VehicleFile(0), LocalCopy(1), Connection(2);

    val fromCar get() = this != VehicleFile
    internal fun supersedes(previous: Source) = priority >= previous.priority
}

// Time is for display. Firmware describes an adapter but does not identify it.
data class Origin(val fact: Fact, val source: Source, val at: Long? = null, val adapter: Firmware? = null,
                  val adapterScope: AdapterScope? = null) {
    init {
        require(if (source.fromCar) at != null else at == null && adapter == null && adapterScope == null)
        require(fact !is Fact.Live || source == Source.Connection)
    }

    internal fun requireSameFact(other: Origin) = require(fact == other.fact) { "Cannot combine different facts" }

    override fun toString() = "Origin($source)"
}

// Keep values out of toString. Failed attempts do not supply a fact.
sealed interface Evidence<out T> {
    val origin: Origin? get() = null
    data object NotAsked : Evidence<Nothing>
    class NotAnswered(val refusal: Int? = null) : Evidence<Nothing>
    data object Invalid : Evidence<Nothing>
    class Unsupported internal constructor(override val origin: Origin, val refusal: Int? = null) : Evidence<Nothing>
    class Known<T> internal constructor(val value: T, override val origin: Origin) : Evidence<T> {
        init { require(accepts(origin.fact, value)) }
    }

    companion object {
        private fun accepts(fact: Fact, value: Any?): Boolean = when (fact) {
            is Fact.Support -> value == true
            is Fact.Live -> value is MeasuredValue
            is Fact.Discovery -> value != null
        }

        fun <T : Any> discovery(value: T, origin: Origin): Known<T> {
            require(origin.fact is Fact.Discovery)
            require(value is String || value is Boolean || value is Int || value is Long ||
                value is Protocol || value is SupportBitmap || (value is Double && value.isFinite()))
            return Known(value, origin)
        }

        // A file says what its model supports. It never says what a car lacks.
        fun listed(origin: Origin): Evidence<Boolean> {
            require(origin.fact is Fact.Support && origin.source == Source.VehicleFile)
            return Known(true, origin)
        }

        // Select the requested measurement before creating evidence for a live sample.
        fun live(values: Map<String, MeasuredValue>, origin: Origin): Evidence<MeasuredValue> {
            val fact = origin.fact
            require(fact is Fact.Live)
            val value = values[fact.measurementId] ?: return NotAnswered()
            return Known(value, origin)
        }

        // "asked" is the single item requested for a discovery. Support already names its own. The request is not
        // part of the fact, so a vehicle file can state the same fact.
        fun <T> of(answer: EcuAnswer<T>?, origin: Origin, asked: RequestItem? = null): Evidence<T> {
            require(asked == null || origin.fact is Fact.Discovery)
            require(origin.source == Source.Connection)
            require(answer == null || answer.ecu == origin.fact.ecu)
            val request = when (val fact = origin.fact) {
                is Fact.Discovery -> asked
                is Fact.Support -> RequestItem.standard(fact.pid)
                is Fact.Live -> null
            }
            return when (answer) {
                null, is EcuAnswer.Waiting -> NotAnswered()
                is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> Invalid
                is EcuAnswer.Refused -> {
                    if (request != null && answer.service == request.service &&
                        answer.singleItem == request.item && answer.permanent)
                        Unsupported(origin, answer.code)
                    else NotAnswered(answer.code)
                }
                is EcuAnswer.Data -> if (origin.fact is Fact.Discovery && request != null && answer.request == request)
                    Known(answer.value, origin) else Invalid
            }
        }

        // A positive bit confirms support even when the value has never been requested.
        fun support(page: SupportBitmap, origin: Origin): Evidence<Boolean> {
            val fact = origin.fact
            require(fact is Fact.Support)
            return when (page.supports(fact.pid)) {
                true -> Known(true, origin)
                false -> Unsupported(origin)
                null -> NotAsked
            }
        }
    }
}

// The same finding about a car that got a new scope.
internal fun <T> Evidence<T>.movedTo(other: VehicleScope): Evidence<T> {
    val moved = origin?.let { it.copy(fact = (it.fact as Fact.Discovery).copy(vehicle = other)) } ?: return this
    return when (this) {
        is Evidence.Known -> Evidence.Known(value, moved)
        is Evidence.Unsupported -> Evidence.Unsupported(moved, refusal)
        else -> this
    }
}

// Within a source, delivery order wins even if the phone clock moved backwards.
fun <T> Evidence<T>.over(older: Evidence<T>): Evidence<T> {
    val before = older.origin ?: return if (this is Evidence.NotAsked) older else this
    val now = origin ?: return older
    now.requireSameFact(before)
    if (!now.source.supersedes(before.source)) return older
    if (this is Evidence.Unsupported && refusal != null && before.source.fromCar && older is Evidence.Known) return older
    return this
}

// Only durable discoveries move to the next connection. A removed file entry disappears.
fun <T> Evidence<T>.reopened(file: Evidence<T> = Evidence.NotAsked): Evidence<T> {
    require(file is Evidence.NotAsked || file.origin?.source == Source.VehicleFile)
    val before = origin ?: return file
    file.origin?.let { before.requireSameFact(it) }
    if (before.fact is Fact.Live || !before.source.fromCar) return file
    if (before.source == Source.LocalCopy) return this
    val saved = before.copy(source = Source.LocalCopy)
    return when (this) {
        is Evidence.Known -> Evidence.Known(value, saved)
        is Evidence.Unsupported -> Evidence.Unsupported(saved, refusal)
        else -> file
    }
}

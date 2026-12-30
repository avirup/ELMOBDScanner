package com.avirup.elmobd.vehicles

import java.util.Base64
import java.util.BitSet
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

// Block numbers of one service. Saved as one bit for each, because a service can have 65,536 of them.
@Serializable(IdSetText::class)
class IdSet private constructor(private val bits: BitSet) {
    val size get() = bits.cardinality()
    operator fun contains(id: Int) = bits[id]
    fun bits(): BitSet = bits.clone() as BitSet

    override fun equals(other: Any?) = other is IdSet && bits == other.bits
    override fun hashCode() = bits.hashCode()

    companion object {
        val None = IdSet(BitSet())
        fun of(bits: BitSet) = IdSet(bits.clone() as BitSet)
        fun of(ids: Iterable<Int>) = IdSet(BitSet().apply { for (id in ids) set(id) })
    }
}

internal object IdSetText : KSerializer<IdSet> {
    private const val LARGEST = 0x10000 / 8
    override val descriptor = PrimitiveSerialDescriptor("IdSet", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: IdSet) = encoder.encodeString(Base64.getEncoder().encodeToString(value.bits().toByteArray()))
    override fun deserialize(decoder: Decoder): IdSet {
        val bytes = Base64.getDecoder().decode(decoder.decodeString())
        require(bytes.size <= LARGEST) { "Too many block numbers" }
        return IdSet.of(BitSet.valueOf(bytes))
    }
}

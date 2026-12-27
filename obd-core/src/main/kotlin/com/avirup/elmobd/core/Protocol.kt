package com.avirup.elmobd.core

// How a reply is laid out. Speed and start-up differ between protocols, but never change the layout.
enum class Framing(val maxMessageBytes: Int, val serialOverhead: Int = 0, val canDigits: Int = 0) {
    J1850(7, serialOverhead = 4), Iso9141(7, serialOverhead = 4), Kwp(255, serialOverhead = 5),
    Can11(4095, canDigits = 3), Can29(4095, canDigits = 8)
}

// The standard OBD protocols, with the numbers an ELM327 uses. It also has A, B and C. They are not
// standard OBD, so they are left out and their replies are never guessed at.
enum class Protocol(val code: Char, val framing: Framing) {
    J1850Pwm('1', Framing.J1850), J1850Vpw('2', Framing.J1850), Iso9141('3', Framing.Iso9141),
    KwpSlowStart('4', Framing.Kwp), KwpFastStart('5', Framing.Kwp),
    Can11Fast('6', Framing.Can11), Can29Fast('7', Framing.Can29),
    Can11Slow('8', Framing.Can11), Can29Slow('9', Framing.Can29);

    // Speed and start-up do not change a reply. J1850 PWM and VPW have different headers.
    val layout: Protocol get() = when (this) {
        Can11Slow -> Can11Fast
        Can29Slow -> Can29Fast
        KwpFastStart -> KwpSlowStart
        else -> this
    }

    val isCan get() = framing.canDigits != 0
    internal val maxMessageBytes get() = framing.maxMessageBytes

    fun decode(lines: List<String>): BusReply =
        if (isCan) CanDecoder.decode(this, lines) else SerialDecoder.decode(this, lines)

    companion object {
        fun of(code: Char): Protocol? = entries.find { it.code == code }
    }
}

// A damaged line may still have a readable source. It is a hint, never evidence.
sealed interface BusPart { val ecu: String? }
class UnreadableLine(val text: String, override val ecu: String? = null) : BusPart

// Keep raw data out of toString and copy only the finished payload.
class EcuMessage(override val ecu: String, bytes: List<Int>) : BusPart {
    val bytes: List<Int> = java.util.Collections.unmodifiableList(ArrayList(bytes))
}

// Serial parts stay in wire order. A joined CAN message appears at its final frame.
class BusReply internal constructor(val protocol: Protocol, collect: MutableList<BusPart>.() -> Unit) {
    val parts: List<BusPart> = buildList(collect)
    val messages: List<EcuMessage> get() = parts.filterIsInstance<EcuMessage>()
    val unreadable: List<String> get() = parts.mapNotNull { (it as? UnreadableLine)?.text }

    internal companion object {
        fun rejected(protocol: Protocol, lines: List<String>) = BusReply(protocol) { lines.mapTo(this) { UnreadableLine(it) } }
    }
}

// On failure the prefix is available only for identifying a damaged line's source.
internal fun String.readWholeBytes(limit: Int, into: MutableList<Int>, start: Int = 0): Boolean {
    var i = start
    while (i < length) {
        if (this[i] == ' ') {
            i++
            continue
        }
        if (into.size >= limit || i + 1 >= length) return false
        val high = this[i].hexDigit() ?: return false
        val low = this[i + 1].hexDigit() ?: return false
        into.add(high * 16 + low)
        i += 2
    }
    return into.isNotEmpty()
}

private fun Char.hexDigit(): Int? = when (this) {
    in '0'..'9' -> this - '0'
    in 'A'..'F' -> this - 'A' + 10
    in 'a'..'f' -> this - 'a' + 10
    else -> null
}

internal fun List<Int>.requireBytes() {
    require(all { it in 0..255 }) { "Data must contain only bytes" }
}

// Caller checks bounds. A 32-bit field may span five bytes when unaligned.
internal fun List<Int>.unsignedBits(bit: Int, width: Int): Long {
    val last = bit + width - 1
    var word = 0L
    for (index in bit / 8..last / 8) word = (word shl 8) or this[index].toLong()
    return (word ushr (7 - last % 8)) and ((1L shl width) - 1)
}

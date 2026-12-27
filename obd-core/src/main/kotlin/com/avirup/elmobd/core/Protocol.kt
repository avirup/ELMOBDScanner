package com.avirup.elmobd.core

// How a reply is laid out. Speed and start-up differ between protocols, but never change the layout.
enum class Framing { J1850, Iso9141, Kwp, Can11, Can29 }

// The standard OBD protocols, with the numbers an ELM327 uses. It also has A, B and C. They are not
// standard OBD, so they are left out and their replies are never guessed at.
enum class Protocol(val code: Char, val framing: Framing) {
    J1850Pwm('1', Framing.J1850), J1850Vpw('2', Framing.J1850), Iso9141('3', Framing.Iso9141),
    KwpSlowStart('4', Framing.Kwp), KwpFastStart('5', Framing.Kwp),
    Can11Fast('6', Framing.Can11), Can29Fast('7', Framing.Can29),
    Can11Slow('8', Framing.Can11), Can29Slow('9', Framing.Can29);

    companion object {
        fun of(code: Char): Protocol? = entries.find { it.code == code }
    }
}

// One complete message from one ECU, without its framing. The ECU is named by the address it replied from.
// Not a data class, because printing one must never reveal a VIN.
class EcuMessage(val ecu: String, bytes: List<Int>) {
    // A copy, so a decoder that keeps working on its list cannot change a finished message.
    val bytes: List<Int> = java.util.Collections.unmodifiableList(ArrayList(bytes))
}

// Everything that arrived. "unreadable" holds each line that is not part of a complete message, including
// adapter text such as NO DATA, which ElmReply.error explains.
class BusReply(val messages: List<EcuMessage>, val unreadable: List<String>)

// No protocol has a line longer than 260 bytes. The limit also stops a huge line from crashing the search.
private val byteText = Regex("(?: *[0-9A-Fa-f]{2}){1,260}")

// Null unless the text holds only whole bytes. A space inside a byte means that a digit was lost.
internal fun String.wholeBytes(): List<Int>? =
    if (byteText.matches(this)) replace(" ", "").chunked(2).map { it.toInt(16) } else null

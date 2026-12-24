package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.Module

// Framing and addressing for each protocol. Nothing here knows any particular car.
internal val canProtocols = setOf("6","7","8","9")
private val kwpProtocols = setOf("4","5")

private fun String.hexLines() = lines().map { it.filterNot(Char::isWhitespace).uppercase() }.filter { it.isNotEmpty() }

// ISO 9141 and KWP lines with headers on. The scanner adds the checksum, so a damaged
// or cut line never passes. J1850 uses another checksum and is not read here.
internal fun serialMessages(protocol: String, raw: String): List<Pair<String,String>>? {
    if (protocol != "3" && protocol !in kwpProtocols) return null
    return raw.removeSuffix(">").hexLines().map { line ->
        if (line.length % 2 != 0 || line.length < 10 || line.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
        val bytes = line.chunked(2).map { it.toInt(16) }
        if (bytes.dropLast(1).sum() and 255 != bytes.last()) return null
        if (protocol == "3") return@map line.substring(4,6) to line.substring(6,line.length-2)
        if (bytes[1] != 0xF1) return null
        val short = bytes[0] and 63
        val start = if (short == 0) 4 else 3
        val size = if (short == 0) bytes[3] else short
        if (size == 0 || bytes.size != start + size + 1) return null
        line.substring(4,6) to line.substring(start*2,line.length-2)
    }.ifEmpty { null }
}

// Long answers to vehicle information arrive as numbered messages of four bytes each.
internal fun joinNumbered(bodies: List<String>, prefix: String): String? {
    val parts = bodies.map { if (it.startsWith(prefix) && it.length == prefix.length + 10) it.drop(prefix.length) else return null }
    if (parts.isEmpty() || parts.withIndex().any { (i,p) -> p.take(2).toInt(16) != i + 1 }) return null
    return parts.joinToString("") { it.drop(2) }
}

// One complete message from one ECU. An ECU may first ask for more time and then answer.
internal fun ecuMessage(protocol: String, raw: String, target: String): Pair<String,String>? {
    val text = raw.removeSuffix(">")
    if (protocol !in canProtocols) return serialMessages(protocol,text)?.let { all ->
        (all.filterNot { waiting(it.second) }.ifEmpty { all.takeLast(1) }).singleOrNull()
    }
    val lines = text.hexLines()
    val answer = lines.dropWhile { it.startsWith(target) && singleFrameBody(it.drop(target.length))?.let(::waiting) == true }
    return canMessage((answer.ifEmpty { lines.takeLast(1) }).joinToString("\n"),target)
}
private fun waiting(body: String) = body.length == 6 && body.startsWith("7F") && body.endsWith("78")

// The software label an ECU reports, or null when it is missing or has another layout.
internal fun calibrationOf(protocol: String, raw: String, ecu: String): String? {
    val data = if (protocol in canProtocols)
        labMessage(raw.removeSuffix(">"))?.takeIf { it.first == ecu && it.second.startsWith("490401") }?.second?.drop(6)
    else serialMessages(protocol,raw)?.takeIf { all -> all.size <= 4 && all.all { it.first == ecu } }
        ?.let { all -> joinNumbered(all.map { it.second },"4904") }
    return data?.chunked(2)?.map { it.toInt(16).toChar() }?.joinToString("")
        ?.trim { it == ' ' || it == '\u0000' }?.takeIf { it.isNotEmpty() && it.all { c -> c in ' '..'~' } }
}

// What a positive answer repeats before its data.
internal fun echoOf(read: String): String {
    val service = hex(read.take(2).toInt(16) + 64)
    return service + when (read.take(2)) {
        "17","18" -> ""
        "19" -> read.substring(2,4)
        else -> read.drop(2)
    }
}

// Scanner commands that reach one module. Every value comes from an address already checked
// by the vehicle file parser. The scanner lease puts all of them back when the test ends.
internal class Addressing(private val protocol: String, val home: Module?) {
    // The header used after discovery. Older and unknown protocols keep whatever is set.
    val broadcast get() = broadcastHeader(protocol)

    fun problem(m: Module): String? = when {
        broadcast == null -> "this app cannot address one module on this protocol yet"
        m.extended != null -> "this app cannot use extended addresses yet"
        protocol in kwpProtocols && m != home -> "this app can reach only the main ECU on this protocol"
        else -> null
    }

    private fun flow(m: Module) = protocol in canProtocols && (m.flowControl || m.reply != partner(m.send))
    private fun partner(send: String) = if (send.length == 8) "18DAF1" + send.substring(4,6)
        else (send.toInt(16) + 8).toString(16).uppercase()

    fun enter(m: Module): List<String> = buildList {
        add(when {
            protocol in kwpProtocols -> "ATSH82${m.send}F1"
            m.send.length == 8 -> "ATSH" + m.send.drop(2)
            else -> "ATSH" + m.send
        })
        if (m != home) add("ATCRA" + m.reply)
        if (flow(m)) addAll(listOf("ATFCSH" + m.send,"ATFCSD300000","ATFCSM1"))
    }
    fun leave(m: Module): List<String> = buildList {
        if (flow(m)) add("ATFCSM0")
        if (m != home) add("ATAR")
    }
}

internal fun broadcastHeader(protocol: String) = when (protocol) {
    "6","8" -> "ATSH7DF"
    "7","9" -> "ATSHDB33F1"
    "4","5" -> "ATSHC233F1"
    else -> null
}

package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.*
import java.io.Writer

// The checked answer to one manufacturer read. Only a complete reply from the right module,
// repeating the request and with the expected length, counts as answered.
internal class BlockReply(val kind: Reply, val source: String?, val detail: String,
                          val payload: String? = null, val values: List<FieldValue> = emptyList()) {
    val answered get() = kind == Reply.VALID || kind == Reply.STATIC || kind == Reply.UNKNOWN
    // The address and length are right, even if the block holds nothing.
    val fits get() = answered || kind == Reply.FILLER
    val text get() = if (kind in refusals) "refused by the ECU ($detail)" else detail
    val outcome get() = kind.name + if (kind in refusals) " $detail" else ""
}
private val refusals = setOf(Reply.UNSUPPORTED,Reply.TEMPORARY,Reply.NEGATIVE)

internal fun adapterError(raw: String): Reply? = raw.removeSuffix(">").trim().uppercase().let {
    when {
        it.isEmpty() || it == "NO DATA" -> Reply.NO_DATA
        it == "BUS BUSY" || it == "BUSY" -> Reply.BUSY
        it in setOf("?","STOPPED","UNABLE TO CONNECT","BUFFER FULL") || "ERROR" in it -> Reply.UNAVAILABLE
        else -> null
    }
}

internal fun VehicleFile.reply(protocol: String, request: ReadRequest, raw: String, previous: String?): BlockReply {
    val module = module(request.module)
    adapterError(raw)?.let { return BlockReply(it,null,raw.removeSuffix(">").trim().uppercase().ifEmpty { "NO DATA" }) }
    val (source,body) = ecuMessage(protocol,raw,module.reply)
        ?: return BlockReply(Reply.MALFORMED,null,"Incomplete or mixed reply")
    if (source != module.reply) return BlockReply(Reply.WRONG_RESPONDER,source,"Answered by $source instead of ${module.reply}")
    if (body.length == 6 && body.startsWith("7F" + request.read.take(2))) {
        val kind = when (body.takeLast(2)) {
            "11","12","31" -> Reply.UNSUPPORTED
            "21","22","78" -> Reply.TEMPORARY
            else -> Reply.NEGATIVE
        }
        return BlockReply(kind,source,request.read.take(2) + " " + body.takeLast(2))
    }
    val echo = echoOf(request.read)
    if (!body.startsWith(echo)) return BlockReply(Reply.MALFORMED,source,"Answer to another request")
    val payload = body.drop(echo.length)
    val decoded = decode(request,payload.chunked(2).map { it.toInt(16) }.toIntArray())
    val size = payload.length / 2
    return when (decoded.state) {
        ReplyState.WrongLength -> BlockReply(if (size < request.length!!) Reply.TRUNCATED else Reply.MALFORMED,source,
            "$size bytes instead of ${request.length}")
        ReplyState.Blank -> BlockReply(Reply.FILLER,source,"Blank block",payload)
        ReplyState.Good -> BlockReply(when {
            size == 0 -> Reply.UNKNOWN
            previous == payload -> Reply.STATIC
            request.length == null -> Reply.UNKNOWN
            else -> Reply.VALID
        },source,"",payload,decoded.values)
    }
}

internal val ValueState.quality get() = when (this) {
    ValueState.Good -> "experimental"
    ValueState.Missing -> "missing"
    ValueState.OutOfRange -> "out-of-range"
    ValueState.UnknownCode -> "unknown-code"
    ValueState.NotApplicable -> "not-applicable"
}
internal val FieldValue.shown get() = number?.let(::number) ?: text

// Every value stays experimental, whatever confidence the file claims.
internal fun BlockReply.readings(request: ReadRequest): List<Reading> {
    val from = source ?: "Unknown"
    if (payload == null || kind == Reply.FILLER) return listOf(Reading(request.name,from,"","",when (kind) {
        in refusals -> "Negative response $detail"
        else -> detail
    }))
    val rows = values.filter { it.state != ValueState.NotApplicable }.map { v ->
        val raw = v.state == ValueState.Good && v.field.confidence == "E"
        Reading(v.label,from,v.shown,v.field.unit,if (raw) "unscaled" else v.state.quality)
    }
    return rows.ifEmpty { standardRecords(request.read,payload,from) ?: listOf(Reading(request.name,from,payload,"hex","unscaled")) }
}

// Readable tables beside the main recording. Private replies are never written here.
internal class BlockLog(private val bytes: Writer, private val pairs: Writer) {
    init {
        bytes.write("response_utc,response_elapsed_ms,stage,command,source,bytes,payload_hex\n")
        pairs.write("response_utc,block_ms,block,signal,candidate,unit,reference_pid,reference_ms,reference,age_ms,delta,quality\n")
    }
    fun block(tx: Transaction, stage: String, reply: BlockReply) {
        val data = reply.payload ?: return
        bytes.write("${tx.utc},${tx.endMs},$stage,${tx.command},${reply.source},${data.length/2},$data\n")
        bytes.flush()
    }
    fun pair(tx: Transaction, field: FieldValue, pid: String, at: Long, value: Double, usable: Boolean) {
        val n = field.number ?: return
        pairs.write("${tx.utc},${tx.endMs},${tx.command},\"${field.label.replace("\"","\"\"")}\",${number(n)},${field.field.unit},$pid," +
            "$at,${number(value)},${tx.endMs-at},${if (usable) number(n-value) else ""},${if (usable) "experimental" else "stale"}\n")
        pairs.flush()
    }
}

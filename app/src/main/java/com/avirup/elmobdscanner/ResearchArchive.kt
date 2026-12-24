package com.avirup.elmobdscanner

import com.avirup.elmobdscanner.vehicles.VehicleFile
import com.google.gson.Gson
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

// Construct an allow-listed archive. No source paths, absolute clocks, arbitrary
// marker text, wire transcripts, imported metadata or user-entered strings.
internal fun researchArchive(rides: List<ResearchRide>, pkg: VehicleFile?, sink: OutputStream,
    reviews: List<FieldReview> = emptyList()): String {
    require(rides.isNotEmpty())
    val json=Gson()
    val manifest=mutableListOf<Map<String,Any>>()
    val preview=StringBuilder()
    val seen=mutableSetOf<String>()
    ZipOutputStream(sink.buffered()).use { zip ->
        fun entry(path: String, text: String) {
            zip.putNextEntry(ZipEntry(path))
            zip.write(text.toByteArray())
            zip.closeEntry()
        }
        if (pkg!=null) {
            // Fields of private requests are left out. The numbers still match the replay rows.
            val fields=pkg.fields.withIndex().filter { !pkg.request(it.value.request).private }.map { (i,f) ->
                val state=reviews.find { it.key==pkg.key(f) }
                mapOf("field" to "F"+(i+1),"version" to f.version,"request" to pkg.request(f.request).read,
                    "length" to pkg.request(f.request).length,"bit" to f.bit,"width" to f.width,"signed" to f.signed,
                    "order" to if (f.little) "LE" else "BE","factor" to f.factor,"divisor" to f.divisor,"offset" to f.offset,
                    "unit" to f.unit.takeIf { unit -> measurements.values.any { it.unit==unit } || unit in setOf("code","counts","bit","raw") },
                    "min" to f.min,"max" to f.max,"count" to f.count,"stepBits" to f.stepBits,
                    "confidence" to f.confidence,"reference" to f.reference,"codes" to f.names.keys,
                    "missingValues" to f.missing,"decision" to state?.decision?.name,"missing" to state?.missing)
            }
            entry("definitions.json",json.toJson(mapOf("version" to pkg.version,"fields" to fields)))
        }
        for ((i,ride) in rides.withIndex()) {
            val id="ride-"+(i+1)
            zip.putNextEntry(ZipEntry("$id/samples.csv"))
            val writer=zip.bufferedWriter()
            val report=ride.replay(pkg,writer)
            writer.flush()
            zip.closeEntry()
            val duplicate=!seen.add(report.fingerprint)
            val evidence=pkg?.fields.orEmpty().mapIndexed { index,field ->
                val obs=reviews.find { it.key==pkg!!.key(field) }?.observations?.find { it.session==ride.name }
                mapOf("field" to "F"+(index+1),"result" to report.fields[pkg!!.key(field)],
                    "validationRide" to obs?.held,"eligible" to obs?.eligible)
            }
            entry("$id/evidence.json",json.toJson(evidence))
            entry("$id/polling.txt",report.polling)
            val versions=ride.versions.split(';').mapNotNull {
                val key=it.substringBefore('=')
                val version=key.substringAfter('@',"").toIntOrNull() ?: return@mapNotNull null
                val type=when(key.substringBefore('@')) {
                    "obd" -> "standard"
                    else -> "other"
                }
                "$type@$version"
            }
            manifest.add(mapOf("ride" to id,
                "recordedFileVersion" to ride.vehicleFile?.takeIf { it.substringBefore('@')==pkg?.id }?.substringAfter('@').orEmpty(),
                "originalVersions" to versions,"replayedVersion" to (pkg?.version ?: 0),
                "duplicate" to duplicate,"complete" to ride.complete,"missingReplies" to report.missing,
                "payloads" to report.exported,"omittedPayloads" to report.blocks-report.exported,"markers" to report.events,"verifiedVehicle" to (ride.vehicle!=null),
                "missingRaw" to (report.blocks==0),"missingMarkers" to (report.events==0)))
            preview.appendLine("$id · " + report.exported+" payloads exported · "+(report.blocks-report.exported)+" omitted · "+report.missing+
                " missing · "+report.events+" markers"+if (duplicate) " · duplicate" else "")
            if (pkg!=null) for ((key,value) in report.fields) preview.appendLine("$key · "+value.describe())
        }
        entry("manifest.json",json.toJson(mapOf("schema" to 2,"sessions" to manifest,
            "time" to "milliseconds from recording start","payloadPolicy" to "Blocks described by the selected vehicle file only, without private reads",
            "polling" to "Reconstructed from standard PID samples and recorded group tags. Missing wire requests may be absent.")))
    }
    return preview.toString()
}

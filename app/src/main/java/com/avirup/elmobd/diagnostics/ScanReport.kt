package com.avirup.elmobd.diagnostics

import com.avirup.elmobd.core.FaultKind
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.ScanComparison

// The text that leaves the app. The VIN, the adapter's address and places are not in a scan at all. The car's name is
// left out here, because the driver may have written anything into it.
internal fun report(scan: DiagnosticScan, before: DiagnosticScan?, driven: Driven?): String = buildString {
    appendLine("Diagnostic scan · ${dayAndTime(scan.at, now = 0)}")
    appendLine(headline(scan))
    caution(scan)?.let { appendLine(it) }

    appendLine("\nCodes")
    for (code in scan.codes) appendLine("${code.code} · ${kinds(code)} · ${describe(code.code)} · ECU ${code.ecu}")
    if (scan.codes.isEmpty()) appendLine("None was read")
    for (kind in FaultKind.entries) listNote(scan, kind)?.let { appendLine(it) }

    appendLine("\nChecks")
    appendLine("Warning light: ${light(scan)}")
    appendLine("Emission checks: ${checks(scan)}")
    for (ecu in scan.ecus) for (check in checks(ecu).orEmpty()) appendLine("${check.name} · ${if (check.complete) "Ready" else "Not ready"} · ECU ${ecu.ecu}")

    if (before != null) {
        appendLine("\nSince ${since(before, driven)}")
        for (line in changes(ScanComparison(before, scan))) appendLine(line)
        appendLine(NOT_REPAIRED)
    }
    for (ecu in scan.ecus) {
        appendLine("\n${ecuName(ecu)}")
        if (ecu.calibrations.isNotEmpty()) appendLine("Software: ${ecu.calibrations.joinToString()}")
        if (ecu.verification.isNotEmpty()) appendLine("Software check value: ${ecu.verification.joinToString()}")
        ecu.freezeCode?.let { appendLine("Freeze frame of $it") }
        for ((name, value) in freezeRows(ecu)) appendLine("  $name: $value")
        for (result in results(ecu)) appendLine("${result.name}, test ${"%02X".format(result.test)}: ${resultText(result)}")
    }
}

internal const val NOT_REPAIRED = "\"No longer reported\" does not mean repaired. The car may need more driving to find it again."

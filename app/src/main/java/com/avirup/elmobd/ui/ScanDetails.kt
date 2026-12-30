package com.avirup.elmobd.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.avirup.elmobd.diagnostics.*
import com.avirup.elmobd.engine.DiagnosticScan
import com.avirup.elmobd.engine.EcuScan
import com.avirup.elmobd.engine.FoundCode
import com.avirup.elmobd.ui.design.Layout

@Composable
internal fun ScanPart(scan: DiagnosticScan, part: String, back: () -> Unit, share: () -> Unit, delete: () -> Unit) {
    val code = scan.codes.find { it.part == part }
    val title = when (part) {
        CHECKS -> "Emission checks"
        MORE -> "More details"
        else -> code?.code ?: "Fault code"
    }
    val actions = part == MORE && scan.end != null
    CardPage(title, back, "${scan.name} · ${dayAndTime(scan.at)}", action = {
        if (actions) TextButton(share) { Text("Share") }
    }) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = Layout.inset)) {
            when (part) {
                CHECKS -> {
                    item {
                        GlowCard {
                            Text(checks(scan), style = MaterialTheme.typography.titleLarge)
                            Note("The car runs these checks as you drive. Not ready means a check has not finished since the codes were cleared or the battery was disconnected.")
                        }
                    }
                    items(scan.ecus) { ecu ->
                        CardTitle(ecuName(ecu))
                        GlowCard {
                            val list = checks(ecu)
                            when {
                                list == null -> Note(if (scan.end == null) "Pending" else "No usable reply.")
                                list.isEmpty() -> Note("No supported checks.")
                                else -> list.forEach { InfoRow(it.name, if (it.complete) "Ready" else "Not ready") }
                            }
                        }
                    }
                }
                MORE -> {
                    item {
                        GlowCard {
                            Text(testSummary(scan), style = MaterialTheme.typography.titleLarge)
                            Note("The shared report omits the car name, VIN and Bluetooth address.")
                        }
                    }
                    items(scan.ecus.sortedByDescending { ecu -> results(ecu).any { it.passed == false } }) { ecu ->
                        EcuDetails(ecu)
                    }
                    if (actions) item {
                        Action("Delete scan", Modifier.fillMaxWidth().padding(top = Layout.section),
                            secondary = true, onClick = delete)
                    }
                }
                else -> item {
                    if (code == null) Note("This code is not in the scan.")
                    else FaultDetails(code, scan.ecus.first { it.ecu == code.ecu })
                }
            }
        }
    }
}

@Composable
private fun EcuDetails(ecu: EcuScan) {
    CardTitle(ecuName(ecu))
    GlowCard {
        val tests = results(ecu).sortedByDescending { it.passed == false }
        if (tests.isEmpty()) Note("No test results were read.")
        for (test in tests) {
            Text(test.name, style = MaterialTheme.typography.titleMedium)
            Note("Monitor %02X · Test %02X".format(test.monitor, test.test))
            Text(resultText(test), Modifier.padding(bottom = Layout.gap),
                color = if (test.passed == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium)
        }
        InfoRow("Software", ecu.calibrations.joinToString().ifEmpty { "Not known" })
        if (ecu.verification.isNotEmpty()) InfoRow("Software check value", ecu.verification.joinToString())
    }
}

@Composable
private fun FaultDetails(code: FoundCode, ecu: EcuScan) {
    GlowCard {
        Text(describe(code.code), style = MaterialTheme.typography.titleLarge)
        InfoRow("Reported by", ecuName(ecu))
        InfoRow("Status", kinds(code))
    }
    CardTitle("Freeze frame")
    GlowCard {
        val rows = freezeRows(ecu)
        when {
            ecu.freezeCode == null -> Note("No freeze frame was read.")
            ecu.freezeCode != code.code -> Note("This ECU recorded a freeze frame for ${ecu.freezeCode} instead.")
            rows.isEmpty() -> Note("The freeze frame belongs to this code, but its readings could not be read.")
            else -> {
                Note("What this ECU measured when the fault appeared.")
                for ((name, value) in rows) InfoRow(name, value)
            }
        }
    }
}

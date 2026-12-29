package com.avirup.elmobd.core

// What an ECU says about itself in service 09, besides the VIN and the calibration IDs.
object EcuInfo {
    internal const val VERIFICATION_BYTES = 4
    internal const val NAME_BYTES = 20

    // The check value of each calibration, as it is usually written.
    fun verification(bytes: List<Int>): List<String> {
        require(bytes.isNotEmpty() && bytes.size % VERIFICATION_BYTES == 0)
        bytes.requireBytes()
        return bytes.chunked(VERIFICATION_BYTES) { value -> value.joinToString("") { "%02X".format(it) } }
    }

    // Such as "ECM-EngineControl". Zeros fill up both halves. Null when it is not readable text.
    fun name(bytes: List<Int>): String? = bytes.filter { it != 0 }
        .takeIf { all -> all.isNotEmpty() && all.all { it in 0x20..0x7E } }
        ?.joinToString("") { it.toChar().toString() }?.trim()?.ifEmpty { null }
}

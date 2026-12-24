package com.avirup.elmobdscanner.vehicles

// The only reads a vehicle file may list. The app owns this list. Everything else makes the
// whole file invalid, including clearing codes, writing, sessions, security and actuators.
private val openReads = listOf(Regex("21[0-9A-F]{2}"), Regex("22[0-9A-F]{4}"), Regex("1A[0-9A-F]{2}"))
private val faultReads = setOf("17FF00", "1800FF00", "1802FF00", "1804FF00", "18E0FF00",
    "1901FF", "1902FF", "1903", "1907FFFF", "1908FFFF", "190B", "190C", "190D", "190E", "1914", "1915")

internal fun readAllowed(read: String) = read in faultReads || openReads.any { it.matches(read) }

// Address rules for each kind of bus. Only physical diagnostic addresses are accepted, so a
// file cannot broadcast or write into the range used by normal traffic between modules.
internal enum class Bus(val title: String, val protocols: Set<String>) {
    Can11("11-bit CAN", setOf("6", "8")) {
        override fun send(a: String) = Regex("7[0-9A-F]{2}").matches(a) && a != "7DF"
        override fun reply(a: String) = send(a)
        override fun ecu(a: String) = Regex("7E[89A-F]").matches(a)
    },
    Can29("29-bit CAN", setOf("7", "9")) {
        override fun send(a: String) = Regex("18DA[0-9A-F]{2}F1").matches(a) && a.substring(4, 6) !in setOf("F1", "FF")
        override fun reply(a: String) = Regex("18DAF1[0-9A-F]{2}").matches(a) && a.takeLast(2) !in setOf("F1", "FF")
        override fun ecu(a: String) = reply(a)
    },
    Serial("an older protocol", setOf("1", "2", "3", "4", "5")) {
        override fun send(a: String) = Regex("[0-9A-F]{2}").matches(a) && a !in setOf("33", "6A", "F1", "FE", "FF")
        override fun reply(a: String) = send(a)
        override fun ecu(a: String) = send(a)
    };

    abstract fun send(a: String): Boolean
    abstract fun reply(a: String): Boolean
    abstract fun ecu(a: String): Boolean
}

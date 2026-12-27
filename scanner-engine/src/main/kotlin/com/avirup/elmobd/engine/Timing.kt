package com.avirup.elmobd.engine

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Fixed waits. How long a reply may take belongs to its command.
internal object Timing {
    // After something unexpected, a late second prompt must arrive before the next command.
    val SETTLE = 500.milliseconds
    // SAE J1979 gives an ECU that asked for more time this long to answer.
    val MORE_TIME = 5.seconds
}

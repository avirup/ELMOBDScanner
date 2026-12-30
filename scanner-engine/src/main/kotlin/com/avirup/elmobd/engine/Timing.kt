package com.avirup.elmobd.engine

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Fixed waits and limits. How long a reply may take belongs to its command.
internal object Timing {
    // After something unexpected, a late second prompt must arrive before the next command.
    val SETTLE = 500.milliseconds
    // SAE J1979 gives an ECU that asked for more time this long to answer.
    val MORE_TIME = 5.seconds
    // Discovery gives up after this long. What is still missing stays unknown.
    val DISCOVERY = 10.seconds
    // A value is never called old sooner than this.
    val STALE = 3.seconds
    // A trip's value waits this long for its first turn, or longer if it is seldom wanted.
    val FIRST = 20.seconds
    // How often values are checked for age.
    val AGING = 500.milliseconds
    // How often a reading is tried that keeps failing.
    val SELDOM = 10.seconds
    // Includes waiting until the phone has freed the previous connection.
    val CONNECT = 15.seconds
    // Keep the socket reserved if Android fails to finish closing it.
    val RELEASE = 5.seconds
    // Gives the adapter time to notice that the previous connection ended.
    val RECONNECT = 1.seconds
    // During a trip, once the quick tries have failed.
    val RETRY = 15.seconds
    // An adapter sleeps two seconds after its warning. Connecting earlier would reach it just before.
    val ASLEEP = 3.seconds
    // A connection that worked this long starts with a clean slate.
    val HELD = 1.minutes
}

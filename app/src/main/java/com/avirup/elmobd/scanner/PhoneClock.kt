package com.avirup.elmobd.scanner

import android.os.SystemClock
import kotlin.time.AbstractLongTimeSource
import kotlin.time.DurationUnit

// Keeps counting while the phone sleeps, unlike the default clock.
object PhoneClock : AbstractLongTimeSource(DurationUnit.NANOSECONDS) {
    override fun read() = SystemClock.elapsedRealtimeNanos()
}

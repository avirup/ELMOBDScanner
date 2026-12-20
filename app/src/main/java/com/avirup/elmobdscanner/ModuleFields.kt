// Adapted OBDb Hyundai-i10 cb7ebfa · CC BY-SA 4.0
// https://github.com/OBDb/Hyundai-i10 · https://creativecommons.org/licenses/by-sa/4.0/
// Selected and renamed fields. Offsets start after the echoed identifier.
package com.avirup.elmobdscanner

internal val moduleFields = mapOf(
    "7B3.220100" to listOf(Field("Climate vehicle speed", 232, 8, "km/h")),
    "7B3.220101" to listOf(
        Field("Passenger vent", 64, 8, "°C", divisor = 2.0, offset = -40.0),
        Field("Passenger footwell", 72, 8, "°C", divisor = 2.0, offset = -40.0)
    ),
    "7B3.220102" to listOf(Field("Climate coolant", 32, 8, "°C", divisor = 2.0, offset = -40.0)),
    "770.22BC03" to listOf(
        Field("Trunk open", 32, 1, "bit"),
        Field("Front left door open", 34, 1, "bit"),
        Field("Front right door open", 35, 1, "bit"),
        Field("Handbrake engaged", 36, 1, "bit"),
        Field("Rear right door open", 37, 1, "bit"),
        Field("Rear left door open", 39, 1, "bit"),
        Field("Passenger seatbelt latched", 45, 1, "bit"),
        Field("Driver seatbelt latched", 46, 1, "bit"),
        Field("Hood latched", 47, 1, "bit"),
        Field("Defogging", 62, 1, "bit"),
    ),
    "770.22BC04" to listOf(
        Field("Reverse gear selected", 35, 1, "bit"),
        Field("Front left door locked", 36, 1, "raw"),
        Field("Front right door locked", 37, 1, "raw"),
        Field("Rear middle seatbelt latched", 52, 1, "bit"),
        Field("Rear left seatbelt latched", 53, 1, "bit"),
        Field("Rear right seatbelt latched", 54, 1, "bit"),
    ),
    "770.22BC05" to listOf(
        Field("Hazard switch", 32, 8, "raw"),
        Field("Headlight switch", 48, 8, "raw"),
    ),
    "770.22BC06" to listOf(
        Field("Brake light", 32, 8, "raw"),
    ),
    "770.22BC07" to listOf(
        Field("Defog light", 47, 1, "bit"),
    ),
    "770.22BC08" to listOf(
        Field("Right turn signal on", 37, 1, "bit"),
        Field("Left turn signal on", 38, 1, "bit"),
    ),
    "770.22BC09" to listOf(
        Field("Headlight high beam", 55, 1, "bit"),
        Field("Headlight low beam", 63, 1, "bit"),
    ),
    "770.22BC10" to listOf(
        Field("Exterior lights state code", 32, 4, "raw"),
    ),
    "7A0.22B008" to listOf(
        Field("Brake switch", 51, 1, "bit"),
    ),
    "7C6.22B002" to listOf(
        Field("Fuel level, volume", 32, 8, "L", divisor = 2.0, missingHigh = 255.0),
        Field("Cluster voltage", 40, 8, "V", divisor = 12.8),
        Field("Odometer, metric", 48, 24, "km", missingLow = 0.0),
        Field("Odometer, imperial", 72, 24, "mi", missingLow = 0.0),
    ),
    "7D1.2101" to listOf(
        Field("Front left wheel speed", 88, 8, "km/h"),
        Field("Front right wheel speed", 96, 8, "km/h"),
        Field("Rear left wheel speed", 104, 8, "km/h"),
        Field("Rear right wheel speed", 112, 8, "km/h"),
    ),
    "7D1.220104" to listOf(
        Field("Vehicle speed, average", 48, 8, "km/h"),
        Field("Front left wheel speed", 88, 8, "km/h"),
        Field("Front right wheel speed", 96, 8, "km/h"),
        Field("Rear right wheel speed", 104, 8, "km/h"),
        Field("Rear left wheel speed", 112, 8, "km/h"),
        Field("Vehicle traction control switch, raw", 150, 1, "bit"),
        Field("Steering wheel angle", 200, 16, "°", divisor = 10.0, signed = true),
        Field("Brake pressure", 256, 16, "%", divisor = 86.7, signed = true),
    ),
    "7D1.224000" to listOf(
        Field("Front left wheel speed", 48, 8, "km/h"),
        Field("Front right wheel speed", 56, 8, "km/h"),
        Field("Rear left wheel speed", 64, 8, "km/h"),
        Field("Rear right wheel speed", 72, 8, "km/h"),
    ),
    "7D1.22C101" to listOf(
        Field("Front left wheel speed", 88, 8, "km/h"),
        Field("Front right wheel speed", 96, 8, "km/h"),
        Field("Rear left wheel speed", 104, 8, "km/h"),
        Field("Rear right wheel speed", 112, 8, "km/h"),
    ),
    "7D4.2101" to listOf(
        Field("Steering angle", 24, 16, "°", factor = 10.0, divisor = 100.0, signed = true),
    ),
    "7D4.220101" to listOf(
        Field("Motor-driven power steering current", 88, 8, "A", signed = true),
    ),
    "7E0.21B3" to listOf(
        Field("Vehicle total distance", 248, 40, "km"),
    ),
)

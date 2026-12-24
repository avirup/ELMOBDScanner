package com.avirup.elmobdscanner.vehicles

// Names that mean the same on every vehicle, each with its one unit. These follow the app's
// measurement catalogue. Add a name here when a new kind of vehicle needs it.
val sharedNames: Map<String, String> = mapOf(
    "driver.pedalD" to "%", "electrical.ecuVoltage" to "V", "emissions.purge" to "%",
    "engine.coolant" to "°C", "engine.load" to "%", "engine.oilTemperature" to "°C",
    "engine.rpm" to "rpm", "engine.runtime" to "s", "environment.barometer" to "kPa",
    "fuel.level" to "%", "fuel.pressure" to "kPa", "fuel.rate" to "L/h", "ignition.advance" to "°",
    "intake.maf" to "g/s", "intake.map" to "kPa", "intake.temperature" to "°C", "intake.throttle" to "%",
    "vehicle.speed" to "km/h",
    // Not measured by standard OBD readings.
    "vehicle.odometer" to "km", "battery.charge" to "%", "battery.voltage" to "V", "battery.current" to "A",
    "battery.temperature" to "°C", "motor.rpm" to "rpm", "motor.temperature" to "°C"
)

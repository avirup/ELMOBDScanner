package com.avirup.elmobdscanner

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.*
import android.location.*
import android.os.*
import java.io.Closeable
import java.io.File
import java.io.Writer

// Sensor timestamps and Location.elapsedRealtimeNanos share Android's boot clock with OBD.
internal class PhoneRecorder(
    private val context: Context,
    private val folder: File,
    private val prefix: String,
    private val clock: CaptureClock,
    private val report: (String) -> Unit
) : SensorEventListener, LocationListener, Closeable {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val locations = context.getSystemService(LocationManager::class.java)
    private val worker = HandlerThread("Phone-sensors").apply { start() }
    private val handler = Handler(worker.looper)
    private val startNs = SystemClock.elapsedRealtimeNanos()
    private val times = SampleTimes()
    private val streams = mutableMapOf<String, Writer>()
    private val checkpoint = object : Runnable {
        override fun run() = synchronized(this@PhoneRecorder) {
            if (!closed) {
                try {
                    streams.values.forEach { it.flush() }
                    handler.postDelayed(this, 1000)
                } catch (_: java.io.IOException) {
                    storageFailure()
                }
            }
            Unit
        }
    }
    private var gps = "GPS off"
    private val motion = mutableListOf<String>()
    private var closed = false
    @Volatile var failed = false
        private set

    private fun open(name: String, columns: String) {
        val writer = File(folder, "$prefix-$name.csv").bufferedWriter()
        streams[name] = writer
        writer.write("utc,elapsed_ms,$columns\r\n")
        writer.flush()
    }

    @Synchronized
    fun start(useGps: Boolean, accelerometer: Boolean, gyroscope: Boolean, hz: Int) {
        handler.postDelayed(checkpoint,1000)
        sampleNs = 1_000_000_000L / hz.coerceIn(1, 100)
        try {
            for ((type, name, unit) in listOf(
                Triple(Sensor.TYPE_ACCELEROMETER, "accel", "m_s2"),
                Triple(Sensor.TYPE_GYROSCOPE, "gyro", "rad_s")
            )) {
                if (type == Sensor.TYPE_ACCELEROMETER && !accelerometer) continue
                if (type == Sensor.TYPE_GYROSCOPE && !gyroscope) continue
                val sensor = sensors.getDefaultSensor(type) ?: continue
                open(name, "x_$unit,y_$unit,z_$unit,accuracy_status")
                if (sensors.registerListener(this, sensor, (sampleNs / 1000).toInt(), handler)) motion.add(name)
            }
            if (useGps) {
                gps = "GPS unavailable"
                if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                    locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    open("gps", "latitude,longitude,speed_kmh,bearing_deg,altitude_m,accuracy_m,speed_accuracy_m_s,bearing_accuracy_deg,vertical_accuracy_m")
                    locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, worker.looper)
                    gps = "Waiting for GPS"
                }
            }
            publish()
        } catch (_: SecurityException) {
            gps = "GPS permission denied"
            publish()
        } catch (_: Exception) {
            failed = true
            close()
            report("Phone logging unavailable · OBD continues")
        }
    }

    @get:Synchronized
    val available get() = !closed && (motion.isNotEmpty() || gps == "Waiting for GPS" || gps.startsWith("GPS fix"))

    private fun publish() {
        report("$gps · " + motion.joinToString(" + ").ifEmpty { "No motion sensors" })
    }

    @Synchronized
    private fun write(name: String, ns: Long, vararg fields: Any?) {
        if (closed || ns < startNs) return
        try {
            val stream = streams[name] ?: return
            if (!times.accept(name, ns)) return
            val row = fields.joinToString(",") { it?.toString().orEmpty() }
            stream.write("${clock.sensorUtc(ns)},${ns / 1_000_000.0},$row\r\n")
            if (name == "gps") stream.flush()
        } catch (_: java.io.IOException) {
            storageFailure()
        }
    }

    private fun storageFailure() {
        failed = true
        close()
        report("Phone storage error")
    }

    private var sampleNs = 0L
    private val nextSample = mutableMapOf<String, Long>()

    override fun onSensorChanged(event: SensorEvent) {
        val name = if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) "accel" else "gyro"
        if (event.timestamp < startNs) return
        if (sampleNs > 0) {
            val next = nextSample[name] ?: event.timestamp
            if (event.timestamp < next) return
            nextSample[name] = if (event.timestamp - next > sampleNs) event.timestamp + sampleNs else next + sampleNs
        }
        write(name, event.timestamp, event.values[0], event.values[1], event.values[2], event.accuracy)
    }

    @Synchronized
    override fun onLocationChanged(l: Location) {
        if (closed || l.elapsedRealtimeNanos < startNs) return
        gps = "GPS fix" + if (l.hasAccuracy()) " ±${l.accuracy.toInt()} m" else ""
        publish()
        write("gps", l.elapsedRealtimeNanos, l.latitude, l.longitude,
            (l.speed * 3.6).takeIf { l.hasSpeed() }, l.bearing.takeIf { l.hasBearing() },
            l.altitude.takeIf { l.hasAltitude() }, l.accuracy.takeIf { l.hasAccuracy() },
            l.speedAccuracyMetersPerSecond.takeIf { l.hasSpeedAccuracy() },
            l.bearingAccuracyDegrees.takeIf { l.hasBearingAccuracy() },
            l.verticalAccuracyMeters.takeIf { l.hasVerticalAccuracy() })
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    override fun onProviderDisabled(provider: String) { gps = "GPS disabled"; publish() }
    override fun onProviderEnabled(provider: String) { gps = "Waiting for GPS"; publish() }
    @Deprecated("Legacy Android callback")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    // Drain callbacks already on the sensor looper before closing or compressing files.
    fun finish() {
        val drained = java.util.concurrent.CountDownLatch(1)
        if (handler.post { close(); drained.countDown() }) {
            if (!drained.await(2, java.util.concurrent.TimeUnit.SECONDS)) failed = true
        }
        close()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        handler.removeCallbacks(checkpoint)
        runCatching { sensors.unregisterListener(this) }
        runCatching { locations.removeUpdates(this) }
        worker.quitSafely()
        streams.values.forEach { runCatching { it.close() }.onFailure { failed = true } }
    }
}

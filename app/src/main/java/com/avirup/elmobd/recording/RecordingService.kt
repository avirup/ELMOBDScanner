package com.avirup.elmobd.recording

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import com.avirup.elmobd.MainActivity
import com.avirup.elmobd.R
import com.avirup.elmobd.ScannerApp
import com.avirup.elmobd.engine.TripEnd
import com.avirup.elmobd.engine.TripPhase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile

class RecordingService : Service() {
    private val app get() = application as ScannerApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wake: PowerManager.WakeLock? = null
    private var watching = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val trip = app.scanner.trip
        if (intent?.action == STOP) {
            trip.stop()
            if (!watching) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (watching) return START_NOT_STICKY
        try {
            val manager = getSystemService(NotificationManager::class.java)!!
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Trips", NotificationManager.IMPORTANCE_LOW))
            startForeground(ID, notification("Starting recording"))
            if (!trip.state.value.active || !allowed()) {
                trip.stop(TripEnd.Permission)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            wake = getSystemService(PowerManager::class.java)!!
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "elmobd:recording")
            wake!!.acquire()
            watching = true
            trip.begin()
            scope.launch {
                trip.state.map { it.phase }.distinctUntilChanged()
                    .takeWhile { it != TripPhase.Idle }.collect { phase ->
                        val text = when (phase) {
                            TripPhase.Starting -> "Starting recording"
                            TripPhase.Recording -> "Recording trip"
                            TripPhase.Waiting -> "Waiting for car"
                            TripPhase.Confirm -> "Confirm car when parked"
                            else -> "Saving trip"
                        }
                        if (manager.areNotificationsEnabled()) runCatching { manager.notify(ID, notification(text)) }
                    }
                watching = false
                app.connection.tripEnded()
                release()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            scope.launch {
                while (trip.state.value.active) {
                    delay(1000L)
                    if (!allowed()) trip.stop(TripEnd.Permission)
                }
            }
        } catch (_: RuntimeException) {
            trip.stop(TripEnd.Permission)
            release()
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun allowed() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, RecordingService::class.java)
            .setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_activity).setContentTitle("ELM OBD 2").setContentText(text)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }

    private fun release() {
        wake?.let { if (it.isHeld) it.release() }
        wake = null
    }

    override fun onDestroy() {
        scope.cancel()
        if (watching) app.scanner.trip.stop(TripEnd.Interrupted)
        if (watching || !app.scanner.trip.state.value.active) app.connection.tripEnded()
        release()
        super.onDestroy()
    }

    private companion object {
        const val ID = 8
        const val CHANNEL = "trips"
        const val STOP = "com.avirup.elmobd.STOP_RECORDING"
    }
}

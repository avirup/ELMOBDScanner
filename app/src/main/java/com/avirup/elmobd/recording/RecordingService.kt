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
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile

// What keeps the service alive. "words" ends with null.
private class Work(val words: Flow<String?>, val active: () -> Boolean, val begin: () -> Unit, val stop: (TripEnd) -> Unit)

// For a trip or a recording of the Playground. Never both, because they exclude each other.
class RecordingService : Service() {
    private val app get() = application as ScannerApp
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wake: PowerManager.WakeLock? = null
    private var watching = false
    private val trip by lazy {
        val session = app.scanner.trip
        Work(session.state.map { it.phase.label.takeIf { _ -> it.active } }, { session.state.value.active }, session::begin, session::stop)
    }
    private val playground by lazy {
        val session = app.scanner.playground
        Work(session.state.map { "Playground · ${it.phase.label}".takeIf { _ -> it.recording } }, { session.state.value.recording },
            session::begin, session::stop)
    }
    private var work: Work? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            trip.stop(TripEnd.Stopped)
            playground.stop(TripEnd.Stopped)
            if (!watching) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (watching) return START_NOT_STICKY
        val task = if (playground.active()) playground else trip
        work = task
        try {
            val manager = getSystemService(NotificationManager::class.java)!!
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Recordings", NotificationManager.IMPORTANCE_LOW))
            startForeground(ID, notification("Starting recording"))
            if (!task.active() || !allowed()) {
                task.stop(TripEnd.Permission)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            wake = getSystemService(PowerManager::class.java)!!
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "elmobd:recording")
            wake!!.acquire()
            watching = true
            task.begin()
            scope.launch {
                task.words.distinctUntilChanged()
                    .takeWhile { it != null }.collect { words ->
                        if (manager.areNotificationsEnabled()) runCatching { manager.notify(ID, notification(words.orEmpty())) }
                    }
                watching = false
                release()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            scope.launch {
                while (task.active()) {
                    delay(1000L)
                    if (!allowed()) task.stop(TripEnd.Permission)
                }
            }
        } catch (_: RuntimeException) {
            task.stop(TripEnd.Permission)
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
        if (watching) work?.stop(TripEnd.Interrupted)
        // Every way to end a recording comes through here.
        if (watching || !app.scanner.recording) app.connection.recordingEnded()
        release()
        super.onDestroy()
    }

    private companion object {
        const val ID = 8
        const val CHANNEL = "trips"
        const val STOP = "com.avirup.elmobd.STOP_RECORDING"
    }
}

package com.avirup.elmobdscanner

import android.Manifest
import android.app.*
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*

class ScannerApp : Application() {
    val link by lazy { AdapterLink(this) }
}

// The service and any recreated activities share exactly one scanner and writer.
class RecordingService : Service() {
    private val current get() = (application as ScannerApp).link.control
    private val handler = Handler(Looper.getMainLooper())
    private var lock: PowerManager.WakeLock? = null
    private val channel = "live-recording"
    private val id = 19
    private var owner: String? = null
    private var listening = false
    private val radio = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val session = current ?: return
            if (owner != session.token || session.phoneOnly) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> session.radioOff()
            }
        }
    }
    private val notifications get() = getSystemService(NotificationManager::class.java)

    private fun notification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, RecordingService::class.java).setAction("stop")
                .setData(android.net.Uri.parse("recording://stop/$owner")), flags)
        return Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_activity)
            .setContentTitle("Recording trip")
            .setContentText(current?.notification.orEmpty())
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Stop and save", stop).build())
            .build()
    }

    private val refresh = object : Runnable {
        override fun run() {
            if (current?.token != owner) {
                stopSelf()
                return
            }
            runCatching { notifications.notify(id, notification()) }
            handler.postDelayed(this, 5000)
        }
    }

    // Android closes the app if a foreground start ends without a notification.
    // Show it even when the recording has already failed.
    private fun showForeground(intent: Intent) {
        notifications.createNotificationChannel(NotificationChannel(channel, "Live recording",
            NotificationManager.IMPORTANCE_LOW))
        if (Build.VERSION.SDK_INT < 29) {
            startForeground(id, notification())
            return
        }
        val gps = intent.getBooleanExtra("gps", false)
        var type = if (!intent.getBooleanExtra("phoneOnly", false)) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else if (Build.VERSION.SDK_INT >= 34 && !gps) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        if (gps && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        startForeground(id, notification(), type)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = current
        if (intent?.action == "stop") {
            if (session == null) stopSelf(startId)
            else if (intent.data?.lastPathSegment == session.token) session.stopRecording()
            return START_NOT_STICKY
        }
        val token = intent?.getStringExtra("token")
        if (token == null) {
            if (session == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (session?.token != token) {
            // That recording ended before its service started. A newer start keeps the service.
            runCatching { showForeground(intent) }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (owner == session.token && lock != null) return START_NOT_STICKY
        owner = session.token
        try {
            showForeground(intent)
            session.serviceReady()
            if (!listening) {
                registerReceiver(radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
                listening = true
            }
            handler.removeCallbacks(refresh)
            if (lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "ELMOBDScanner:recording").apply { acquire() }
            handler.postDelayed(refresh, 5000)
        } catch (_: RuntimeException) {
            session.serviceFailed()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        if (listening) unregisterReceiver(radio)
        current?.takeIf { owner == it.token && !it.stopping }?.serviceFailed()
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}

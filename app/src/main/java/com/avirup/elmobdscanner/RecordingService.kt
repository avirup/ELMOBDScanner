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
    private val link get() = (application as ScannerApp).link
    private val handler = Handler(Looper.getMainLooper())
    private var lock: PowerManager.WakeLock? = null
    private val channel = "live-recording"
    private val id = 19
    private var owner: String? = null
    private var listening = false
    private val radio = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (owner != link.serviceToken || !link.liveSession || link.phoneOnlySession) return
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> link.radioOff()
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
            .setContentText(if (link.reconnecting) "Scanner interrupted · retrying" else link.captureProgress?.headline(SystemClock.elapsedRealtime()) ?: link.status)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Stop and save", stop).build())
            .build()
    }

    private val refresh = object : Runnable {
        override fun run() {
            if (!link.liveSession) {
                stopSelf()
                return
            }
            runCatching { notifications.notify(id, notification()) }
            handler.postDelayed(this, 5000)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!link.liveSession) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == "stop") {
            if (intent.data?.lastPathSegment == link.serviceToken) link.stopRecording()
            return START_NOT_STICKY
        }
        if (intent?.getStringExtra("token") != link.serviceToken) return START_NOT_STICKY
        if (owner == link.serviceToken && lock != null) return START_NOT_STICKY
        owner = link.serviceToken
        try {
            notifications.createNotificationChannel(NotificationChannel(channel, "Live recording",
                NotificationManager.IMPORTANCE_LOW))
            if (Build.VERSION.SDK_INT >= 29) {
                var type = if (!link.phoneOnlySession) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    else if (Build.VERSION.SDK_INT >= 34 && !link.gpsEnabled)
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
                if (link.gpsEnabled && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                startForeground(id, notification(), type)
            } else startForeground(id, notification())
            if (!listening) {
                registerReceiver(radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
                listening = true
            }
            handler.removeCallbacks(refresh)
            if (lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "ELMOBDScanner:recording").apply { acquire() }
            handler.postDelayed(refresh, 5000)
        } catch (_: RuntimeException) {
            link.serviceFailed()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        if (listening) unregisterReceiver(radio)
        if (owner == link.serviceToken && link.liveSession && !link.stopping) link.serviceFailed()
        lock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}

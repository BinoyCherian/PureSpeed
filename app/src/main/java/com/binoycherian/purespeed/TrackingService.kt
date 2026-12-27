package com.binoycherian.purespeed

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Keeps the app alive with a visible notification while a trip records with the screen off.
 * [Tracker] does the GPS work; this service is started and stopped by it.
 */
class TrackingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val tracker = Tracker.get(this)
        if (intent?.action == ACTION_PAUSE || !tracker.tracking) {
            if (tracker.tracking) tracker.pauseTracking()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(ID, notification())
            }
        } catch (e: RuntimeException) {
            // For example, location permission was withdrawn a moment ago.
            tracker.logEvent("ERROR starting screen-off recording: " + e.javaClass.simpleName)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away ends recording.
        val tracker = Tracker.get(this)
        tracker.wantsTracking = false
        tracker.suspendTracking()
        stopSelf()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Trip recording", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val pause = PendingIntent.getService(
            this, 1, Intent(this, TrackingService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_recording)
            .setContentTitle("Recording your trip")
            .setContentText("Your route stays on this phone.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Pause", pause).build())
            .build()
    }

    private companion object {
        const val CHANNEL = "trip_recording"
        const val ID = 1
        const val ACTION_PAUSE = "com.binoycherian.purespeed.PAUSE"
    }
}

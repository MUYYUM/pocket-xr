package com.hayeco.flipspaces.hands

import android.app.Notification
import com.hayeco.flipspaces.GlassesAutoOpen
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.hayeco.flipspaces.HandsActivity
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.hands.ProviderStatus

/**
 * Foreground service (type connectedDevice since 1.6.93, camera before) that keeps the glasses camera and hand tracking running
 * while Mike looks at the glasses instead of the phone. Its notification has a Stop button,
 * which since 0.5.0 means "until the glasses are plugged in again" ([HandInputManager.autoStart]).
 */
class HandTrackingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        // 0.4.2: a running foreground service keeps the plug-in watcher alive too.
        GlassesAutoOpen.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // 0.5.0: Stop means "until the next plug-in", not "until Mike presses Start hands".
            HandInputManager.pausedThisPlug = true
            android.util.Log.i("FlipSpacesHands", "Hands stopped from the notification; they start again with the next plug-in")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            // 1.6.93: connected device (the glasses on USB), not camera: see the manifest. Android 14+ asks for
            // CHANGE_NETWORK_STATE (held) or USB access before this type starts.
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {
            // SecurityException without the CAMERA permission; ForegroundServiceStartNotAllowedException from the background.
            GlassesCameraProvider.markFailed(getString(R.string.hands_android_refused, e.message.toString()))
            stopSelf()
            return START_NOT_STICKY
        }
        if (stopRequested) {
            // A stop came between startForegroundService and here: in the foreground once (Android's rule), then end.
            android.util.Log.i("FlipSpacesHands", "hand tracking stopped before it began")
            stopSelf()
            return START_NOT_STICKY
        }
        GlassesCameraProvider.start(this)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        GlassesCameraProvider.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        ensureChannel(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, HandsActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HandTrackingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.hands_notif_title))
            .setContentText(getString(R.string.hands_notif_text))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.hands_notif_stop), stop).build())
            // 1.1.10: quit Pocket XR altogether from here too.
            .addAction(Notification.Action.Builder(null, com.hayeco.flipspaces.core.pointer.IntroPages.EXIT_LABEL, com.hayeco.flipspaces.GlassesReadyService.exitIntent(this)).build())
            .setOngoing(true)
            .build()
    }

    companion object {
        /**
         * XREAL Eye test 5 (MrPopkorn, 1 December 2026: "there is a notification signal on top of the pocket icon but i
         * cant see what it is", in the glasses): the hand tracking notification is a status while hands run, nothing to
         * read, so its channel shows no dot on the app's icon, as the glasses ready one does. Android keeps a channel's
         * badge setting once made, so this is a new channel and the old "hands" one is deleted.
         */
        const val CHANNEL = "hands_status"
        private const val OLD_CHANNEL = "hands"

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            runCatching { manager.deleteNotificationChannel(OLD_CHANNEL) }
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.hands_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
        }
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "com.hayeco.flipspaces.STOP_HANDS"

        /** Call from a visible activity: Android only lets camera services start from the foreground. */
        /**
         * 1.5.5 (Google Play: "restricted foreground service types" from BOOT_COMPLETED): asks for the camera service
         * only while a Pocket XR screen is showing ([com.hayeco.flipspaces.AppExit.showing]), the only time Android
         * allows it, and never from a start that came from a boot. Returns false, and starts nothing, otherwise.
         */
        fun start(context: Context): Boolean {
            if (!com.hayeco.flipspaces.AppExit.showing) {
                android.util.Log.i("FlipSpacesHands", "hand tracking not started: no Pocket XR screen is showing, and Android lets the camera service start only from one")
                return false
            }
            stopRequested = false
            context.startForegroundService(Intent(context, HandTrackingService::class.java))
            return true
        }

        /** The running service, so [stop] needs no Intent to it. */
        @Volatile private var instance: HandTrackingService? = null
        @Volatile private var stopRequested = false

        /**
         * 1.6.2 (Google Play, again on 1.6.0: "restricted foreground service types" from BOOT_COMPLETED, at
         * onStartCommand): stops the running service directly. The Intent to it that stop used to send was the only link
         * from code a boot starts (GlassesReadyService and AppExit) to this camera service.
         */
        @Suppress("UNUSED_PARAMETER")
        fun stop(context: Context) {
            stopRequested = true
            instance?.stopSelf()
        }

        fun isRunning(): Boolean = GlassesCameraProvider.running || GlassesCameraProvider.status.value is ProviderStatus.Running
    }
}

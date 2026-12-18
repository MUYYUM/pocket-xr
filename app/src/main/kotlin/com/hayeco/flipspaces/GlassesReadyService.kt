package com.hayeco.flipspaces

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.AfterUpdate
import com.hayeco.flipspaces.core.GlassesReady
import com.hayeco.flipspaces.core.pointer.IntroPages

/**
 * Keeps Pocket XR awake for the glasses (0.4.4, [GlassesReady]): a connectedDevice foreground
 * service with a quiet, low importance notification. While it runs the process is not cached,
 * so Android delivers the glasses' display added event to [GlassesAutoOpen] even with the
 * pointer service off and nothing of Pocket XR in front, and the plug-in check opens the
 * Space with the shell through Shizuku. Started with the app; not at boot since 1.6.80 ([GlassesReady]); after an
 * update only if it was running when the update came (unreleased, Crr66, [AfterUpdate]).
 */
class GlassesReadyService : Service() {
    override fun onCreate() {
        super.onCreate()
        GlassesAutoOpen.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 1.1.10: the notification's Exit Pocket XR.
        if (intent?.action == ACTION_EXIT) {
            AppExit.exit(this, "the notification")
            stopSelf()
            return START_NOT_STICKY
        }
        // Unreleased (the Beam Pro tester): "Open on the glasses when plugged in" turned off since this start was asked
        // for, or a sticky restart: the service goes, and its notification with it. startForeground first, since a start
        // through startForegroundService that never calls it is a crash.
        if (!com.hayeco.flipspaces.core.OpenOnPlugIn.readyServiceKeeps(openOnPlugIn(this))) {
            runCatching { startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
            stopForeground(STOP_FOREGROUND_REMOVE)
            Log.i(TAG, "glasses ready service stopped: Open on the glasses when plugged in is off")
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            Log.i(TAG, "glasses ready service in the foreground; display events reach the plug-in watcher")
            noteRunning(this, true)
        } catch (e: RuntimeException) {
            // ForegroundServiceStartNotAllowedException, or a SecurityException for a missing permission.
            Log.w(TAG, "glasses ready service not in the foreground: ${e.javaClass.simpleName}: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    /** Exit, the switch off or a refused start: the service is no longer running, so an update starts nothing ([AfterUpdate]). */
    override fun onDestroy() {
        noteRunning(this, false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.home_channel_glasses_ready), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
        // 1.6.72 (Google Play on 1.5.2, 1.6.0 and 1.6.70: "restricted foreground service types" from BOOT_COMPLETED,
        // at HandTrackingService.onStartCommand): this service started at boot (until 1.6.80), and its tap named MainActivity,
        // whose screens can start the camera service. That only ever happens with a Pocket XR screen showing
        // (HandTrackingService.start), but Play traces the link. Tapping now opens Pocket XR the way its home screen icon
        // does, through Android's launch intent (MainActivity, the only launcher screen), which names no screen here.
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
        val open = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(GlassesReady.NOTIFICATION_TEXT)
            .setContentIntent(open)
            // 1.1.10 (a tester: the app "stays active in the notification bar"): a way to quit from here.
            .addAction(Notification.Action.Builder(null, IntroPages.EXIT_LABEL, exitIntent(this)).build())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "FlipSpaces/Mode"
        private const val CHANNEL = "glasses_ready"
        private const val NOTIFICATION_ID = 8
        private const val ACTION_EXIT = "com.hayeco.flipspaces.EXIT"

        /** 1.1.10: Exit Pocket XR, for a notification action ([AppExit]). */
        fun exitIntent(context: Context): PendingIntent = PendingIntent.getService(
            context, 2, Intent(context, GlassesReadyService::class.java).setAction(ACTION_EXIT), PendingIntent.FLAG_IMMUTABLE,
        )

        /** Starts the service; from the background Android may refuse ([GlassesReady.mayBeRefused]), which is logged. */
        private var xrSkipLogged = false

        private fun bootCount(context: Context): Int =
            runCatching { android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT) }
                .getOrDefault(AfterUpdate.UNKNOWN_BOOT_COUNT)

        private fun bootTimeMs(): Long = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()

        private fun notes(context: Context) = context.applicationContext.getSharedPreferences(AfterUpdate.PREFS, Context.MODE_PRIVATE)

        /** Unreleased (Crr66): whether the service runs now, with the boot it runs in, kept on disk for the next update. */
        private fun noteRunning(context: Context, running: Boolean) {
            val edit = notes(context).edit().putBoolean(AfterUpdate.KEY_RUNNING, running)
            if (running) edit.putInt(AfterUpdate.KEY_BOOT_COUNT, bootCount(context)).putLong(AfterUpdate.KEY_BOOT_TIME, bootTimeMs())
            edit.apply()
        }

        /** Whether an update starts the service again: it was running in this boot when Android stopped Pocket XR for it. */
        fun restartsAfterUpdate(context: Context): Boolean {
            val notes = notes(context)
            return AfterUpdate.restarts(
                wasRunning = notes.getBoolean(AfterUpdate.KEY_RUNNING, false),
                notedBootCount = notes.getInt(AfterUpdate.KEY_BOOT_COUNT, AfterUpdate.UNKNOWN_BOOT_COUNT),
                nowBootCount = bootCount(context),
                notedBootTimeMs = notes.getLong(AfterUpdate.KEY_BOOT_TIME, 0L),
                nowBootTimeMs = bootTimeMs(),
            )
        }

        /** "Open on the glasses when plugged in" ([com.hayeco.flipspaces.core.OpenOnPlugIn]), on by default. */
        fun openOnPlugIn(context: Context): Boolean = com.hayeco.flipspaces.spatial.SpaceStore(context).openOnPlugIn

        /**
         * The switch was chosen from the Menu: on starts the service (a Pocket XR screen is in front, so Android allows
         * it); off stops it, which takes its notification away.
         */
        fun openOnPlugInChosen(context: Context, on: Boolean) {
            com.hayeco.flipspaces.spatial.SpaceStore(context).openOnPlugIn = on
            Log.i(TAG, com.hayeco.flipspaces.core.OpenOnPlugIn.chosenLine(on))
            if (on) {
                start(context, GlassesReady.From.PHONE_SCREEN)
            } else {
                runCatching { context.stopService(Intent(context, GlassesReadyService::class.java)) }
                runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
            }
        }

        fun start(context: Context, from: GlassesReady.From) {
            // Unreleased (Mike's Aura puck, 29 Nov 2026): on Android XR the system owns the glasses' display (display 2,
            // "HDMI Screen", XREAL 1 Ultra, 3840x1200), and Pocket XR's plug-in watcher took it for plugged-in glasses.
            // Nothing there is Pocket XR's to open: no watcher, no ready notification.
            if (XrHomeActivity.isAndroidXr(context)) {
                if (!xrSkipLogged) Log.i(TAG, "glasses ready service not started (${from.name}): Android XR owns the glasses here")
                xrSkipLogged = true
                return
            }
            AppExit.cleared(context, from)
            // Unreleased (the Beam Pro tester): with "Open on the glasses when plugged in" off, it never runs.
            val on = openOnPlugIn(context)
            if (!com.hayeco.flipspaces.core.OpenOnPlugIn.readyServiceStarts(on, exited = false, from = from)) {
                Log.i(TAG, com.hayeco.flipspaces.core.OpenOnPlugIn.notStartedLine(from))
                return
            }
            if (!com.hayeco.flipspaces.core.AfterExit.readyServiceStarts(AppExit.exited, from)) {
                Log.i(TAG, "glasses ready service not started (${from.name}): Pocket XR was exited; it starts when Pocket XR is opened again")
                return
            }
            try {
                context.startForegroundService(Intent(context, GlassesReadyService::class.java))
            } catch (e: RuntimeException) {
                val note = if (GlassesReady.mayBeRefused(from)) "; the next phone screen starts it" else ""
                Log.w(TAG, "glasses ready service not started (${from.name}): ${e.javaClass.simpleName}: ${e.message}$note")
            }
        }
    }
}

/**
 * Starts [GlassesReadyService] after Pocket XR is updated (0.4.4). 1.6.80: no longer after boot ([GlassesReady]).
 * Unreleased (Crr66): only if it was running when the update came ([AfterUpdate]).
 */
class GlassesReadyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!GlassesReady.startsOn(intent.action)) return
        if (!GlassesReadyService.restartsAfterUpdate(context)) {
            Log.i("FlipSpaces/Mode", AfterUpdate.NOT_RESTARTED_LINE)
            return
        }
        GlassesReadyService.start(context, GlassesReady.From.UPDATE)
    }
}

package com.hayeco.flipspaces

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.GlassesReady
import com.hayeco.flipspaces.hands.HandTrackingService
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.spatial.SpaceActivity
import com.hayeco.flipspaces.spatial.SpaceSession
import java.lang.ref.WeakReference

/**
 * 1.1.10 (a tester: "I think an exit app button would be nice, as it stays active in the notification bar. I just use the
 * stop app via the settings"): Exit Pocket XR, from the ongoing notification or the trackpad Menu's last row. It closes the
 * Space (whose onDestroy releases its panel displays, the glasses' display control and the panel service), stops hand
 * tracking, head tracking and its Shizuku helper, stops the glasses ready service and its notification, then finishes
 * every Pocket XR screen.
 *
 * After Exit the plug-in watcher opens nothing ([exited]) until Pocket XR is opened again from its icon.
 * 1.6.80: a restart no longer ends it, as the ready service no longer starts at boot ([com.hayeco.flipspaces.core.GlassesReady]).
 * Unreleased (Crr66, Discussion #24): an update no longer ends it either ([com.hayeco.flipspaces.core.AfterUpdate]).
 *
 * Unreleased (Crr66, test 12: after Exit, plugging the glasses in showed black with the pointer ring, not the phone's
 * mirror): Exit also takes the cursor window off the glasses and keeps it off ([com.hayeco.flipspaces.core.AfterExit]),
 * and the Space is not opened by Android's own start of the glasses' home ([GlassesEntryActivity]). [exited] is kept on
 * disk, so a process Android starts again meanwhile (it keeps an accessibility service that is on running) stays quiet.
 */
object AppExit {
    private const val TAG = "FlipSpaces/Mode"

    /** True from Exit until a Pocket XR screen is opened again ([reopened]). */
    @Volatile var exited = false
        private set

    private const val PREFS = "app_exit"
    private const val KEY_EXITED = "exited"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun keep(context: Context, value: Boolean) {
        exited = value
        prefs(context).edit().putBoolean(KEY_EXITED, value).apply()
    }

    /** A Pocket XR screen ends an Exit ([com.hayeco.flipspaces.core.AfterExit.clearedBy]); an update no longer does. */
    fun cleared(context: Context, from: com.hayeco.flipspaces.core.GlassesReady.From) {
        if (!com.hayeco.flipspaces.core.AfterExit.clearedBy(from) || !exited) return
        keep(context, false)
        Log.i(TAG, "Exit Pocket XR ended by ${from.name.lowercase()}: watching for the glasses again")
        com.hayeco.flipspaces.pointer.PointerHub.exitChanged()
    }

    private val activities = mutableListOf<WeakReference<Activity>>()

    /** 1.5.5: Pocket XR screens showing now (started, not stopped), for the camera service ([showing]). */
    private val screens = com.hayeco.flipspaces.core.ScreenCount()

    /** A Pocket XR screen is showing now: the only time Android lets the camera service start. */
    val showing: Boolean get() = screens.showing
    private val main = Handler(Looper.getMainLooper())

    /** Keeps a list of the open Pocket XR screens, so Exit can finish each one. Once, from the Application. */
    fun track(app: Application) {
        exited = prefs(app).getBoolean(KEY_EXITED, false)
        if (exited) Log.i(TAG, "Pocket XR was exited before this process started: nothing goes on the glasses until it is opened again")
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                synchronized(activities) {
                    activities.removeAll { it.get() == null }
                    activities += WeakReference(activity)
                }
            }

            override fun onActivityDestroyed(activity: Activity) {
                synchronized(activities) { activities.removeAll { it.get() == null || it.get() === activity } }
            }

            override fun onActivityStarted(activity: Activity) = screens.onStart()
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = screens.onStop()
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }

    /** A Pocket XR screen was opened by the user after Exit: the watcher and the ready service come back. */
    fun reopened(context: Context) {
        if (!exited) return
        keep(context, false)
        Log.i(TAG, "Pocket XR opened again after Exit: watching for the glasses again")
        com.hayeco.flipspaces.pointer.PointerHub.exitChanged()
        GlassesReadyService.start(context, GlassesReady.From.PHONE_SCREEN)
    }

    /** Quits Pocket XR. Any thread; the work runs on the main thread. */
    fun exit(context: Context, from: String) {
        val app = context.applicationContext
        main.post {
            Log.i(TAG, "Exit Pocket XR ($from): closing the Space, hands, head tracking and the ready service")
            keep(app, true)
            com.hayeco.flipspaces.pointer.PointerHub.exitChanged()
            SpaceActivity.alive()?.let { space ->
                SpaceSession.active = false
                space.finishAndRemoveTask()
            }
            runCatching { com.hayeco.flipspaces.streamout.StreamOutService.stopStream(app) }
            runCatching { HandTrackingService.stop(app) }
            HeadTracker.stopForExit()
            runCatching { app.stopService(Intent(app, GlassesReadyService::class.java)) }
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
            val open = synchronized(activities) { activities.mapNotNull { it.get() }.also { activities.clear() } }
            open.filter { !it.isFinishing }.forEach { runCatching { it.finishAndRemoveTask() } }
        }
    }

    /** Closes only the 3D Spatial Desktop window (and optional wireless stream) without exiting Pocket XR itself. */
    fun closeSpaceOnly(context: Context, from: String, stopStream: Boolean = true) {
        val app = context.applicationContext
        main.post {
            Log.i(TAG, "Close Spatial Desktop ($from, stopStream=$stopStream)")
            SpaceActivity.alive()?.let { space ->
                SpaceSession.active = false
                space.finishAndRemoveTask()
            }
            if (stopStream) {
                runCatching { com.hayeco.flipspaces.streamout.StreamOutService.stopStream(app) }
            }
        }
    }
}

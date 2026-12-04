package com.hayeco.flipspaces.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.hayeco.flipspaces.BuildConfig
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.UpdateAccess
import com.hayeco.flipspaces.core.UpdateAccess.Access

/**
 * 1.6.38 (Mike, 28 Nov 2026: after each update he had to turn Notification access on again and answer Android's "open
 * Pocket XR for these glasses?" again; "please check" the others): at each start of the app, what Pocket XR has been given
 * ([UpdateAccess]) is read and kept. After an update, what was lost is said in the log and put back: Display over other
 * apps through Shizuku; Notification access and the pointer through Shizuku on the GitHub build, and on the Google Play
 * build with one tap on a notification that opens its switch (Play asks users to turn those on themselves).
 *
 * Android's "open Pocket XR for these glasses?" comes at the plug-in, before Pocket XR runs, so it cannot be answered
 * here; whether the update took it is logged, read from `dumpsys usb` through Shizuku.
 */
object AccessKeeper {
    private const val TAG = "FlipSpaces/Access"
    private const val PREFS = "access_keeper"
    private const val KEY_GIVEN = "given"
    private const val KEY_VERSION = "version"
    private const val CHANNEL = "accessibility_prompt" // AccessibilityPrompt's "Setup" channel
    private const val ID_NOTES = 61
    private const val ID_POINTER = 62

    /** Shizuku's binder comes a moment after the process starts: wait this long for it, in steps. */
    private const val SHIZUKU_WAIT_MS = 20_000L
    private const val STEP_MS = 1_000L

    /** Once per process, on a thread of its own: the app's start, or the start after an update (MY_PACKAGE_REPLACED). */
    fun start(context: Context) {
        val app = context.applicationContext
        if (started) return
        started = true
        Thread({ runCatching { check(app) }.onFailure { Log.w(TAG, "access check failed: ${it.javaClass.simpleName}: ${it.message}") } }, "access-keeper").start()
    }

    @Volatile private var started = false

    private fun check(app: Context) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val version = versionKey(app)
        val savedVersion = prefs.getString(KEY_VERSION, null)
        val before = UpdateAccess.decode(prefs.getString(KEY_GIVEN, null))
        // Shizuku tells whether the USB default is kept and puts things back; wait for it a little.
        val shizuku = waitForShizuku(app)
        val now = read(app, shizuku)
        val changed = savedVersion != null && savedVersion != version
        val lost = UpdateAccess.lost(before, now, changed)
        if (changed) Log.i(TAG, UpdateAccess.line(savedVersion.orEmpty(), version, before, now, lost))
        val puttingBack = mutableSetOf<Access>()
        for (a in lost) {
            when (UpdateAccess.way(a, AddonLink.BUILT_IN)) {
                UpdateAccess.Way.SILENT -> if (shizuku && putBack(app, a)) puttingBack += a
                UpdateAccess.Way.ONE_TAP -> if (askOneTap(app, a)) puttingBack += a
                UpdateAccess.Way.LOG_ONLY -> Log.i(TAG, "${a.label}: Android asks for it again at the next plug-in (before Pocket XR runs), so it is not put back")
            }
        }
        // Without Shizuku the USB default cannot be read: what was known is kept, not dropped.
        val unknown = if (shizuku) emptySet() else before.filter { it == Access.USB_DEFAULT }.toSet()
        prefs.edit()
            .putString(KEY_GIVEN, UpdateAccess.encode(UpdateAccess.keep(now + unknown, puttingBack)))
            .putString(KEY_VERSION, version)
            .apply()
        if (!changed) Log.i(TAG, "access at the start: ${now.joinToString { it.label }.ifEmpty { "none given yet" }}${if (shizuku) "" else " (no Shizuku: the USB default not read)"}")
    }

    /** This app's version and, on the GitHub build, the add-on's, which holds the services there. */
    private fun versionKey(app: Context): String {
        val mine = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        if (AddonLink.BUILT_IN) return mine
        val addon = runCatching { app.packageManager.getPackageInfo(AddonLink.PACKAGE, 0).longVersionCode }.getOrNull()
        return if (addon == null) mine else "$mine, add-on $addon"
    }

    private fun waitForShizuku(app: Context): Boolean {
        var waited = 0L
        while (true) {
            val s = ShizukuBridge.status(app)
            if (s == ShizukuStatus.READY) return true
            if (s == ShizukuStatus.NOT_INSTALLED || waited >= SHIZUKU_WAIT_MS) return false
            Thread.sleep(STEP_MS)
            waited += STEP_MS
        }
    }

    private fun read(app: Context, shizuku: Boolean): Set<Access> {
        val out = mutableSetOf<Access>()
        if (NotificationManagerCompat.getEnabledListenerPackages(app).contains(AddonLink.PACKAGE)) out += Access.NOTIFICATION_ACCESS
        val a11y = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        if (a11y.split(':').any { it.equals(AddonLink.POINTER.flattenToString(), true) || it.equals(AddonLink.POINTER.flattenToShortString(), true) }) out += Access.POINTER
        if (Settings.canDrawOverlays(app)) out += Access.OVERLAY
        if (shizuku && usbDefaultKept(app)) out += Access.USB_DEFAULT
        return out
    }

    /** Android's USB defaults name this app for some device ("device_preferences" in `dumpsys usb`). */
    private fun usbDefaultKept(app: Context): Boolean {
        val r = ShizukuBridge.shell(listOf("dumpsys", "usb"), timeoutSeconds = 10)
        if (r.exitCode != 0) return false
        val text = r.output
        var at = text.indexOf("device_preferences")
        while (at >= 0) {
            val end = text.indexOf("USB Event Log", at).let { if (it < 0) text.length else it }
            if (text.substring(at, end).contains("package_name=${app.packageName}")) return true
            at = text.indexOf("device_preferences", end)
        }
        return false
    }

    /** Through Shizuku (the shell user may set these); true when the command ran. */
    private fun putBack(app: Context, a: Access): Boolean {
        val cmd = when (a) {
            Access.OVERLAY -> listOf("appops", "set", app.packageName, "SYSTEM_ALERT_WINDOW", "allow")
            Access.NOTIFICATION_ACCESS -> listOf("cmd", "notification", "allow_listener", AddonLink.NOTES.flattenToString())
            Access.POINTER -> {
                val list = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                val next = (list.split(':').filter { it.isNotBlank() } + AddonLink.POINTER.flattenToString()).distinct().joinToString(":")
                listOf("sh", "-c", "settings put secure enabled_accessibility_services '$next' && settings put secure accessibility_enabled 1")
            }
            Access.USB_DEFAULT -> return false
        }
        val r = ShizukuBridge.shell(cmd)
        Log.i(TAG, "${a.label} put back through Shizuku: exit ${r.exitCode}${r.output.trim().take(160).let { if (it.isEmpty()) "" else ": $it" }}")
        return r.exitCode == 0
    }

    /** A notification whose tap opens the switch (the Play build: the user turns it on). */
    private fun askOneTap(app: Context, a: Access): Boolean {
        val manager = app.getSystemService(NotificationManager::class.java) ?: return false
        val (id, intent, text) = when (a) {
            Access.NOTIFICATION_ACCESS -> Triple(
                ID_NOTES,
                AddonLink.setupIntent(app, AddonLink.SETUP_NOTES) ?: Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                app.getString(R.string.access_lost_notes),
            )
            Access.POINTER -> Triple(ID_POINTER, com.hayeco.flipspaces.pointer.AccessibilityPrompt.settingsIntent(app), app.getString(R.string.access_lost_pointer))
            else -> return false
        }
        // Unreleased (Crr66: notifications at the app's start were missed): the trackpad's pointer card comes back too,
        // even after its Not now, whether or not the notification shows.
        if (a == Access.POINTER) com.hayeco.flipspaces.pointer.PointerSetupNeed.pointerLost(app)
        return runCatching {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.sys_notif_channel_setup), NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(app, id, intent, PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(app.getString(R.string.access_lost_title))
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentText(text)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(null, app.getString(R.string.access_lost_action), open).build())
                .setAutoCancel(true)
                .build()
            manager.notify(id, n)
            Log.i(TAG, "${a.label}: a notification asks to turn it back on (one tap opens its switch)")
            true
        }.getOrElse {
            Log.w(TAG, "${a.label}: the notification was not shown: ${it.javaClass.simpleName}: ${it.message}")
            false
        }
    }
}

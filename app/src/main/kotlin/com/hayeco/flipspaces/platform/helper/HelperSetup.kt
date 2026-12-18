package com.hayeco.flipspaces.platform.helper

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.annotation.StringRes
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.shell.HelperNextStep
import com.hayeco.flipspaces.core.shell.HelperStartFailure
import com.hayeco.flipspaces.core.shell.HelperStartFix
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.shell.HelperTour
import com.hayeco.flipspaces.platform.ShizukuBridge

/**
 * Unreleased (built-in helper, stage 2): the one "Set up helper" / "Start helper" button, from the setup screen, the
 * tour and the one-tap fixes ([HelperFix]). Mike on a Flip 7: setup should take a button, not a trip through Settings
 * menus. So [go] does the next missing step itself ([HelperNextStep] decides): it opens the exact Settings page, and
 * where Pocket XR can watch the setting it carries on by itself when the setting changes. After pairing, or once
 * Wireless debugging is on again after a restart, the helper starts and Pocket XR comes back to the front.
 *
 * Main thread unless said otherwise. Every step is one FlipSpaces/ShellHelper line. Not yet tried on a phone.
 */
object HelperSetup {
    private const val TAG = "FlipSpaces/ShellHelper"

    /** Settings.Global.ADB_WIFI_ENABLED, hidden from apps' SDK: Wireless debugging's switch. */
    const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

    /** On the setup screen's intent: do the next step as soon as it opens (the banners' "Set up helper"). */
    const val EXTRA_GO = "com.hayeco.flipspaces.extra.HELPER_SETUP_GO"

    /** How long a setting is watched while the user is in Settings; then the watch ends quietly. */
    private const val WATCH_MS = 5 * 60_000L

    /** Discovery, connecting and the helper's answer take up to about 35 s ([BuiltInShell]); a little more here. */
    private const val START_WAIT_MS = 45_000L

    private const val KEY = ":settings:fragment_args_key"
    private const val ARGS = ":settings:show_fragment_args"

    private val main = Handler(Looper.getMainLooper())

    private class Watching(val name: String, val app: Context, val observer: ContentObserver, val timeout: Runnable)

    /** The one setting watched now, if any. Main thread only. */
    private var watching: Watching? = null

    /** What the phone says now. */
    fun facts(context: Context): HelperTour.Facts = HelperTour.Facts(
        developerOptions = developerOptions(context),
        wirelessDebugging = globalFlag(context, ADB_WIFI_ENABLED),
        status = BuiltInShell.helperStatus(context),
        notificationsBlocked = notificationsBlocked(context),
    )

    /**
     * Unreleased: whether Developer options are on, from their own setting, USB debugging and Wireless debugging
     * ([HelperNextStep.developerOptions]); after the About phone step was already shown once, a 0 no longer holds setup up.
     */
    fun developerOptions(context: Context): Boolean? {
        val flag = globalFlag(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
        val usb = globalFlag(context, Settings.Global.ADB_ENABLED)
        val wireless = globalFlag(context, ADB_WIFI_ENABLED)
        val on = HelperNextStep.developerOptions(flag, usb, wireless, developerStepShown)
        if (flag != on) Log.i(TAG, "setup: Developer options read $flag, USB debugging $usb, Wireless debugging $wireless, the step shown before $developerStepShown: taken as $on")
        return on
    }

    /** Unreleased: About phone was opened for Developer options once since Pocket XR started. Main thread only. */
    private var developerStepShown = false

    /** A 0/1 global setting, or null when it is missing or this app may not read it (some phones hide Wireless debugging's). */
    fun globalFlag(context: Context, name: String): Boolean? = runCatching {
        Settings.Global.getInt(context.contentResolver, name, -1).takeIf { it >= 0 }?.let { it != 0 }
    }.getOrNull()

    /** The pairing code is typed into a notification, so it has to be allowed to show (Android 13 and up). */
    fun needsNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    /**
     * From an activity's button: asks for the notification permission first when the next step will need it, and
     * returns true then (the activity calls [go] from onRequestPermissionsResult, whatever the answer). False: call [go].
     */
    fun askFirst(activity: Activity, requestCode: Int): Boolean {
        val step = HelperNextStep.next(facts(activity))
        if (!needsNotificationsFor(step) || !needsNotifications(activity)) return false
        Log.i(TAG, "setup: asking for the notification permission first (the pairing code is typed into a notification)")
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), requestCode)
        return true
    }

    /**
     * The pairing notification cannot show: notifications refused or switched off for Pocket XR, or its pairing channel
     * switched off. Then Wireless debugging would open and nothing would ask for the code.
     */
    fun notificationsBlocked(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(NotificationManager::class.java)
        !manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(AdbPairing.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
    }.getOrDefault(false)

    private fun needsNotificationsFor(step: HelperNextStep.Step) =
        step == HelperNextStep.Step.DEVELOPER_OPTIONS || step == HelperNextStep.Step.NOTIFICATIONS || step == HelperNextStep.Step.PAIR

    /** The button: does the next missing step. [from] is for the log. */
    fun go(context: Context, from: String) {
        val app = context.applicationContext
        val facts = facts(app)
        val step = HelperNextStep.next(facts)
        Log.i(TAG, "setup ($from): $step (developer options ${facts.developerOptions}, wireless debugging ${facts.wirelessDebugging}, ${facts.status})")
        // Without the notification the code cannot be typed: the setup screen asks for it first, then carries on.
        if (context !is Activity && needsNotificationsFor(step) && needsNotifications(app)) {
            Log.i(TAG, "setup: notifications are not allowed yet; the setup screen asks first")
            openScreen(app, go = true)
            return
        }
        when (step) {
            HelperNextStep.Step.READY -> stopWatching("the helper runs")
            HelperNextStep.Step.STARTING -> Unit
            HelperNextStep.Step.DEVELOPER_OPTIONS -> {
                developerStepShown = true
                hint(app, step, facts)
                openAboutPhone(app)
                watch(app, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) { go(app, "Developer options turned on") }
            }
            HelperNextStep.Step.NOTIFICATIONS -> {
                stopWatching("notifications first")
                hint(app, step, facts)
                openNotificationSettings(app)
            }
            HelperNextStep.Step.PAIR -> pair(app, facts)
            HelperNextStep.Step.WIRELESS_DEBUGGING -> {
                hint(app, step, facts)
                openWirelessDebugging(app)
                watch(app, ADB_WIFI_ENABLED) { start(app, bringBack = true, from = "Wireless debugging turned on") }
            }
            HelperNextStep.Step.START -> {
                stopWatching("starting")
                start(app, bringBack = false, from = from)
            }
        }
    }

    /**
     * "Pair again" on the setup screen: pairing by hand on a paired phone (Wireless debugging forgot Pocket XR). The
     * notification still has to be able to show, so blocked notifications are sent to their settings first.
     */
    fun pairAgain(context: Context) {
        val app = context.applicationContext
        val facts = facts(app)
        Log.i(TAG, "setup: pair again (${facts.status}, notifications blocked ${facts.notificationsBlocked})")
        if (facts.notificationsBlocked) {
            hint(app, HelperNextStep.Step.NOTIFICATIONS, facts)
            openNotificationSettings(app)
        } else {
            pair(app, facts.copy(status = HelperStatus.NOT_PAIRED))
        }
    }

    private fun pair(app: Context, facts: HelperTour.Facts) {
        stopWatching("pairing next")
        // The listener first, so the code is caught however quickly it is shown.
        AdbPairing.begin(app)
        hint(app, HelperNextStep.Step.PAIR, facts)
        openWirelessDebugging(app)
    }

    /** From [AdbPairing] once the code is accepted: start at once and come back, with no Start tap. */
    internal fun paired(context: Context) {
        main.post { start(context.applicationContext, bringBack = true, from = "paired") }
    }

    /**
     * Starts the helper and waits for it off the main thread. [bringBack]: the user is in Settings, so Pocket XR comes
     * back to the front once it runs. A failure for want of Wireless debugging opens its page and starts again by
     * itself once it is on (once only, [retry]); any other failure opens the setup screen, which shows it in full.
     */
    private fun start(app: Context, bringBack: Boolean, from: String, retry: Boolean = true) {
        if (BuiltInShell.helperStatus(app) == HelperStatus.RUNNING) {
            Log.i(TAG, "setup start ($from): already running")
            if (bringBack) Thread({ bringBack(app) }, "helper-setup").apply { isDaemon = true }.start()
            return
        }
        Log.i(TAG, "setup start ($from)")
        toast(app, R.string.helper_fix_starting)
        BuiltInShell.start(app)
        Thread({
            // start() marks it STARTING at once and refreshes the status when it ends, whichever way.
            val deadline = SystemClock.uptimeMillis() + START_WAIT_MS
            while (BuiltInShell.statusFlow.value == HelperStatus.STARTING && SystemClock.uptimeMillis() < deadline) {
                runCatching { Thread.sleep(250) }
            }
            when (BuiltInShell.helperStatus(app)) {
                HelperStatus.RUNNING -> {
                    Log.i(TAG, "setup start: running")
                    main.post { toast(app, R.string.helper_fix_started) }
                    if (bringBack) bringBack(app)
                }
                HelperStatus.STARTING -> Log.w(TAG, "setup start: still starting after ${START_WAIT_MS / 1000} s; left to finish")
                else -> {
                    val problem = BuiltInShell.problem.value
                    val fix = HelperStartFailure.fixFor(problem)
                    Log.w(TAG, "setup start failed (${problem ?: "no problem given"}): $fix")
                    main.post {
                        if (fix == HelperStartFix.WIRELESS_DEBUGGING) {
                            toast(app, R.string.helper_setup_wireless_off)
                            openWirelessDebugging(app)
                            if (retry) watch(app, ADB_WIFI_ENABLED) { start(app, bringBack = true, from = "Wireless debugging turned on", retry = false) }
                        } else {
                            openScreen(app, go = false)
                        }
                    }
                }
            }
        }, "helper-setup").apply { isDaemon = true }.start()
    }

    /**
     * Pocket XR's setup screen back in front, showing Ready. Off the main thread. Android does not let an app in the
     * background open its own screens, but the shell user may: through the helper (just started) first, then directly
     * (some phones allow it), and the pairing notification still opens it at a tap.
     */
    private fun bringBack(app: Context) {
        val component = "${app.packageName}/${ShellHelperActivity::class.java.name}"
        // NEW_TASK | REORDER_TO_FRONT: the screen already open comes forward instead of a second copy.
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        val r = ShizukuBridge.shell(listOf("am", "start", "-n", component, "-f", "0x" + Integer.toHexString(flags)), 10)
        Log.i(TAG, "setup: back to Pocket XR through the shell: exit ${r.exitCode}: ${r.output.trim().take(300)}")
        if (r.exitCode == 0 && !r.output.contains("Error", ignoreCase = true)) return
        main.post { startOnPhone(app, Intent(app, ShellHelperActivity::class.java).addFlags(flags)) }
    }

    /** Watches global setting [name] until it reads on, then runs [onOn] once. Ends after [WATCH_MS]. */
    private fun watch(app: Context, name: String, onOn: () -> Unit) {
        stopWatching("a new watch")
        lateinit var self: Watching
        val observer = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                if (watching !== self) return
                val on = globalFlag(app, name)
                Log.i(TAG, "setup: $name is now $on")
                if (on == true) {
                    stopWatching("$name on")
                    onOn()
                }
            }
        }
        val timeout = Runnable {
            if (watching === self) {
                Log.i(TAG, "setup: $name did not turn on in ${WATCH_MS / 60_000} minutes")
                stopWatching("timed out")
            }
        }
        self = Watching(name, app, observer, timeout)
        val uri = Settings.Global.getUriFor(name)
        if (runCatching { app.contentResolver.registerContentObserver(uri, false, observer) }
                .onFailure { Log.w(TAG, "setup: cannot watch $name: ${it.javaClass.simpleName}: ${it.message}") }
                .isFailure
        ) return
        watching = self
        main.postDelayed(timeout, WATCH_MS)
        Log.i(TAG, "setup: watching $name for up to ${WATCH_MS / 60_000} minutes")
    }

    /** Ends the watch, if any. Also from the setup screen and the tour when they close. */
    fun stopWatching(why: String) {
        val w = watching ?: return
        watching = null
        main.removeCallbacks(w.timeout)
        runCatching { w.app.contentResolver.unregisterContentObserver(w.observer) }
        Log.i(TAG, "setup: stopped watching ${w.name} ($why)")
    }

    private fun hint(app: Context, step: HelperNextStep.Step, facts: HelperTour.Facts) {
        hintText(HelperNextStep.hint(step, facts))?.let { toast(app, it) }
    }

    /** The words for [hint], shown on the setup screen and toasted as Settings opens. */
    @StringRes
    fun hintText(hint: HelperNextStep.Hint): Int? = when (hint) {
        HelperNextStep.Hint.TAP_BUILD_NUMBER -> R.string.helper_setup_next_developer
        HelperNextStep.Hint.ALLOW_NOTIFICATIONS -> R.string.helper_setup_next_notifications
        HelperNextStep.Hint.TURN_ON_WIRELESS_THEN_PAIR -> R.string.helper_setup_next_pair_wireless_off
        HelperNextStep.Hint.PAIR_WITH_CODE -> R.string.helper_setup_next_pair
        HelperNextStep.Hint.TURN_ON_WIRELESS -> R.string.helper_setup_next_wireless
        HelperNextStep.Hint.NONE -> null
    }

    /** The one button's words, on the tour and the setup screen. */
    @StringRes
    fun buttonText(button: HelperNextStep.Button): Int = when (button) {
        HelperNextStep.Button.SET_UP -> R.string.spatial_fix_get_shizuku_helper
        HelperNextStep.Button.ALLOW_NOTIFICATIONS -> R.string.helper_setup_button_notifications
        HelperNextStep.Button.PAIR -> R.string.helper_setup_button_pair
        HelperNextStep.Button.START -> R.string.spatial_fix_open_shizuku_helper
    }

    /**
     * About phone, where Build number is (on AOSP it is highlighted; Samsung keeps it one page down, under Software
     * information, for which there is no public intent).
     */
    private fun openAboutPhone(app: Context) {
        val intent = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
            .putExtra(KEY, "build_number")
            .putExtra(ARGS, Bundle().apply { putString(KEY, "build_number") })
        if (!startOnPhone(app, intent)) startOnPhone(app, Intent(Settings.ACTION_SETTINGS))
    }

    /**
     * Developer options scrolled to Wireless debugging (the key Settings uses for it, so it is highlighted); phones that
     * ignore the key just open Developer options, and failing that Settings itself.
     */
    fun openWirelessDebugging(context: Context) {
        val app = context.applicationContext
        val key = "toggle_adb_wireless"
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(KEY, key)
            .putExtra(ARGS, Bundle().apply { putString(KEY, key) })
        if (startOnPhone(app, intent)) return
        if (startOnPhone(app, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) return
        startOnPhone(app, Intent(Settings.ACTION_SETTINGS))
    }

    /**
     * Pocket XR's notification settings: the pairing channel's page when only that channel is off, else the app's.
     * Returning to the tour or setup screen reads them again.
     */
    private fun openNotificationSettings(app: Context) {
        val manager = app.getSystemService(NotificationManager::class.java)
        val channelOff = manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(AdbPairing.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        val intent = if (channelOff) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, AdbPairing.CHANNEL)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
        }
        Log.i(TAG, "setup: opening ${if (channelOff) "the pairing channel's" else "Pocket XR's"} notification settings")
        if (!startOnPhone(app, intent)) {
            startOnPhone(app, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", app.packageName, null)))
        }
    }

    /** The setup screen; with [go], it does the next step as soon as it opens. */
    fun openScreen(context: Context, go: Boolean) {
        startOnPhone(context, Intent(context, ShellHelperActivity::class.java).putExtra(EXTRA_GO, go))
    }

    /** On the phone's own screen: the tap may come from the trackpad on the cover screen or from the glasses. */
    private fun startOnPhone(context: Context, intent: Intent): Boolean = try {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle())
        true
    } catch (e: Exception) {
        Log.w(TAG, "could not open ${intent.component?.shortClassName ?: intent.action}: ${e.javaClass.simpleName}: ${e.message}")
        false
    }

    private fun toast(context: Context, @StringRes text: Int) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }
}

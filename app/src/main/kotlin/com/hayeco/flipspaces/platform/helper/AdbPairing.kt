package com.hayeco.flipspaces.platform.helper

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.shell.PairingCode
import io.github.muntashirakon.adb.android.AdbMdns

/**
 * Unreleased (built-in shell helper): pairing Pocket XR with the phone's Wireless debugging, the way Shizuku does it.
 * The user opens Wireless debugging and taps "Pair device with pairing code"; Pocket XR finds the pairing port by mDNS
 * (`_adb-tls-pairing._tcp`) and shows a notification with a reply box, so the 6-digit code can be typed without
 * leaving Settings (Android closes the pairing dialog when the user switches apps). Each step is one log line.
 */
internal object AdbPairing {
    private const val TAG = "FlipSpaces/ShellHelper"
    const val CHANNEL = "shell_helper_pairing"
    private const val NOTIFICATION_ID = 4108
    const val ACTION_REPLY = "com.hayeco.flipspaces.action.SHELL_HELPER_PAIR_REPLY"
    const val KEY_CODE = "pairing_code"
    private const val TIMEOUT_MS = 3 * 60_000L

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var mdns: AdbMdns? = null
    @Volatile private var port = -1
    @Volatile private var pairing = false
    private val timeout = Runnable { appContext?.let { timedOut(it) } }
    @Volatile private var appContext: Context? = null

    /** Starts looking for the pairing port, with a notification that says what to do. Main thread. */
    fun begin(context: Context) {
        val app = context.applicationContext
        appContext = app
        end(app, keepNotification = true)
        BuiltInShell.setProblem(null)
        port = -1
        Log.i(TAG, "pairing: looking for _adb-tls-pairing._tcp")
        notify(app, R.string.shell_helper_notif_searching_title, app.getString(R.string.shell_helper_notif_searching_text), reply = false, ongoing = true)
        val m = AdbMdns(app, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { host, p ->
            Log.i(TAG, "pairing: mDNS ${host?.hostAddress}:$p")
            if (p > 0) {
                port = p
                notify(app, R.string.shell_helper_notif_found_title, app.getString(R.string.shell_helper_notif_found_text), reply = true, ongoing = true)
            }
        }
        mdns = m
        m.start()
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, TIMEOUT_MS)
    }

    /** The code typed into the notification. [done] runs when the reply is handled. */
    fun reply(context: Context, input: CharSequence?, done: () -> Unit) {
        val app = context.applicationContext
        val code = PairingCode.parse(input?.toString())
        if (code == null) {
            Log.i(TAG, "pairing: the reply was not a 6-digit code (${input?.length ?: 0} characters)")
            notify(app, R.string.shell_helper_notif_found_title, app.getString(R.string.shell_helper_notif_bad_code), reply = true, ongoing = true)
            done()
            return
        }
        val p = port
        if (p <= 0 || pairing) {
            Log.w(TAG, "pairing: a code came with no pairing port known (port $p, pairing $pairing)")
            done()
            return
        }
        pairing = true
        notify(app, R.string.shell_helper_notif_pairing, "", reply = false, ongoing = true)
        Thread({
            try {
                Log.i(TAG, "pairing: pairing with port $p")
                PocketAdbManager(app).pair("127.0.0.1", p, code)
                Log.i(TAG, "pairing: paired")
                BuiltInShell.setPaired(app, true)
                main.post { end(app, keepNotification = true) }
                notify(app, R.string.shell_helper_notif_paired_title, app.getString(R.string.helper_setup_notif_paired_text), reply = false, ongoing = false)
                // Unreleased (built-in helper, stage 2): no separate Start tap; the helper starts and Pocket XR comes back.
                HelperSetup.paired(app)
            } catch (e: Exception) {
                val why = "${e.javaClass.simpleName}: ${e.message}"
                Log.w(TAG, "pairing failed: $why", e)
                BuiltInShell.setProblem(why)
                notify(app, R.string.shell_helper_notif_failed_title, why, reply = true, ongoing = true)
            } finally {
                pairing = false
                done()
            }
        }, "shell-helper-pair").start()
    }

    /** Stops looking; the notification goes too unless [keepNotification]. Main thread. */
    fun end(context: Context, keepNotification: Boolean = false) {
        main.removeCallbacks(timeout)
        mdns?.let { m -> runCatching { m.stop() } }
        mdns = null
        if (!keepNotification) context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    private fun timedOut(context: Context) {
        if (pairing) return
        Log.i(TAG, "pairing: stopped after ${TIMEOUT_MS / 60_000} minutes (pairing port ${if (port > 0) "found" else "never found"})")
        end(context, keepNotification = true)
        notify(context, R.string.shell_helper_notif_failed_title, context.getString(R.string.helper_setup_notif_timeout), reply = false, ongoing = false)
    }

    private fun notify(context: Context, titleRes: Int, text: String, reply: Boolean, ongoing: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.shell_helper_channel), NotificationManager.IMPORTANCE_HIGH),
            )
        }
        // Unreleased (built-in helper, stage 2): while a code is awaited, a tap opens Wireless debugging, where the code
        // is; Pocket XR may not open it by itself from the background. Afterwards, Pocket XR's setup screen.
        val target = if (ongoing) wirelessDebuggingIntent() else Intent(context, ShellHelperActivity::class.java)
        val open = PendingIntent.getActivity(
            context, if (ongoing) 2 else 0, target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(titleRes))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(false)
        if (reply) {
            // Mutable: Android writes the typed code into it. Explicit, so only our receiver gets it.
            val intent = Intent(ACTION_REPLY).setClass(context, PairingReplyReceiver::class.java)
            val pending = PendingIntent.getBroadcast(context, 1, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val input = RemoteInput.Builder(KEY_CODE).setLabel(context.getString(R.string.shell_helper_notif_code_label)).build()
            builder.addAction(
                Notification.Action.Builder(null, context.getString(R.string.shell_helper_notif_reply), pending)
                    .addRemoteInput(input)
                    .build(),
            )
        }
        runCatching { manager.notify(NOTIFICATION_ID, builder.build()) }
            .onFailure { Log.w(TAG, "pairing notification not shown: ${it.javaClass.simpleName}: ${it.message}") }
    }
}

/** Developer options scrolled to Wireless debugging, as [HelperSetup.openWirelessDebugging] opens it. */
private fun wirelessDebuggingIntent(): Intent {
    val key = "toggle_adb_wireless"
    return Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        .putExtra(":settings:fragment_args_key", key)
        .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", key) })
}

/** The pairing notification's reply. */
class PairingReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AdbPairing.ACTION_REPLY) return
        val input = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(AdbPairing.KEY_CODE)
        val pending = goAsync()
        AdbPairing.reply(context, input) { pending.finish() }
    }
}

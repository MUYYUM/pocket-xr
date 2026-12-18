package com.hayeco.flipspaces.platform

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.provider.Settings
import android.util.Log
import com.hayeco.flipspaces.core.LastExit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Unreleased (issue #273): at each start of the main process, after the log file is open, why Pocket XR's last runs
 * ended (Android's own exit records) and whether the phone rebooted, or Android's system restarted without a reboot,
 * since the last run ([LastExit]). A system restart leaves no line in the app's log and may leave no exit record, so
 * the system server's start count is kept from run to run as well.
 */
object ExitHistory {
    private const val TAG = "FlipSpaces/LastExit"
    private const val PREFS = "exit_history"
    private const val KEY_BOOT = "boot_count"
    private const val KEY_SERVER = "server_starts"
    private const val RECORDS = 5

    fun log(context: Context) {
        Thread({ runCatching { report(context.applicationContext) }.onFailure { Log.w(TAG, "could not read: $it") } }, "ExitHistory").start()
    }

    private fun report(context: Context) {
        val am = context.getSystemService(ActivityManager::class.java)
        val records = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, RECORDS) }.getOrDefault(emptyList())
        if (records.isEmpty()) Log.i(TAG, "Android has no exit record for Pocket XR")
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        for (r in records) {
            Log.i(
                TAG,
                "ended ${time.format(Date(r.timestamp))}: ${r.processName} pid ${r.pid}: ${LastExit.reason(r.reason)}" +
                    " (status ${r.status}, importance ${r.importance}, ${r.pss / 1024} MB)" +
                    (r.description?.let { ": $it" } ?: ""),
            )
        }
        val now = LastExit.System(
            bootCount = runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT) }.getOrNull(),
            serverStarts = systemProperty("sys.system_server.start_count")?.toIntOrNull(),
        )
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val before = if (prefs.contains(KEY_BOOT) || prefs.contains(KEY_SERVER)) {
            LastExit.System(
                prefs.getInt(KEY_BOOT, -1).takeIf { it >= 0 },
                prefs.getInt(KEY_SERVER, -1).takeIf { it >= 0 },
            )
        } else null
        Log.i(TAG, LastExit.compare(before, now))
        prefs.edit().putInt(KEY_BOOT, now.bootCount ?: -1).putInt(KEY_SERVER, now.serverStarts ?: -1).apply()
    }

    /** A system property, through `android.os.SystemProperties` (not public); null if it cannot be read here. */
    @SuppressLint("PrivateApi")
    private fun systemProperty(name: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as String
    }.getOrNull()?.takeIf { it.isNotEmpty() }
}

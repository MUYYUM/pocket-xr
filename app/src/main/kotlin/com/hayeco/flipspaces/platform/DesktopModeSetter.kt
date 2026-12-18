package com.hayeco.flipspaces.platform

import android.content.Context
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.FreeformSetup
import com.hayeco.flipspaces.core.ShizukuStatus

/**
 * 1.5.4 (a vivo V2562 on Android 17 mirrors its screen to the glasses and hides the switches that would change that):
 * turns on Android's settings for apps on an external display ([FreeformSetup.all]) through Shizuku, as adb would, and
 * reads them back. A restart is needed before the window manager uses them; that is left to the person. Whether a
 * phone's maker honours them is up to the phone.
 */
object DesktopModeSetter {
    private const val TAG = "FlipSpaces/Desktop"

    sealed interface Result {
        data object NoShizuku : Result
        data object NeedsPermission : Result
        /** Every setting already had its value. */
        data object AlreadyOn : Result
        /** These were changed, and read back with their new value. */
        data class TurnedOn(val keys: List<String>) : Result
        data class Failed(val why: String) : Result
    }

    /** Blocking: call off the main thread. */
    fun turnOn(context: Context): Result {
        when (ShizukuBridge.status(context)) {
            ShizukuStatus.NOT_INSTALLED, ShizukuStatus.NOT_RUNNING -> return Result.NoShizuku
            ShizukuStatus.NO_PERMISSION -> {
                ShizukuBridge.requestPermission()
                return Result.NeedsPermission
            }
            ShizukuStatus.READY -> Unit
        }
        val before = read()
        val missing = FreeformSetup.toTurnOn(before)
        Log.i(TAG, "turn on through Shizuku: before ${before.entries.joinToString { "${it.key}=${it.value}" }}; to change: ${missing.joinToString { it.key }.ifEmpty { "none" }}")
        if (missing.isEmpty()) return Result.AlreadyOn
        // 1.6.70: what they were before, kept until they are turned off again; the first record stays.
        val prefs = prefs(context)
        if (prefs.getString(KEY_BEFORE, null) == null) {
            prefs.edit().putString(KEY_BEFORE, FreeformSetup.encodeBefore(FreeformSetup.before(before))).commit()
        }
        for (s in missing) {
            val r = ShizukuBridge.shell(FreeformSetup.putCommand(s))
            if (r.exitCode != 0) {
                Log.w(TAG, "settings put global ${s.key} ${s.value}: exit ${r.exitCode}, ${r.output.trim()}")
                return Result.Failed("${s.key}: ${r.output.trim().ifEmpty { "exit ${r.exitCode}" }}")
            }
        }
        val after = read()
        val still = FreeformSetup.toTurnOn(after)
        Log.i(TAG, "turn on through Shizuku: after ${after.entries.joinToString { "${it.key}=${it.value}" }}")
        if (still.isNotEmpty()) return Result.Failed("${still.joinToString { it.key }} did not keep the new value")
        return Result.TurnedOn(missing.map { it.key })
    }

    /**
     * 1.6.70 (an XREAL 1S on a Beam Pro lost the Beam Pro's own casting to the glasses after these were turned on):
     * turns desktop mode on external displays off and puts the other two back as they were before Pocket XR turned them
     * on ([FreeformSetup.offTargets]), through Shizuku. A restart is needed before the glasses copy the phone again.
     * Blocking: call off the main thread.
     */
    fun turnOff(context: Context): Result {
        when (ShizukuBridge.status(context)) {
            ShizukuStatus.NOT_INSTALLED, ShizukuStatus.NOT_RUNNING -> return Result.NoShizuku
            ShizukuStatus.NO_PERMISSION -> {
                ShizukuBridge.requestPermission()
                return Result.NeedsPermission
            }
            ShizukuStatus.READY -> Unit
        }
        val prefs = prefs(context)
        val record = FreeformSetup.decodeBefore(prefs.getString(KEY_BEFORE, null))
        val now = read()
        val targets = FreeformSetup.offTargets(record)
        val commands = FreeformSetup.offCommands(now, targets)
        Log.i(TAG, "turn off through Shizuku: now ${now.entries.joinToString { "${it.key}=${it.value}" }}; " +
            "before Pocket XR ${record?.entries?.joinToString { "${it.key}=${it.value ?: "unset"}" } ?: "not recorded"}; " +
            "commands ${commands.joinToString { it.joinToString(" ") }.ifEmpty { "none" }}")
        for (c in commands) {
            val r = ShizukuBridge.shell(c)
            if (r.exitCode != 0) {
                Log.w(TAG, "${c.joinToString(" ")}: exit ${r.exitCode}, ${r.output.trim()}")
                return Result.Failed("${c[3]}: ${r.output.trim().ifEmpty { "exit ${r.exitCode}" }}")
            }
        }
        val after = read()
        Log.i(TAG, "turn off through Shizuku: after ${after.entries.joinToString { "${it.key}=${it.value}" }}")
        if (FreeformSetup.offCommands(after, targets).isNotEmpty()) return Result.Failed("the settings did not keep their old values")
        prefs.edit().remove(KEY_BEFORE).commit()
        return if (commands.isEmpty()) Result.AlreadyOn else Result.TurnedOn(commands.map { it[3] })
    }

    private const val PREFS = "desktop_mode"
    private const val KEY_BEFORE = "before_pocket_xr"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(): Map<String, String?> =FreeformSetup.all.associate { s ->
        val r = ShizukuBridge.shell(FreeformSetup.getCommand(s))
        s.key to (if (r.exitCode == 0) r.output.trim() else null)
    }
}

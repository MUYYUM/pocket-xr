package com.hayeco.flipspaces.pcscreen

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import com.hayeco.flipspaces.Log

/**
 * 1.6.52 (MrPopkorn, Galaxy S23 Ultra and XREAL One, 30 Nov 2026: PC screen 1 "sometimes only shows a grey window saying
 * screen 53 or 72", until a force close): a PC screen's activity is singleTask, one task per PC screen. When the Space
 * comes back on new displays (the glasses plugged in again, or their mode changed), the window's start brought the old
 * task to the front where it was, as Android does for a running app whatever display is asked for (0.5.83's Reopen
 * note), so the new window's display stayed empty and showed its grey card with its display number. The old task is
 * removed first, so the PC screen starts on the window's display; its stream starts again there.
 */
object PcScreenOldTask {
    private const val TAG = "PcScreen"
    private const val WAIT_MS = 1500L

    /**
     * Removes this app's tasks whose activity is [activityName] (a PC screen's, or the "This phone" window's, which is
     * singleTask the same way) and waits until they are gone.
     */
    fun clear(context: Context, activityName: String): Int {
        if (PcScreenSlots.slotOf(activityName) < 0 && !com.hayeco.flipspaces.phonescreen.PhoneScreenWindow.isWindow(activityName)) return 0
        val am = context.getSystemService(ActivityManager::class.java) ?: return 0
        fun mine() = runCatching { am.appTasks }.getOrDefault(emptyList()).filter { t ->
            runCatching { val i = t.taskInfo; i?.baseActivity?.className == activityName || i?.topActivity?.className == activityName }.getOrDefault(false)
        }
        val old = mine()
        if (old.isEmpty()) return 0
        old.forEach { t -> runCatching { t.finishAndRemoveTask() } }
        val until = SystemClock.uptimeMillis() + WAIT_MS
        while (mine().isNotEmpty() && SystemClock.uptimeMillis() < until) SystemClock.sleep(50)
        Log.i(TAG, "${activityName.substringAfterLast('.')}: its old task removed (${old.size}) before it starts on a new window" +
            if (mine().isNotEmpty()) "; still listed after ${WAIT_MS} ms" else "")
        return old.size
    }
}

package com.hayeco.flipspaces.pcscreen

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.XrHost
import com.limelight.binding.crypto.AndroidCryptoProvider
import com.limelight.nvstream.http.ComputerDetails
import com.limelight.nvstream.http.NvHTTP

/**
 * Mike, 29 Nov 2026 (the Aura puck): closing a PC screen's window on Android XR removes its task, and Android kills the
 * PC screen's process 0.4 s later ("remove task"), before it can tell the computer it is going. The computer kept its
 * session and extra screen (Pocket XR for Mac for its minute of grace, then hid it). On a phone the Space closes the
 * panel and the PC screen ends the session itself first.
 *
 * So on Android XR the main process (the XR home's) looks every 2 s for a PC screen whose session is open on its
 * computer ([PcScreenStore.openSession], set when its stream starts, cleared when it ends its session itself) but whose
 * window has gone ([XrHost.closedSlots]), and ends that session for it, as the PC screen would have.
 */
object PcScreenCloseWatch {
    private const val TAG = "FlipSpaces/PcClose"
    private const val EVERY_MS = 2000L
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null

    /** Starts watching, once, in the main process, on Android XR only. */
    fun start(context: Context) {
        if (app != null || !com.hayeco.flipspaces.XrHomeActivity.isAndroidXr(context)) return
        app = context.applicationContext
        Log.i(TAG, "watching PC screen windows: a window closed with its session open ends that session")
        main.postDelayed(::check, EVERY_MS)
    }

    private fun check() {
        val c = app ?: return
        try {
            val open = (0 until PcScreenSlots.COUNT).filter { PcScreenStore.openSession(c, it) != null }.toSet()
            if (open.isNotEmpty()) {
                val live = liveSlots(c)
                for (slot in XrHost.closedSlots(open, live)) {
                    val address = PcScreenStore.openSession(c, slot) ?: continue
                    PcScreenStore.clearOpenSession(c, slot)
                    Log.i(TAG, "PC screen ${slot + 1}'s window was closed with its session open on $address: ending it")
                    Thread({ quit(c, slot, address) }, "PcScreen-close-quit").start()
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "check: ${e.message}")
        }
        main.postDelayed(::check, EVERY_MS)
    }

    /** The PC screens with a window (a task of this app) now. */
    private fun liveSlots(c: Context): Set<Int> {
        val am = c.getSystemService(ActivityManager::class.java) ?: return emptySet()
        return am.appTasks.mapNotNull { task ->
            runCatching { task.taskInfo }.getOrNull()?.let { info ->
                val name = info.baseActivity?.className ?: info.baseIntent.component?.className
                name?.let { PcScreenSlots.slotOf(it) }?.takeIf { it >= 0 }
            }
        }.toSet()
    }

    /** The PC screen's own goodbye, from here: its saved pairing asks the computer to end the session. Blocking. */
    private fun quit(c: Context, slot: Int, address: String) {
        val store = PcScreenStore(c, slot)
        val cert = store.serverCert ?: return
        val (host, port) = PcScreenAddress.parse(address) ?: (address to PcScreenAddress.DEFAULT_PORT)
        val r = runCatching {
            NvHTTP(ComputerDetails.AddressTuple(host, port), store.httpsPort, store.uniqueId, cert, AndroidCryptoProvider(c)).quitApp()
        }
        Log.i(TAG, "PC screen ${slot + 1}: session ended on the computer: ${r.exceptionOrNull() ?: r.getOrNull()}")
    }
}

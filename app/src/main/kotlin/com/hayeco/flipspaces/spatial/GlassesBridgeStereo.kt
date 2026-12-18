package com.hayeco.flipspaces.spatial

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.GlassesModel
import com.hayeco.pocketxr.bridge.IGlassesBridge
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 1.6.42 (Crr66, a VITURE Luma XR: the 3D button could only say "use the glasses' own button"): VITURE glasses switched
 * between 2D and 3D side by side from the phone, through the Pocket XR Glasses Bridge ([IGlassesBridge.setStereo], link
 * version 2), which asks VITURE's own SDK (xr_device_provider_switch_dimension). The glasses then change display mode, and
 * the Space picks the new mode as it does after their own button. Not yet tried on VITURE glasses.
 */
object GlassesBridgeStereo {
    private const val TAG = "FlipSpaces/Display"
    private const val BIND_MS = 3000L

    /** The same ask again this soon is left alone: the display re-plug after a switch asks for the mode again. */
    private const val REPEAT_MS = 5_000L

    @Volatile private var lastAsk: Boolean? = null
    @Volatile private var lastAskMs = Long.MIN_VALUE / 2

    /** VITURE glasses with the bridge installed: Pocket XR can ask for 2D or 3D itself. */
    fun available(context: Context, model: GlassesModel): Boolean =
        model == GlassesModel.VITURE && !GlassesBridgeLink.unusable && GlassesBridgeLink.installed(context)

    /** How long after an ask the glasses' old mode is not taken as their own switch back ([askedRecently]). */
    private const val SETTLE_MS = 10_000L

    /**
     * An ask went out in the last [SETTLE_MS]: the glasses may still show the old mode, which must not turn the view
     * back (ViewModeChoice.followGlasses) before they have switched.
     */
    fun askedRecently(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return (lastAsk != null && now - lastAskMs < SETTLE_MS) || now - pressedMs < SETTLE_MS
    }

    /**
     * 1.6.49.1-bridgetest2 (Crr66, 30 Nov 2026: "3D button doesn't switch neither on nor off"; his log has each press as
     * "view switched to 3D side by side" and 2 ms later "view switched to 2D (the glasses' own 3D switch)", and no ask to
     * the bridge): a press cleared [lastAsk], so [askedRecently] was false before the ask went out, and the glasses, still
     * in 2D, turned the view straight back; with the view 2D again nothing needed asking. The press itself now counts as
     * an ask under way.
     */
    @Volatile private var pressedMs = Long.MIN_VALUE / 2

    /** The user's own press: the next [request] is sent even if the same was asked a moment ago. */
    fun userAsked() {
        lastAsk = null
        pressedMs = SystemClock.elapsedRealtime()
    }

    /**
     * Asks the glasses for [sbs] (3D side by side) or 2D through the bridge, on a thread of its own. [refused] gets the
     * bridge's words on the main thread when it could not (no USB access yet, no SDK in its build, an older bridge).
     */
    fun request(context: Context, sbs: Boolean, why: String, refused: (String) -> Unit) {
        val now = SystemClock.elapsedRealtime()
        if (lastAsk == sbs && now - lastAskMs < REPEAT_MS) return
        lastAsk = sbs
        lastAskMs = now
        val app = context.applicationContext
        Log.i(TAG, "the glasses are asked for ${if (sbs) "3D side by side" else "2D"} through the Pocket XR Glasses Bridge ($why)")
        Thread({
            val answer = ask(app, sbs)
            if (answer == null) {
                Log.i(TAG, "the bridge switched the glasses to ${if (sbs) "3D side by side" else "2D"}")
            } else {
                Log.w(TAG, "the bridge did not switch the glasses: $answer")
                lastAsk = null
                pressedMs = Long.MIN_VALUE / 2
                Handler(Looper.getMainLooper()).post { refused(answer) }
            }
        }, "BridgeStereo").start()
    }

    /** Binds the bridge, asks, unbinds. Null when the glasses took it, else why not. */
    private fun ask(app: Context, sbs: Boolean): String? {
        val ready = CountDownLatch(1)
        var bridge: IGlassesBridge? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                bridge = IGlassesBridge.Stub.asInterface(service)
                ready.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) = Unit
            override fun onNullBinding(name: ComponentName?) = ready.countDown()
        }
        val intent = Intent().setClassName(GlassesBridgeLink.PACKAGE, "com.hayeco.pocketxr.bridge.BridgeService")
        val bound = try {
            app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            return "Android refused the bind to the Pocket XR Glasses Bridge (${e.message})"
        }
        try {
            if (!bound) return "The Pocket XR Glasses Bridge could not be bound"
            if (!ready.await(BIND_MS, TimeUnit.MILLISECONDS)) return "The Pocket XR Glasses Bridge did not answer"
            val b = bridge ?: return "The Pocket XR Glasses Bridge gave no link"
            // An older bridge does not know the call: it would look like success, so its version is checked first.
            val version = b.version()
            if (version < 2) return "This Pocket XR Glasses Bridge (link version $version) cannot switch 3D: update it"
            return b.setStereo(sbs)
        } catch (e: Exception) {
            return "The Pocket XR Glasses Bridge failed: ${e.javaClass.simpleName}: ${e.message}"
        } finally {
            runCatching { app.unbindService(connection) }
        }
    }
}

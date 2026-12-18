package com.hayeco.flipspaces.phonescreen

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.AppEntry
import com.hayeco.flipspaces.core.spatial.PhoneScreenMirror
import com.hayeco.flipspaces.spatial.PanelHost

/**
 * This phone's own screen as a window of the Space ([PhoneScreenWindow]): the launcher's "This phone" tile opens it
 * on a window's display like any app, and it shows the phone's screen as it is now, so what is on the phone can be
 * read in the glasses without looking down at it. It only shows: the phone itself is in the hand.
 *
 * The picture is a virtual display that mirrors the phone's screen onto this window's surface
 * ([PhoneScreenMirror], made by the panel service, [PanelHost.mirror]). It follows the window's size and the phone's
 * turn, and goes when the window does. Nothing is saved or sent. In the app's main process, where the panel service
 * is bound.
 */
class PhoneScreenActivity : Activity(), SurfaceHolder.Callback {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var status: TextView

    /** The mirror display, and the panel service's connection it was made on (a display of an older one is gone). */
    private var mirrorId: Int? = null
    private var mirrorGeneration = -1

    /** A mirror display has been asked for and its answer is not here yet. */
    private var asking = false

    /**
     * [show] was called again while that answer was out: the window's surface changed, or the panel service came back. The
     * answer's display draws to the surface that went with the call, so [show] runs once more when the answer is here.
     */
    private var showAgain = false
    private var gone = false

    /** The phone's screen as it stands now, pixels. */
    private var screenW = 0
    private var screenH = 0

    private val displays by lazy { getSystemService(Context.DISPLAY_SERVICE) as DisplayManager }

    /** The phone turned, or its screen changed size: the picture takes its new shape. */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == PhoneScreenMirror.PHONE_DISPLAY && readScreen()) fit(root.width, root.height)
        }
    }

    /** The panel service came back (Shizuku restarted): the old mirror display went with it, so a new one is made. */
    private val serviceBack: () -> Unit = {
        main.post {
            if (!gone && surface.holder.surface?.isValid == true) show(surface.width, surface.height, "the panel service is back")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surface = SurfaceView(this)
        surface.holder.addCallback(this)
        root.addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        status = TextView(this).apply {
            setTextColor(Color.argb(217, 255, 255, 255))
            textSize = 18f
            gravity = Gravity.CENTER
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            visibility = View.GONE
        }
        root.addView(status, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        // The picture keeps the phone's shape, centred with black beside it, never stretched to the window's.
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ -> fit(r - l, b - t) }
        setContentView(root)
        readScreen()
        displays.registerDisplayListener(displayListener, main)
        PanelHost.onReady += serviceBack
        Log.i(TAG, "opened on display ${display?.displayId}; the phone's screen is ${screenW}x$screenH")
    }

    override fun onDestroy() {
        gone = true
        PanelHost.onReady -= serviceBack
        runCatching { displays.unregisterDisplayListener(displayListener) }
        release("the window closed")
        super.onDestroy()
    }

    /** Reads the phone's screen as it stands; true when its size is another than before. */
    private fun readScreen(): Boolean {
        val phone = displays.getDisplay(PhoneScreenMirror.PHONE_DISPLAY) ?: return false
        val mode = phone.mode ?: return false
        val (w, h) = PhoneScreenMirror.standing(mode.physicalWidth, mode.physicalHeight, phone.rotation)
        if (w == screenW && h == screenH) return false
        if (screenW > 0) Log.i(TAG, "the phone's screen is ${w}x$h now (it was ${screenW}x$screenH)")
        screenW = w
        screenH = h
        return true
    }

    /** Sizes the picture for a window of [boxW] x [boxH]; the surface's change then sizes the mirror display. */
    private fun fit(boxW: Int, boxH: Int) {
        val (w, h) = PhoneScreenMirror.size(boxW, boxH, screenW, screenH) ?: return
        val lp = surface.layoutParams as FrameLayout.LayoutParams
        if (lp.width == w && lp.height == h) return
        lp.width = w
        lp.height = h
        surface.post { surface.layoutParams = lp }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        show(width, height, "the window's surface is ${width}x$height")
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        release("the window's surface went")
    }

    /** Shows the phone's screen on the window's surface, [width] x [height]: a new mirror display, or the one there resized. */
    private fun show(width: Int, height: Int, why: String) {
        if (gone || width <= 0 || height <= 0) return
        val on = display?.displayId ?: Display.INVALID_DISPLAY
        if (!PhoneScreenMirror.allowedOn(on)) {
            // Opened on the phone itself (from outside the Space): it would show itself inside itself.
            say(getString(R.string.phone_screen_on_phone))
            return
        }
        if (!PanelHost.ready) {
            say(getString(R.string.phone_screen_no_service))
            return
        }
        val id = mirrorId
        if (id != null && mirrorGeneration == PanelHost.generation) {
            val target = holderSurface() ?: return
            PanelHost.resize(id, width, height) { error ->
                if (error != null) Log.w(TAG, "mirror display $id to ${width}x$height: $error")
            }
            PanelHost.setSurface(id, target) { error ->
                Log.i(TAG, "mirror display $id now ${width}x$height ($why): ${error ?: "done"}")
            }
            return
        }
        if (asking) {
            showAgain = true
            return
        }
        val target = holderSurface() ?: return
        asking = true
        mirrorId = null
        PanelHost.mirror(width, height, target) { newId, error, generation ->
            main.post {
                asking = false
                val again = showAgain
                showAgain = false
                if (gone || holderSurface() == null) {
                    // The window went while the display was being made.
                    newId?.let { PanelHost.release(it) }
                    return@post
                }
                if (newId == null) {
                    Log.w(TAG, "no mirror display ($why): $error")
                    say(getString(R.string.phone_screen_refused, error ?: ""))
                    return@post
                }
                mirrorId = newId
                mirrorGeneration = generation
                status.visibility = View.GONE
                Log.i(TAG, "showing the phone's screen (${screenW}x$screenH) on display $newId, ${width}x$height ($why)")
                // The surface changed while the display was being made: the window was resized, or its surface went and
                // another came, which can be of the same size. The display still draws to the old one and the window would
                // stay black, so it is given the surface there now.
                if (again || surface.width != width || surface.height != height) show(surface.width, surface.height, "the surface changed meanwhile")
            }
        }
    }

    private fun holderSurface() = surface.holder.surface?.takeIf { it.isValid }

    private fun release(why: String) {
        val id = mirrorId ?: return
        mirrorId = null
        if (mirrorGeneration == PanelHost.generation) PanelHost.release(id)
        Log.i(TAG, "mirror display $id let go: $why")
    }

    private fun say(text: String) {
        Log.i(TAG, text)
        status.text = text
        status.visibility = View.VISIBLE
    }

    private companion object {
        const val TAG = "PhoneScreen"
    }
}

/** The "This phone" window: one of Pocket XR's own, found by its activity, as the PC screens are. */
object PhoneScreenWindow {
    val ACTIVITY: String = PhoneScreenActivity::class.java.name

    fun isWindow(activityName: String): Boolean = activityName == ACTIVITY

    /** The launcher's tile; its name and picture are the activity's in the manifest. */
    fun tile(context: Context): AppEntry = AppEntry(context.getString(R.string.phone_screen_tile), context.packageName, ACTIVITY)
}

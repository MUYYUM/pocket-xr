package com.hayeco.flipspaces.pcvr

import android.app.Activity
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R

/** The native side of [PcVrXrActivity] (src/main/cpp/pocketxr_pcvr_xr.cpp). */
object PcVrXr {
    /** False where the library isn't built (the x86_64 emulator). */
    val available: Boolean = runCatching { System.loadLibrary("pocketxr_pcvr_xr") }
        .onFailure { Log.w("PocketXrPcVrXr", "PC VR on Android XR unavailable: ${it.message}") }.isSuccess

    const val STARTING = 0
    const val LOBBY = 1
    const val STREAMING = 2
    const val ENDED = 3
    const val FAILED = 4

    @JvmStatic external fun nativeStart(activity: Activity, hands: Boolean, space: Int)
    @JvmStatic external fun nativeStop()
    @JvmStatic external fun nativeState(): Int
    @JvmStatic external fun nativeError(): String
    @JvmStatic external fun nativeHostname(): String
    @JvmStatic external fun nativeSetStatus(text: String)
}

/**
 * Unreleased (a Reddit question on the Aura puck post, 1 Dec 2026: SteamVR there?): PC VR on an Android XR device, from
 * Pocket XR's home ([com.hayeco.flipspaces.XrHomeActivity]). On a phone Pocket XR draws PC VR itself on glasses it
 * drives ([PcVrSession]); on Android XR the system owns the glasses, so this activity takes the whole space and runs
 * ALVR's client in an OpenXR session of its own (the device's runtime gives the head pose and shows the frames).
 *
 * The PC is found and SteamVR started the same way as on a phone ([PcVrHelper]); what the helper is doing shows above
 * ALVR's own text in its lobby. Leaving the space (the system's own gesture) closes PC VR.
 */
class PcVrXrActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private var multicast: WifiManager.MulticastLock? = null
    @Volatile private var closed = false
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!PcVrXr.available) {
            Toast.makeText(this, R.string.pcvr_xr_unavailable, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        // ALVR finds the PC's streamer by mDNS, which needs multicast on Wi-Fi.
        multicast = runCatching {
            applicationContext.getSystemService(WifiManager::class.java)
                ?.createMulticastLock("pocketxr-pcvr-xr")?.apply { setReferenceCounted(false); acquire() }
        }.onFailure { Log.w(TAG, "PC VR: no Wi-Fi multicast lock: ${it.message}") }.getOrNull()
        Log.i(TAG, "PC VR on Android XR opening")
        // Android XR asks once for the head's position (6DoF; without it the head only turns, as Mike found on the
        // puck, 1 Dec 2026) and for the hands. PC VR starts either way.
        val missing = arrayOf(HEAD_TRACKING, HAND_TRACKING, SCENE_COARSE).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) start(true) else requestPermissions(missing.toTypedArray(), ASK_HANDS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != ASK_HANDS || started || isFinishing) return
        val hands = checkSelfPermission(HAND_TRACKING) == PackageManager.PERMISSION_GRANTED
        val head = checkSelfPermission(HEAD_TRACKING) == PackageManager.PERMISSION_GRANTED
        Log.i(TAG, "PC VR: head position ${if (head) "allowed" else "not allowed"}, hands ${if (hands) "allowed" else "not allowed"}")
        start(hands)
    }

    private fun start(hands: Boolean) {
        // Test switch (adb: --es space local|stage|floor|unbounded): which world space to track in; default the best.
        val space = when (intent.getStringExtra("space")) {
            "local" -> 1
            "stage" -> 2
            "floor" -> 3
            "unbounded" -> 4
            else -> 0
        }
        PcVrXr.nativeStart(this, hands, space)
        started = true
        Thread(::startSteamVr, "pcvr-xr-helper").start()
        main.postDelayed(watch, WATCH_MS)
    }

    /** The PC helper, as on a phone: find the PC, be allowed once, start SteamVR. */
    private fun startSteamVr() {
        // The PC's ALVR is told this device's name, so ALVR must have started first.
        var name = ""
        val until = System.currentTimeMillis() + HOSTNAME_WAIT_MS
        while (!closed && name.isEmpty() && System.currentTimeMillis() < until) {
            name = PcVrXr.nativeHostname()
            if (name.isEmpty()) Thread.sleep(100)
        }
        if (closed || name.isEmpty()) return
        val helper = PcVrHelper(this).also { it.alvrName = name }
        // Found by no helper (one missed answer on the puck, 1 Dec 2026, while the PC's was busy): asked again for a
        // while, as nobody can tap "try again" in the full space.
        val tryUntil = System.currentTimeMillis() + FIND_RETRY_MS
        while (true) {
            var last: PcVrHelper.Stage? = null
            helper.startSteamVr(
                stage = { s, pc -> last = s; if (!closed) PcVrXr.nativeSetStatus(stageText(s, pc)) },
                stop = { closed || PcVrXr.nativeState() == PcVrXr.STREAMING },
            )
            if (last != PcVrHelper.Stage.NO_HELPER || closed || System.currentTimeMillis() > tryUntil) return
            if (PcVrXr.nativeState() == PcVrXr.STREAMING) return
            Thread.sleep(FIND_AGAIN_MS)
        }
    }

    private fun stageText(stage: PcVrHelper.Stage, pc: String?): String {
        val name = pc ?: getString(R.string.sys_pcvr_your_pc)
        fun two(title: Int, line: String) = getString(title) + "\n" + line
        return when (stage) {
            PcVrHelper.Stage.LOOKING -> two(R.string.sys_pcvr_connecting, getString(R.string.sys_pcvr_few_seconds))
            PcVrHelper.Stage.NO_HELPER -> two(R.string.sys_pcvr_still_looking, getString(R.string.sys_pcvr_still_looking_line))
            PcVrHelper.Stage.ASK_ON_PC -> two(R.string.sys_pcvr_allow_title, getString(R.string.sys_pcvr_allow_line, name))
            PcVrHelper.Stage.REFUSED -> getString(R.string.sys_pcvr_refused_title) + "\n" + getString(R.string.sys_pcvr_refused_line, name)
            PcVrHelper.Stage.NO_STEAM -> getString(R.string.sys_pcvr_no_steam_title, name) + "\n" + getString(R.string.sys_pcvr_no_steam_line)
            PcVrHelper.Stage.NO_ALVR -> getString(R.string.sys_pcvr_no_alvr_title, name) + "\n" + getString(R.string.sys_pcvr_no_alvr_line)
            PcVrHelper.Stage.STARTING_STEAMVR -> two(R.string.sys_pcvr_starting_steamvr, getString(R.string.sys_pcvr_almost_there))
            // SteamVR is up: ALVR's own text says the rest.
            PcVrHelper.Stage.STEAMVR_READY -> ""
        }
    }

    /** The native loop ends by itself when the session ends or fails: the activity goes with it. */
    private val watch = object : Runnable {
        override fun run() {
            when (PcVrXr.nativeState()) {
                PcVrXr.FAILED -> {
                    val why = PcVrXr.nativeError()
                    Log.w(TAG, "PC VR on Android XR failed: $why")
                    Toast.makeText(this@PcVrXrActivity, getString(R.string.pcvr_xr_failed, why), Toast.LENGTH_LONG).show()
                    finish()
                }
                PcVrXr.ENDED -> finish()
                else -> main.postDelayed(this, WATCH_MS)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        main.removeCallbacks(closeUnseen)
    }

    override fun onStop() {
        super.onStop()
        // Android XR may put its own screens in front first (the boundary setup, on the puck, 1 Dec 2026), so a stop
        // alone doesn't close PC VR. Left out of sight for a while (the system's home, another app), it closes rather
        // than keep the PC streaming to nobody.
        if (!isChangingConfigurations && !isFinishing) {
            Log.i(TAG, "PC VR on Android XR out of sight; closing in ${UNSEEN_CLOSE_MS / 1000} s unless it comes back")
            main.postDelayed(closeUnseen, UNSEEN_CLOSE_MS)
        }
    }

    private val closeUnseen = Runnable {
        Log.i(TAG, "PC VR on Android XR out of sight for ${UNSEEN_CLOSE_MS / 1000} s; closing")
        finish()
    }

    override fun onDestroy() {
        closed = true
        main.removeCallbacks(watch)
        main.removeCallbacks(closeUnseen)
        if (started) PcVrXr.nativeStop()
        started = false
        multicast?.let { if (it.isHeld) it.release() }
        multicast = null
        Log.i(TAG, "PC VR on Android XR closed")
        super.onDestroy()
    }

    private companion object {
        const val TAG = "PocketXrPcVrXr"
        const val WATCH_MS = 500L
        const val HOSTNAME_WAIT_MS = 15_000L
        const val UNSEEN_CLOSE_MS = 120_000L
        const val FIND_RETRY_MS = 60_000L
        const val FIND_AGAIN_MS = 3_000L
        /** Android XR's hand tracking permission. */
        const val HAND_TRACKING = "android.permission.HAND_TRACKING"
        /** Android XR's head position permission: without it the runtime gives the head's turn only. */
        const val HEAD_TRACKING = "android.permission.HEAD_TRACKING"
        /** Android XR's coarse scene understanding: its unbounded world space needs it. */
        const val SCENE_COARSE = "android.permission.SCENE_UNDERSTANDING_COARSE"
        const val ASK_HANDS = 1
    }
}

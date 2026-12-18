package com.hayeco.flipspaces.spatial

import android.content.Context
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.ControlFramer
import com.hayeco.flipspaces.core.spatial.GlassesDisplayCommands
import java.util.concurrent.LinkedBlockingQueue

/**
 * 0.5.32: the glasses' duty on turns and the 72 Hz 3D try ([GlassesDisplayCommands]) on a control link of their own,
 * open only while a Space is up, one of their Developer switches is on (or a 72 Hz change is under way), and the glasses
 * warp does not hold the link ([GlassesWarp.linkWanted]): the glasses never see two links. Writes go through a queue to
 * the link's thread, so the render thread never waits on the socket.
 */
object GlassesDisplayControl {
    private const val TAG = "FlipSpaces/Display"
    private const val TICK_MS = 50L

    private val lock = Any()
    private val outbox = LinkedBlockingQueue<ByteArray>()

    private val commands = GlassesDisplayCommands(object : GlassesDisplayCommands.Io {
        override fun send(bytes: ByteArray): Boolean = (link != null && outbox.offer(bytes)).also { if (it) lastAskMs = SystemClock.elapsedRealtime() }
        override fun log(line: String) {
            Log.i(TAG, line)
        }

        // 0.5.36 (Mike: the 3D distance should follow the glasses' own setting; its Menu stepper is gone): saved where the
        // Space reads it, as the Menu's stepper did, and each eye is centred for it from the next frame.
        override fun depth(metres: Float) {
            val c = app ?: return
            SpaceStore(c).setGlassesDistance(metres, "read from the glasses")
            EdgeCheckTest.adjustVersion++
        }

        // 0.5.91: the glasses on now said their serial: their own calibration (or none yet) goes to the fusion.
        override fun serial(serial: String) {
            val c = app ?: return
            if (GlassesCalibrationStore.select(c, serial)) HeadTracker.factoryCalibrationArrived(c)
            if (GlassesCalibrationStore.last(c) == null) calibrationRead = false
        }

        // 1.6.40: the calibration saved on the phone, so a start of the app does not read it from the glasses again.
        override fun savedCalibrationSerial(): String? {
            val c = app ?: return null
            return GlassesCalibrationStore.savedSerial(c)?.also { calibrationRead = true }
        }

        // 1.6.40: a calibration read waits for the head tracking stream's first report (Mike's stuck first plug-in).
        override fun trackingStarted(): Boolean = HeadTracker.imuStreaming

        // 0.5.65 (research Y2): the glasses' factory calibration, kept per serial and handed to the fusion.
        override fun calibration(serial: String?, json: String) {
            calibrationRead = true
            val c = app ?: return
            GlassesCalibrationStore.save(c, serial, json)
            HeadTracker.factoryCalibrationArrived(c)
        }
    })

    /** 0.5.65: the calibration was read on this run of the app; the link is not held open for it again. */
    @Volatile private var calibrationRead = false

    /** 0.5.65 (research Y1): a 2D / 3D change to make on the glasses: true 3D side by side, false 2D, null none. */
    @Volatile private var stereoWant: Boolean? = null

    /** The picture is 32:9, so the glasses are in 3D or Ultrawide; each change is read fresh, as Android shows the two alike. */
    @Volatile private var pictureWide = false
    @Volatile private var stereoReadWanted = false

    /** 3D was asked for on this plug-in; when the Space last ran. See [requestStereo]. */
    @Volatile private var stereoAsked = false
    @Volatile private var spaceSeenMs = Long.MIN_VALUE / 2
    private const val NEW_PLUG_MS = 10_000L

    /** When the glasses last dropped 3D soon after taking it, and how many times 3D was asked again for that on this plug-in. */
    @Volatile private var stereoFellBackMs = Long.MIN_VALUE / 2
    @Volatile private var stereoFallbacks = 0
    private const val FELL_BACK_MS = 3_000L
    private const val FALLBACK_ASKS = 2
    @Volatile private var stereoTries = 0

    /** 0.5.65: the state was read again for the current request. */
    @Volatile private var stereoFresh = false

    /** 0.5.65: the state the glasses would not take; not asked again until the other state is wanted. */
    @Volatile private var stereoRefused: Boolean? = null
    private const val STEREO_TRIES = 3

    /**
     * 0.5.65 (research Y1): the Space wants [sbs] and Android does not offer it: ask the glasses with the command XREAL's
     * runtime sends. The link opens for it; once the glasses answer with that state the request is done.
     *
     * 3D is asked for once a plug-in, then the glasses' mode is the user's: a mode change re-plugs the display, and asking
     * again on the way to Ultrawide switches it straight back off (6 November 2026). A Space gone for [NEW_PLUG_MS] is a new plug-in.
     */
    fun requestStereo(context: Context, sbs: Boolean) {
        app = context.applicationContext
        // A display came up: a wait left from glasses that refused before must not hold this plug-in back (30 s, 6 November 2026).
        openBackoffMs = 0L
        nextOpenMs = 0L
        ethernetTried = false
        if (stereoWant == sbs || stereoRefused == sbs) return
        // 1.6.64 (Josh's S23+): 3D did not come up on this phone, so it is not asked for again until the user asks.
        if (sbs && stereoGivenUp) {
            Log.i(TAG, "3D not asked for: it did not come up on this phone earlier in this run; the launcher's 3D button tries again")
            return
        }
        // 1.4.2: nor while Steady mode is held, through a re-plug too: the new Space asked for 3D before the link was open,
        // which took the glasses out of Ultrawide, and that looked like their button pressed twice (10 November 2026).
        if (sbs && (steadyWant == true || steadyHeld || (link != null && commands.ultrawide == 1))) {
            if (steadyHeld && steadyWant == null) Log.i(TAG, "3D not asked for: Steady mode is held, so the glasses stay in Ultrawide")
            return
        }
        val now = SystemClock.elapsedRealtime()
        // The Aura can take 3D just after plug-in and drop it by itself 1 to 5 s later (6 November 2026): that is asked again.
        val fellBack = sbs && now - stereoFellBackMs < FELL_BACK_MS && stereoFallbacks < FALLBACK_ASKS
        if (fellBack) {
            stereoFallbacks++
            Log.i(TAG, "the glasses dropped 3D by themselves: asking again ($stereoFallbacks of $FALLBACK_ASKS)")
        } else if (sbs && stereoAsked && now - spaceSeenMs < NEW_PLUG_MS) {
            Log.i(TAG, "3D was asked for on this plug-in: the glasses' mode is left as the user set it")
            return
        }
        if (sbs && !stereoAsked) {
            stereoFallbacks = 0
            commands.followReset()
        }
        if (sbs) stereoAsked = true
        stereoWant = sbs
        stereoAskedMs = SystemClock.elapsedRealtime()
        stereoLinkSeen = link != null
        stereoRefused = null
        stereoTries = 0
        stereoFresh = false
        Log.i(TAG, "the glasses are asked for ${if (sbs) "3D side by side" else "2D"} (the Space's view needs it)")
        ensureLoop()
    }

    /**
     * 1.4.7 (Mike, 15 November 2026: re-plugged within 9 s, the glasses came back in 2D and stayed there): the glasses
     * left USB, a real unplug. Only a display re-plug (a mode change, Ultrawide) keeps the glasses on USB, so this is always
     * a new plug-in, whatever [NEW_PLUG_MS] says.
     */
    fun usbUnplugged(name: String) {
        usbUnpluggedMs = SystemClock.elapsedRealtime()
        ethernetTried = false
        stereoAsked = false
        stereoRefused = null
        stereoWant = null
        stereoFallbacks = 0
        rememberSettled = false
        steadyOffMs = null
        // 1.6.42: a real unplug ends any 2D held for a protected app.
        SpaceSession.flatFor = null
        synchronized(lock) { commands.followReset() }
        Log.i(TAG, "$name unplugged on USB: the next plug-in asks for 3D and follow again, however soon it comes")
    }

    /**
     * 1.2.3 (issue 58): the user turned on something that needs 3D (Side by side 3D), so the next [requestStereo] asks the
     * glasses again even though 3D was asked for on this plug-in already. One ask, from the user's own action.
     */
    fun userWantsStereo(why: String = "the user turned on Side by side 3D") {
        stereoAsked = false
        stereoRefused = null
        stereoWant = null
        stereoGivenUp = false
        synchronized(lock) { notShown.userAsked() }
        Log.i(TAG, "the glasses' 2D / 3D is asked for again: $why")
    }

    /**
     * 1.6.64 (Josh, Galaxy S23+ with an XREAL Aura): each 3D ask is watched until the glasses keep a 3D display
     * ([com.hayeco.flipspaces.core.spatial.StereoNotShown]). Not kept: 2D goes back, the view is set to 2D (remembered) and
     * 3D is not asked for again in this run, not even after a pulled cable, until the user asks for it.
     */
    private val notShown = com.hayeco.flipspaces.core.spatial.StereoNotShown()
    @Volatile private var stereoGivenUp = false

    /** 1.6.64: the glasses display the Space is on came up, 3D side by side ([sbs]) or 2D. UI thread, before the view's plan. */
    fun displayShown(sbs: Boolean) {
        val verdict = synchronized(lock) { notShown.displayUp(SystemClock.elapsedRealtime(), sbs) }
        stereoVerdict(verdict, sendFlat = false)
    }

    /** 1.6.64: the glasses display the Space was on went away. */
    fun displayGone() {
        val verdict = synchronized(lock) { notShown.displayGone(SystemClock.elapsedRealtime()) }
        stereoVerdict(verdict, sendFlat = false)
    }

    private fun stereoVerdict(verdict: com.hayeco.flipspaces.core.spatial.StereoNotShown.Verdict, sendFlat: Boolean) {
        val wide = notShown.ask == com.hayeco.flipspaces.core.spatial.StereoNotShown.Ask.ULTRAWIDE
        val what = if (wide) "Ultrawide (Steady mode)" else "3D side by side"
        when (verdict) {
            com.hayeco.flipspaces.core.spatial.StereoNotShown.Verdict.KEPT -> Log.i(TAG, "$what kept: the glasses show it")
            com.hayeco.flipspaces.core.spatial.StereoNotShown.Verdict.DROPPED ->
                Log.i(TAG, "$what not kept: the glasses came back in 2D (${notShown.drops} of ${com.hayeco.flipspaces.core.spatial.StereoNotShown.DROPS} in a row)")
            com.hayeco.flipspaces.core.spatial.StereoNotShown.Verdict.GIVE_UP -> if (wide) steadyNotShown(sendFlat) else {
                stereoGivenUp = true
                // 1.6.65: Ultrawide is the same 3840x1080 picture, so a remembered Steady mode would only take the
                // glasses away again at the next plug-in, as it did on Josh's S23+.
                app?.let { c ->
                    val store = SpaceStore(c)
                    if (store.steadyRemembered) {
                        store.steadyRemembered = false
                        Log.i(TAG, "Steady mode is no longer turned on at plug-in: its Ultrawide is the same wide picture that did not come up")
                    }
                }
                stereoAsked = true
                stereoRefused = null
                app?.let { SpaceStore(it).view = com.hayeco.flipspaces.core.spatial.GlassesView.FLAT_2D }
                GlassesNotice.post(com.hayeco.flipspaces.core.spatial.StereoNotShown.notShownText(samsung), noticeMs)
                if (sendFlat) {
                    // The glasses sit in 3D with nothing on them: 2D back over the link that is still open.
                    stereoWant = false
                    stereoAskedMs = SystemClock.elapsedRealtime()
                    stereoLinkSeen = true
                    stereoTries = 0
                    stereoFresh = false
                    Log.i(TAG, "3D side by side did not come up: no glasses display ${com.hayeco.flipspaces.core.spatial.StereoNotShown.NO_SHOW_MS / 1000} s after the 3D re-plug with the link open; asking the glasses for 2D, the view is 2D now (remembered) and 3D is not asked for again until the user asks")
                } else {
                    stereoWant = null
                    Log.i(TAG, "3D side by side did not come up: the glasses came back in 2D ${com.hayeco.flipspaces.core.spatial.StereoNotShown.DROPS} times in a row; the view is 2D now (remembered) and 3D is not asked for again until the user asks")
                }
            }
            com.hayeco.flipspaces.core.spatial.StereoNotShown.Verdict.NONE -> Unit
        }
    }

    /** A Samsung phone, where One UI may cap the glasses display below the wide picture (the MultiStar hint). */
    private val samsung: Boolean get() = android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    /** The not-shown notice stays a little longer with the MultiStar hint, which is longer to read. */
    private val noticeMs: Long get() = if (samsung) 18_000L else 12_000L

    /**
     * 1.6.65 (Josh, Galaxy S23+ with an XREAL Aura): Ultrawide, turned on for Steady mode, never showed on the glasses.
     * Steady mode ends and is not remembered, 3D is not asked for in this run (the same wide picture), and with the link
     * still open Ultrawide goes off again so the glasses come back in 2D.
     */
    private fun steadyNotShown(sendOff: Boolean) {
        stereoGivenUp = true
        stereoAsked = true
        stereoWant = null
        steadyHeld = false
        lastPutBackMs = null
        app?.let { SpaceStore(it).steadyRemembered = false }
        GlassesNotice.post(com.hayeco.flipspaces.core.spatial.StereoNotShown.steadyNotShownText(samsung), noticeMs)
        // Ultrawide off is sent now with the link open, or when it next opens.
        steadyWant = false
        steadyStartedMs = SystemClock.elapsedRealtime()
        synchronized(lock) { commands.steadyStart() }
        Log.i(TAG, "Ultrawide (Steady mode) did not come up: " + (if (sendOff) "no glasses display ${com.hayeco.flipspaces.core.spatial.StereoNotShown.NO_SHOW_MS / 1000} s after it was turned on with the link open" else "the glasses came back in 2D ${com.hayeco.flipspaces.core.spatial.StereoNotShown.DROPS} times in a row") +
            "; turning Ultrawide off, Steady mode is off and not remembered, and 3D is not asked for in this run")
        ensureLoop()
    }

    /** 1.6.40: when the glasses last left USB, and when Pocket XR last sent them a 2D / 3D change ([GlassesOwnSwitch]). */
    @Volatile private var usbUnpluggedMs = Long.MIN_VALUE / 2
    @Volatile private var stereoSentMs = Long.MIN_VALUE / 2

    /** 1.6.84: when the display link last got an answer, and when Pocket XR last asked it something. */
    @Volatile private var lastAnswerMs = Long.MIN_VALUE / 2
    @Volatile private var lastAskMs = Long.MIN_VALUE / 2

    /**
     * 1.6.84 (Mike, 12-12: the glasses stopped answering the display link at 02:58:04, the head stream went quiet about
     * 02:58:15 and the glasses refused every connection until a replug; 6 s before, Pocket XR had asked for 3D): the
     * display link's timing when the head stream goes quiet, so the next time shows whether a 3D switch comes first.
     */
    fun timingLine(): String {
        val now = SystemClock.elapsedRealtime()
        fun ago(ms: Long) = if (ms <= Long.MIN_VALUE / 4) "never" else "%.1f s ago".format(java.util.Locale.ROOT, (now - ms) / 1000f)
        val quiet = lastAskMs > lastAnswerMs && lastAskMs > Long.MIN_VALUE / 4
        return "display link ${if (link != null) "open" else "closed"}; last answer ${ago(lastAnswerMs)}, last ask ${ago(lastAskMs)}" +
            (if (quiet) " (unanswered)" else "") + "; 3D or 2D last sent ${ago(stereoSentMs)}; 3D last taken ${if (stereoTookMs == 0L) "never" else ago(stereoTookMs)}; glasses left USB ${ago(usbUnpluggedMs)}"
    }

    /**
     * 1.6.40: the glasses display just came up in 3D through their own switch, not Pocket XR's ask, so the Space's view
     * follows it ([com.hayeco.flipspaces.core.spatial.ViewModeChoice.followOwnSwitch]). Read before the new Space's beat.
     */
    fun ownSwitchLikely(): Boolean = com.hayeco.flipspaces.core.spatial.GlassesOwnSwitch.likely(
        SystemClock.elapsedRealtime(), spaceSeenMs, usbUnpluggedMs, stereoSentMs,
        busy = stereoWant != null || steadyWant != null || steadyHeld,
    )

    @Volatile private var link: GlassesNetwork.Duplex? = null
    @Volatile private var opening = false
    /**
     * 1.6.59 (MrPopkorn, S23 Ultra, eyetest8: the One stayed in 2D at every plug-in): his phone has Ethernet switched off,
     * and only the head tracker switched it on. With Head tracking off in Settings the control link had no route, so 3D was
     * never asked. With head tracking off, the link's first failed open on a plug-in brings Ethernet up here; the head
     * tracker's stop (the Space closing) puts it back.
     */
    @Volatile private var ethernetTried = false
    @Volatile private var loop: Thread? = null
    @Volatile private var app: Context? = null

    @Volatile private var spaceUp = false
    @Volatile private var turnDutyOn = false
    @Volatile private var want72 = false
    @Volatile private var want60 = false

    /**
     * 1.1.0: the hover duty test's Developer switch ([com.hayeco.flipspaces.core.spatial.HoverDutyTest]). Kept in memory
     * only, so it is off at every start of the app and the glasses are never left hovering by a saved setting.
     */
    @Volatile var hoverTestWanted = false
        private set
    @Volatile private var hoverTestApplied = false

    /** 1.1.0: the glasses were asked to hover, so the Space draws head locked (their anchor holds the picture). */
    val hoverHeadLocked: Boolean get() = link != null && commands.hover.headLocked

    /** The glasses' own 2D / 3D state as last read (10273), to tell Ultrawide from 3D; null with no link. */
    val stereoState: Int? get() = if (link != null) commands.stereo else null

    /** 1.2.8: the control link is open, so Pocket XR can switch the glasses' 2D / 3D itself (XREAL's only). */
    val linkOpen: Boolean get() = link != null

    /** Whether the glasses said they are in Ultrawide (the Aura), null with no answer: 3D reads as 2D for a moment after a change. */
    val ultrawideRead: Int? get() = if (link != null) commands.ultrawide else null

    /** A Steady mode change under way: true on, false off, null none. See [com.hayeco.flipspaces.core.spatial.SteadyMode]. */
    @Volatile private var steadyWant: Boolean? = null

    /**
     * 1.4.0: this Steady mode is the 6DoF kind (Settings' Steady mode in 6DoF, on by default on the Aura): Spatial Anchor goes on with
     * it, and stays on. Taken when Steady mode is turned on, kept until it is turned off.
     */
    @Volatile private var steadySixDof = false

    /** 1.4.1: Pocket XR sets the 6DoF hold itself (the Aura); false on the One series, where the user does in the glasses' menu. */
    @Volatile private var steadyAppAnchor = true

    private fun sixDofWanted(): Boolean = app?.let {
        val store = SpaceStore(it)
        val eye = com.hayeco.flipspaces.core.spatial.XrealEye.seen(store.model, GlassesUsbList.read(it))
        store.steadySixDof && com.hayeco.flipspaces.core.spatial.SteadyMode.sixDofOn(store.model, eye)
    } == true

    @Volatile private var linkOpenedMs = 0L

    /** The glasses on this link are ones whose menu settings Pocket XR reads. */
    @Volatile private var auraLink = false
    private const val SETTINGS_FRESH_MS = 2_000L
    private const val SPACE_WAIT_MS = 3_000L

    /** Spatial Anchor was checked on this link, for normal tracking. */
    private var anchorChecked = false

    /** The trackpad's key and the launcher's button: the change asked for, else what the glasses say. */
    val steadyOn: Boolean get() = steadyWant ?: (link != null && commands.ultrawide == 1)

    /** 1.4.3: Steady mode is on, or on its way, through a re-plug too (for PC VR, which needs 3D). */
    val steadyActive: Boolean get() = steadyWant == true || (steadyWant == null && (steadyHeld || (link != null && commands.ultrawide == 1)))

    /** 1.4.3: a Steady mode change is under way. */
    val steadyChanging: Boolean get() = steadyWant != null

    /**
     * The user turned Steady mode [on] or off with one of its controls ([from]: the trackpad's key, bar or Menu tile, the
     * launcher's button): their choice is saved for the next start ([SpaceStore.steadyRemembered]), then made as before.
     * Pocket XR's own changes (PC VR leaving it and coming back) call [steady] and are not saved.
     */
    fun userSteady(context: Context, on: Boolean, from: String) {
        SpaceStore(context).steadyRemembered = on
        Log.i(TAG, "Steady mode ${if (on) "on" else "off"} by the user ($from): remembered for the next start")
        // 1.6.65: the user's own press tries the wide picture again from a fresh watch.
        if (on) synchronized(lock) { notShown.userAsked() }
        steady(context, on)
    }

    /** The saved Steady mode choice was dealt with on this plug-in ([com.hayeco.flipspaces.core.spatial.SteadyRemember.settled]). */
    @Volatile private var rememberSettled = false

    /**
     * The control loop, each tick with the link open: Steady mode turned on once a plug-in when the user left it on
     * ([com.hayeco.flipspaces.core.spatial.SteadyRemember]), through [steady] as the user's button does. Nothing else is sent.
     */
    private fun rememberedSteady(now: Long) {
        if (rememberSettled) return
        val c = app ?: return
        val store = SpaceStore(c)
        val n = com.hayeco.flipspaces.core.spatial.SteadyRemember.Now(
            saved = store.steadyRemembered,
            offered = com.hayeco.flipspaces.core.spatial.SteadyMode.offeredOn(store.model),
            tried = rememberSettled,
            spaceUp = spaceUp,
            busy = steadyWant != null || steadyHeld || hoverTestWanted || SpaceSession.gameOwnsGlasses,
            steadyOn = steadyOn,
            readsSettings = auraLink,
            ultrawide = commands.ultrawide,
            sinceLinkMs = now - linkOpenedMs,
        )
        val turnOn = com.hayeco.flipspaces.core.spatial.SteadyRemember.turnOn(n)
        if (com.hayeco.flipspaces.core.spatial.SteadyRemember.settled(n)) rememberSettled = true
        // 1.6.65: the wide picture (3D or Ultrawide) did not come up on this phone in this run.
        if (turnOn && stereoGivenUp) {
            rememberSettled = true
            Log.i(TAG, "Steady mode was on when the user last used it, but not turned on: the glasses' wide picture did not come up on this phone in this run; its button tries again")
            return
        }
        if (turnOn) {
            Log.i(TAG, "Steady mode was on when the user last used it: turning it on again for ${store.model.label}")
            steady(c, true)
        }
    }

    fun steady(context: Context, on: Boolean) {
        app = context.applicationContext
        steadyWant = on
        // 1.6.38: the user's own change starts the late-Ultrawide watch over ([steadyOffMs]).
        lateUltrawideFixes = 0
        steadyOffMs = null
        // Coming in, the setting decides; going out, the kind it was decides, so a 6DoF Steady mode puts Spatial Anchor off.
        if (on) {
            steadySixDof = sixDofWanted()
            steadyAppAnchor = com.hayeco.flipspaces.core.spatial.SteadyMode.appAnchor(SpaceStore(context).model)
            if (steadySixDof && !steadyAppAnchor) Log.i(TAG, "Steady mode in 6DoF on ${SpaceStore(context).model.label} with the XREAL Eye: the user turns 6DoF on in the glasses' menu; Pocket XR leaves their anchor alone")
        }
        // The user's own change: a drop seen after this is the glasses' own.
        if (!on) steadyHeld = false
        // 1.6.29: Ultrawide is about to be turned on, as a put-back after a re-plug is: glasses that restart at it and
        // come back without it end Steady mode at the first re-plug, not after another restart.
        lastPutBackMs = if (on) SystemClock.elapsedRealtime() else null
        lastUltrawide = null
        steadyUsed = true
        auraLink = true
        steadyStartedMs = SystemClock.elapsedRealtime()
        stereoWant = null
        // Coming out, 3D is asked for again as on a new plug-in.
        if (!on) stereoAsked = false
        synchronized(lock) { commands.steadyStart() }
        Log.i(TAG, "Steady mode ${if (on) "on" else "off"}${if (steadySixDof) " (6DoF: the glasses' Spatial Anchor ${if (on) "on" else "off"})" else ""}")
        ensureLoop()
    }

    private fun auraOn(): Boolean = app?.let { com.hayeco.flipspaces.core.spatial.SteadyMode.managedOn(SpaceStore(it).model) } == true

    /** 1.3.3: Steady mode is on and done, so Ultrawide going off without Pocket XR asking is the glasses' button. */
    @Volatile private var steadyHeld = false
    private var lastUltrawide: Int? = null
    private var lastDropMs: Long? = null

    /**
     * 1.6.38 (Mike, 28 Nov 2026: "now i see nothing"; his log: Steady mode on, then off 1.4 s later from the trackpad.
     * The off was done at once, as Ultrawide still read 0; the on was taken 14 s later, after the display re-plugged,
     * and the glasses stayed in Ultrawide with Steady mode off, so the Space was drawn for a view they no longer showed):
     * when Steady mode was last turned off, and how many times Ultrawide was turned off again since.
     */
    private var steadyOffMs: Long? = null
    private var lateUltrawideFixes = 0
    private const val LATE_ULTRAWIDE_MS = 30_000L
    private const val LATE_ULTRAWIDE_FIXES = 2

    /**
     * 1.6.29: when Pocket XR last turned Ultrawide on (Steady mode on, or put back after a re-plug), until it holds on a
     * settled link ([com.hayeco.flipspaces.core.spatial.SteadyMode.replugLoop]).
     */
    private var lastPutBackMs: Long? = null

    /** Steady mode was used this run: other glasses then have their settings read too, so they come back from it properly. */
    @Volatile private var steadyUsed = false
    @Volatile private var steadyStartedMs = 0L
    private const val STEADY_GIVE_UP_MS = 25_000L

    /** Recentre in Ultrawide, render thread. */
    fun recenter() {
        if (link == null) return
        synchronized(lock) { commands.recenter() }
    }

    /** The Space's settings beat (every 0.5 s): whether a Space is up and the turn duty switch. */
    fun configure(context: Context, spaceUp: Boolean, turnDuty: Boolean, picture32by9: Boolean = false) {
        app = context.applicationContext
        if (this.turnDutyOn != turnDuty) Log.i(TAG, "lower persistence on turns: ${if (turnDuty) "on" else "off"}")
        this.spaceUp = spaceUp
        this.turnDutyOn = turnDuty
        if (spaceUp) {
            val nowMs = SystemClock.elapsedRealtime()
            // 1.4.3 (Mike, 10 November 2026: plugged in to 2D and the glasses' own anchor mode): a Space back after
            // [NEW_PLUG_MS] is a new plug-in, so what the last one gave up on is tried again. A 3D read back too soon had
            // counted as a refusal, and with it 3D was never asked for after the re-plug; the follow tries had run out too.
            // A new plug-in: a remembered Steady mode is looked at again too.
            if (nowMs - spaceSeenMs >= NEW_PLUG_MS) rememberSettled = false
            // 1.6.40 (Mike, 28 Nov 2026: back on USB in 2D, 3D asked for at once, then cleared here 0.1 s later and never
            // sent): an ask made since the Space was last up is this plug-in's own, and is kept.
            val askedNow = com.hayeco.flipspaces.core.spatial.GlassesOwnSwitch.askForThisPlug(stereoWant != null, stereoAskedMs, spaceSeenMs)
            if (nowMs - spaceSeenMs >= NEW_PLUG_MS && askedNow) {
                synchronized(lock) { commands.followReset() }
                Log.i(TAG, "a new plug-in: the ${if (stereoWant == true) "3D" else "2D"} ask made for it is kept")
            } else if (nowMs - spaceSeenMs >= NEW_PLUG_MS && (stereoRefused != null || stereoAsked)) {
                stereoRefused = null
                stereoWant = null
                stereoAsked = false
                synchronized(lock) { commands.followReset() }
                Log.i(TAG, "a new plug-in: 3D and follow are asked for again as needed")
            }
            spaceSeenMs = nowMs
            if (pictureWide != picture32by9) {
                pictureWide = picture32by9
                stereoReadWanted = true
                // A 32:9 picture is 3D or Ultrawide already: nothing more is asked of the glasses.
                if (picture32by9) {
                    // The link stays through the re-plug: 3D taken just now fell back to 2D when it closed (6 November 2026).
                    if (stereoWant == true) {
                        stereoHoldUntilMs = SystemClock.elapsedRealtime() + STEREO_HOLD_MS
                        stereoTookMs = SystemClock.elapsedRealtime()
                    }
                    stereoWant = null
                }
            }
        }
        if (wanted()) ensureLoop()
    }

    /** Each frame, render thread: the head's turn speed, for the turn duty. */
    fun frame(turnSpeedDegS: Float, nowMs: Long) {
        if (!turnDutyOn || link == null) return
        synchronized(lock) { commands.frame(turnSpeedDegS, nowMs) }
    }

    /**
     * 0.5.37: Immersive on dims the lenses' film to its darkest; off puts the level back (sent at once on the open link).
     * Unreleased: the wallpaper can want it too ([wallpaperDim]); the film stays dark while either does.
     */
    fun immersiveDim(on: Boolean) {
        immersiveDimWant = on
        if (link == null) {
            Log.i(TAG, "Immersive ${if (on) "on" else "off"}: no display control link, so the lenses' dimming stays as it is")
            return
        }
        applyDim(SystemClock.elapsedRealtime())
    }

    /**
     * Unreleased (users: the wallpapers look bland): a scene of Pocket XR's own covers the room, so the lenses' film goes
     * to its darkest while the Space is up and [on] holds ([com.hayeco.flipspaces.core.spatial.Wallpaper.Settings.darkens]),
     * and back to the glasses' own level when it ends. The link is held for it while the Space is up.
     */
    fun wallpaperDim(on: Boolean) {
        if (wallpaperDimWant == on) return
        wallpaperDimWant = on
        Log.i(TAG, "wallpaper ${if (on) "wants the lenses darkened" else "leaves the lenses as they are"}")
        if (link != null) applyDim(SystemClock.elapsedRealtime())
        if (wanted()) ensureLoop()
    }

    @Volatile private var immersiveDimWant = false
    @Volatile private var wallpaperDimWant = false

    /** The film's state as last sent on this link (false again on a new link). */
    @Volatile private var dimApplied = false

    /**
     * The film darkened or put back to match Immersive and the wallpaper. Not in a new link's first 2 s unless the
     * glasses' own level was read, so the level put back later is theirs and not a guess.
     */
    private fun applyDim(now: Long) {
        val want = immersiveDimWant || (spaceUp && wallpaperDimWant)
        if (want == dimApplied) return
        if (want && commands.ecLevel == null && now - linkOpenedMs < DIM_WAIT_MS) return
        synchronized(lock) { commands.immersiveDim(want) }
        dimApplied = want
    }
    private const val DIM_WAIT_MS = 2_000L

    /** The Developer card's "Try 3D at 72 Hz": done once the link is up and the glasses' EDID index is read. */
    fun request72(context: Context) {
        app = context.applicationContext
        want72 = true
        want60 = false
        Log.i(TAG, "3D at 72 Hz asked for on the Developer card")
        ensureLoop()
    }

    /** The Developer card's "Back to 60 Hz". */
    fun request60(context: Context) {
        app = context.applicationContext
        want72 = false
        want60 = true
        ensureLoop()
    }

    /** The glasses display's mode as Android offers it (a new display after the EDID change's re-plug). */
    fun displayMode(width: Int, height: Int, hz: Float) = synchronized(lock) {
        val now = SystemClock.elapsedRealtime()
        // 0.5.91: the glasses back in 2D soon after taking 3D, for the log (the One's case before the link was held).
        if (stereoTookMs != 0L && width < height * 3 && now - stereoTookMs < STEREO_HOLD_MS) {
            Log.i(TAG, "the glasses went back to 2D (${width}x$height at ${hz.toInt()} Hz) %.1f s after taking 3D side by side; the link was ${if (link != null) "open" else "closed"}".format(java.util.Locale.ROOT, (now - stereoTookMs) / 1000f))
            stereoTookMs = 0L
            stereoFellBackMs = now
        }
        commands.displayMode(width, height, hz, now)
    }

    /** 0.5.91: the control link for the Glasses report: open or not, and what the glasses last answered. */
    val reportLink: String get() = when {
        link != null -> "open"
        commands.serial != null -> "answered this run, closed now (the Space is not up)"
        openBackoffMs > 0 -> "not opened: the glasses did not answer (tried again every ${openBackoffMs / 1000} s)"
        else -> "not tried yet (it opens with the Space)"
    }
    /**
     * 1.1.9: the glasses' own panel duty as read when the link opened (10065, already read for Sharper turns), and whether
     * a duty of Pocket XR's own could be in it (the hover duty test or Sharper turns), for
     * [com.hayeco.flipspaces.core.spatial.GlassesSetup.anchorLikely]. Nothing new is sent for it.
     */
    val glassesDuty: Int? get() = commands.turnDuty.normal
    val dutyOurs: Boolean get() = hoverTestWanted || turnDutyOn || commands.turnDuty.lowered

    val reportSerial: String? get() = commands.serial
    val reportStereo: Int? get() = commands.stereo
    val reportEdid: Int? get() = commands.edid

    val statusLine: String get() = when {
        commands.at72 -> "3D at 72 Hz"
        commands.tryingSinceMs != null -> "trying 72 Hz"
        else -> "60 Hz (EDID index ${commands.edid ?: "not read"})"
    }

    // A 72 Hz try keeps the link through the display's re-plug (the Space ends and comes back), so its revert can go out.
    // 0.5.65: also while a 2D / 3D change waits, and once per run of the app for the factory calibration.
    // 0.5.91: and for [STEREO_HOLD_MS] after the glasses took a 2D / 3D change ([stereoHoldUntilMs]).
    // Unreleased: and while the wallpaper wants the lenses darkened.
    private fun wanted(): Boolean = ((spaceUp && (turnDutyOn || want72 || want60 || !calibrationRead || hoverTestWanted || pictureWide || wallpaperDimWant)) || stereoWant != null || steadyWant != null || commands.tryingSinceMs != null ||
        SystemClock.elapsedRealtime() < stereoHoldUntilMs) && !GlassesWarp.linkWanted

    /**
     * 0.5.91 (Mike's XREAL One, 30 October: it took 10274 = 1, came back as 3840 x 1080 at 60 Hz, and fell back to 2D
     * 1.5 s later; switched with its own buttons it stayed in 3D): the display re-plugs on a 2D / 3D change, the Space
     * ends with it, and the link closed then ("no longer wanted"). The One seems to drop a mode its link asked for
     * when that link goes, so the link is held through the re-plug until the Space is back.
     */
    @Volatile private var stereoHoldUntilMs = 0L

    /** 0.5.91: when the current 2D / 3D request was made; with no link for [STEREO_GIVE_UP_MS] it is dropped. */
    @Volatile private var stereoAskedMs = 0L

    /** 0.5.98: the link answered since the current 2D / 3D request, so the glasses have one and it is waited for. */
    @Volatile private var stereoLinkSeen = false
    private const val STEREO_GIVE_UP_MS = 30_000L

    /**
     * 0.5.91 (glasses with no control link): a link that does not open is tried again
     * after [openBackoffMs] (1 s, doubling to 30 s), not every 50 ms with a network scan each time.
     */
    @Volatile private var nextOpenMs = 0L
    @Volatile private var openBackoffMs = 0L
    private const val STEREO_HOLD_MS = 20_000L

    /** 0.5.91: when the glasses last took a 3D change asked for here, to say if they leave it by themselves soon after. */
    @Volatile private var stereoTookMs = 0L

    private fun ensureLoop() {
        if (loop?.isAlive == true) return
        loop = Thread({ run() }, "glasses-display").apply {
            isDaemon = true
            start()
        }
    }

    private fun run() {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val want = wanted()
            val l = link
            when {
                // 0.5.91: no link for 30 s: the 2D / 3D request goes (the Space's hint asks for the glasses' own button).
                // 0.5.98 (Mike, Aura: "it no longer boots into full sbs mode automatically"): only for glasses whose link
                // never answered since the request. The Aura's link goes during its own 3D re-plug and comes back after
                // more than 30 s; 0.5.91 gave up then and marked 3D refused, so it was never asked again that run.
                want && l == null && stereoWant != null && !stereoLinkSeen && now - stereoAskedMs > STEREO_GIVE_UP_MS -> {
                    Log.i(TAG, "no display control link for ${STEREO_GIVE_UP_MS / 1000} s: the ${if (stereoWant == true) "3D" else "2D"} request is dropped; the glasses' own button switches it")
                    stereoWant = null
                }
                want && l == null && !opening && now >= nextOpenMs -> {
                    opening = true
                    Thread({ open() }, "glasses-display-open").apply { isDaemon = true; start() }
                }
                !want && l != null -> {
                    // The glasses' own duty back before the link goes (the warp taking it, the Space ending, the switch off).
                    synchronized(lock) { commands.restoreAll() }
                    dimApplied = false
                    flush(l)
                    close(l, "no longer wanted")
                }
                l != null -> {
                    rememberedSteady(now)
                    applyDim(now)
                    synchronized(lock) {
                        if (stereoReadWanted) {
                            stereoReadWanted = false
                            commands.readStereo()
                            // Not just after a new link's own read: the first seconds are when the glasses have most to do.
                            if (auraLink && now - linkOpenedMs > SETTINGS_FRESH_MS) commands.readSettings()
                        }
                        // 1.4.2: no follow while Steady mode is held: a follow takes the Aura out of Ultrawide.
                        if (spaceUp && auraLink && !hoverTestWanted && steadyWant == null && !steadyHeld) commands.keepFollow(now)
                        // Spatial Anchor hurts head tracking, so it goes off once per link. Only the Aura reads it.
                        // 1.4.0: not while Steady mode holds in 6DoF: there the glasses' Spatial Anchor is what holds the
                        // canvas, and a re-plug (Ultrawide, the screen size) opens a new link. So it waits for the Ultrawide
                        // read too, and leaves Spatial Anchor on in Ultrawide with Steady mode in 6DoF set.
                        if (!anchorChecked && commands.spatialAnchor != null && commands.ultrawide != null) {
                            anchorChecked = true
                            val sixDofHold = (steadySixDof && steadyHeld) || (commands.ultrawide == 1 && sixDofWanted())
                            // Unreleased: with Head tracking off the anchor is the user's 6DoF in the normal Space, so it stays.
                            val headTracking = app?.let { SpaceStore(it).headTracking } != false
                            if (com.hayeco.flipspaces.core.spatial.SteadyMode.anchorAutoOff(commands.spatialAnchor, steadyWant != null, auraOn(), sixDofHold, headTracking)) commands.spatialAnchorOff()
                            else if (commands.spatialAnchor == 1 && sixDofHold) Log.i(TAG, "Spatial Anchor left on: Steady mode in 6DoF holds the canvas")
                            else if (commands.spatialAnchor == 1 && !headTracking && auraOn()) Log.i(TAG, "Spatial Anchor left on: Head tracking is off, so the glasses' anchor holds the Space (6DoF)")
                        }
                        steadyWant?.let { on ->
                            val step = commands.steady(on, now, steadySixDof, steadyAppAnchor)
                            // 1.6.65: Ultrawide is watched until the glasses show it, as a 3D ask is.
                            if (on && step == com.hayeco.flipspaces.core.spatial.SteadyMode.Step.ULTRAWIDE_ON) notShown.sent(now, com.hayeco.flipspaces.core.spatial.StereoNotShown.Ask.ULTRAWIDE)
                            if (step ==com.hayeco.flipspaces.core.spatial.SteadyMode.Step.DONE) {
                                steadyWant = null
                                steadyHeld = on
                                // 1.4.1: on the One series the user turns the glasses' 6DoF on and off; the glasses say when.
                                if (steadySixDof && !steadyAppAnchor) GlassesNotice.post(if (on) com.hayeco.flipspaces.core.spatial.SteadyMode.TURN_ON_6DOF else com.hayeco.flipspaces.core.spatial.SteadyMode.TURN_OFF_6DOF, 10_000L)
                                if (!on) steadySixDof = false
                                if (on) steadyOffMs = null else if (steadyOffMs == null || lateUltrawideFixes == 0) steadyOffMs = now
                                Log.i(TAG, "Steady mode ${if (on) "on" else "off"}: done (Ultrawide ${commands.ultrawide}, screen size ${commands.screenSize}, Spatial Anchor ${commands.spatialAnchor})")
                            } else if (commands.stillTries > GlassesDisplayCommands.STILL_TRIES || now - steadyStartedMs > STEADY_GIVE_UP_MS) {
                                steadyWant = null
                                steadyHeld = false
                                if (!on) steadySixDof = false
                                // Back to the usual view on glasses that would not go.
                                stereoAsked = false
                                if (on) app?.let { requestStereo(it, true) }
                                Log.i(TAG, "Steady mode ${if (on) "on" else "off"}: gave up at step $step")
                            }
                        }
                        // 1.3.3: Ultrawide went off without Pocket XR asking (the glasses' button pressed twice): back in once, and
                        // out properly if it happens again soon ([com.hayeco.flipspaces.core.spatial.SteadyMode.dropped]).
                        val uw = commands.ultrawide
                        if (steadyWant == null && steadyHeld && lastUltrawide == 1 && uw == 0) {
                            val what = com.hayeco.flipspaces.core.spatial.SteadyMode.dropped(now, lastDropMs, linkOpenedMs)
                            // 1.4.2: a re-plug is not the user's button, so it does not count toward leaving.
                            if (what != com.hayeco.flipspaces.core.spatial.SteadyMode.Dropped.REPLUG) lastDropMs = now
                            steadyStartedMs = SystemClock.elapsedRealtime()
                            commands.steadyStart()
                            if (what == com.hayeco.flipspaces.core.spatial.SteadyMode.Dropped.REPLUG &&
                                com.hayeco.flipspaces.core.spatial.SteadyMode.replugLoop(now, lastPutBackMs)) {
                                // 1.6.29: Ultrawide makes these glasses restart and come back without it: stop asking, and
                                // forget it for the next start, so the glasses stay connected.
                                val since = lastPutBackMs?.let { (now - it) / 1000 }
                                lastPutBackMs = null
                                steadyWant = null
                                steadyHeld = false
                                steadySixDof = false
                                stereoAsked = false
                                // The glasses are left as they came back; 3D is asked for again at the next plug-in.
                                app?.let { SpaceStore(it).steadyRemembered = false }
                                GlassesNotice.post(com.hayeco.flipspaces.core.spatial.SteadyMode.NOT_KEPT, 12_000L)
                                Log.i(TAG, "Steady mode: the glasses came back from a re-plug without Ultrawide, ${since} s after Pocket XR last turned it on; they restart when it is turned on, so Steady mode ends and is not remembered")
                            } else if (what == com.hayeco.flipspaces.core.spatial.SteadyMode.Dropped.REPLUG) {
                                steadyWant = true
                                lastPutBackMs = now
                                Log.i(TAG, "Steady mode: the glasses came back from a re-plug without Ultrawide; putting Steady mode back")
                            } else if (what == com.hayeco.flipspaces.core.spatial.SteadyMode.Dropped.BACK_IN) {
                                steadyWant = true
                                Log.i(TAG, "Steady mode: the glasses left Ultrawide by themselves (their button?); putting it back")
                            } else {
                                steadyWant = false
                                steadyHeld = false
                                stereoWant = null
                                stereoAsked = false
                                // The user's own way out (their button twice), so it is remembered like the trackpad's key.
                                app?.let { SpaceStore(it).steadyRemembered = false }
                                Log.i(TAG, "Steady mode: the glasses left Ultrawide again within ${com.hayeco.flipspaces.core.spatial.SteadyMode.SECOND_DROP_MS / 1000} s; ending Steady mode properly")
                            }
                        }
                        // 1.6.38: Ultrawide came on soon after Steady mode was turned off: the turn on, sent just before, was
                        // taken late. Off again, at most twice, so the glasses' own Ultrawide (their button) is left alone after.
                        val offAt = steadyOffMs
                        if (steadyWant == null && !steadyHeld && offAt != null && uw == 1 && lastUltrawide != 1) {
                            if (now - offAt < LATE_ULTRAWIDE_MS && lateUltrawideFixes < LATE_ULTRAWIDE_FIXES) {
                                lateUltrawideFixes++
                                steadyWant = false
                                steadyStartedMs = SystemClock.elapsedRealtime()
                                commands.steadyStart()
                                Log.i(TAG, "Steady mode: the glasses went into Ultrawide ${(now - offAt) / 1000} s after Steady mode was turned off (the turn on was taken late): turning it off again ($lateUltrawideFixes of $LATE_ULTRAWIDE_FIXES)")
                            } else {
                                steadyOffMs = null
                            }
                        }
                        if (uw != null) lastUltrawide = uw
                        // 1.6.29: Ultrawide held on a settled link, so the last put-back worked.
                        if (lastPutBackMs != null && steadyHeld && uw == 1 && now - linkOpenedMs >= com.hayeco.flipspaces.core.spatial.SteadyMode.REPLUG_MS) lastPutBackMs = null
                        // 1.1.0: the hover duty test follows its switch (off puts the glasses back in follow).
                        if (hoverTestApplied != hoverTestWanted) {
                            hoverTestApplied = hoverTestWanted
                            commands.hoverTest(hoverTestWanted, now)
                        }
                        commands.tick(now)
                        if (want72 && commands.edid != null) {
                            want72 = false
                            commands.try72(now)
                        }
                        if (want60) {
                            want60 = false
                            if (!commands.back60()) Log.i(TAG, "back to 60 Hz: nothing to do, 72 Hz was not set")
                        }
                        // 0.5.65: the 2D / 3D change, once the state is read; done when the glasses answer with it.
                        // Follow goes first: asked after 3D, it was answered but the glasses stayed in hover and windows moved twice.
                        // 1.6.64: a 3D ask the glasses display never came back from, with this link still open.
                        stereoVerdict(notShown.tick(now, linkOpen = true), sendFlat = true)
                        val spaceUnknown = spaceUp && auraLink && (commands.followNeeded || commands.followSettling(now) || (commands.ultrawide == null && now - linkOpenedMs < SPACE_WAIT_MS))
                        stereoWant?.takeUnless { commands.spaceSettling || spaceUnknown }?.let { sbs ->
                            if (!stereoFresh) {
                                stereoFresh = true
                                commands.readStereo()
                            }
                            val now3d = commands.stereo
                            when {
                                now3d == null -> Unit
                                (now3d == 1) == sbs -> {
                                    stereoWant = null
                                    stereoHoldUntilMs = now + STEREO_HOLD_MS
                                    if (sbs) stereoTookMs = now
                                    Log.i(TAG, "the glasses are in ${if (sbs) "3D side by side" else "2D"} (state $now3d); the link is held ${STEREO_HOLD_MS / 1000} s through the display's re-plug")
                                }
                                stereoTries >= STEREO_TRIES -> {
                                    stereoWant = null
                                    stereoRefused = sbs
                                    Log.i(TAG, "the glasses stayed in state $now3d after $STEREO_TRIES asks; not asking again until the view changes")
                                }
                                else -> if (commands.setStereo(sbs, now)) {
                                    stereoTries++
                                    stereoSentMs = now
                                    if (sbs) notShown.sent(now)
                                }
                            }
                        }
                    }
                    flush(l)
                }
                !want && l == null && !opening -> {
                    loop = null
                    return
                }
            }
            try {
                Thread.sleep(TICK_MS)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun flush(l: GlassesNetwork.Duplex) {
        while (true) {
            val b = outbox.poll() ?: return
            try {
                l.write(b)
            } catch (e: Exception) {
                close(l, "write failed: ${e.javaClass.simpleName}: ${e.message}")
                return
            }
        }
    }

    private fun open() {
        var (opened, how, _) = GlassesWarp.openControl(app)
        val context = app
        if (opened == null && !ethernetTried && context != null && !SpaceStore(context).headTracking) {
            ethernetTried = true
            Log.i(TAG, "display control link not opened ($how) and head tracking is off: bringing up the glasses' USB Ethernet for the link")
            val outcome = GlassesEthernetLink.bringUp(context) {}
            Log.i(TAG, "USB Ethernet for the display control link: $outcome")
            // NOT_REACHED too: on his phone (30 November) the bring-up's probe said no on eth0, and the shell helper's
            // route there opened the link a second later.
            if (outcome == GlassesEthernetLink.Outcome.REACHED || outcome == GlassesEthernetLink.Outcome.NOT_REACHED) {
                val again = GlassesWarp.openControl(context)
                opened = again.first
                how = again.second
            }
        }
        opening = false
        if (opened == null) {
            openBackoffMs = (openBackoffMs * 2).coerceIn(1000L, 30_000L)
            nextOpenMs = SystemClock.elapsedRealtime() + openBackoffMs
            Log.i(TAG, "display control link not opened: $how; tried again in ${openBackoffMs / 1000} s")
            return
        }
        openBackoffMs = 0L
        if (stereoWant != null) stereoLinkSeen = true
        if (!wanted()) {
            runCatching { opened.close() }
            return
        }
        link = opened
        linkOpenedMs = SystemClock.elapsedRealtime()
        auraLink = auraOn() || steadyUsed
        Log.i(TAG, "display control link open ($how)")
        synchronized(lock) {
            commands.linkOpened(menuSettings = auraLink)
            // 1.4.3 (Mike, 10 November 2026: plugged in and the glasses were in their own anchor mode, in 3D): hover left from
            // Steady mode was not taken back by three follows while the glasses were still switching, and later links never
            // tried again, as the tries were only reset by a new plug-in's 3D ask. Each link gets its tries; follow is still
            // never sent in Ultrawide or while Steady mode is held.
            commands.followReset()
        }
        read(opened)
    }

    private fun read(l: GlassesNetwork.Duplex) {
        val framer = ControlFramer()
        val buf = ByteArray(4096)
        try {
            while (link === l) {
                val n = l.read(buf)
                if (n < 0) break
                if (n == 0) continue
                val msgs = framer.append(buf, n)
                if (msgs.isNotEmpty()) lastAnswerMs = SystemClock.elapsedRealtime()
                synchronized(lock) { msgs.forEach { commands.received(it) } }
            }
        } catch (e: Exception) {
            Log.i(TAG, "display control link read ended: ${e.javaClass.simpleName}: ${e.message}")
        }
        close(l, "read ended")
    }

    private fun close(l: GlassesNetwork.Duplex, why: String) {
        if (link === l) {
            link = null
            outbox.clear()
            Log.i(TAG, "display control link closed ($why)")
            // 1.1.0: a hover duty test ends with its link (the glasses drop the link's modes; a replug resets them), and
            // starts again on the next link while its switch is on.
            synchronized(lock) { commands.hover.stop() }
            hoverTestApplied = false
            anchorChecked = false
            dimApplied = false
        }
        runCatching { l.close() }
    }
}

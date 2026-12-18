package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText

/**
 * 1.6.64 (Josh, 4 Dec 2026, Galaxy S23+ on Android 17 with an XREAL Aura, his log): Pocket XR's 3D ask (10274 = 1) was
 * taken, the glasses display went away for its 3D re-plug, and Android never showed the 3840x1080 display. The glasses
 * stayed black with the control link still open (it read "3D, state 1" 10 s later) until he pulled the cable. On the
 * re-plug the 3D display came for 0.3 to 0.5 s, the glasses went back to 2D, and the Space asked for 3D again. Each pull
 * of the cable counted as a new plug-in, so that went on for 50 minutes.
 *
 * This watches each 3D ask Pocket XR sends until the glasses keep a 3D display for [KEEP_MS]. Nothing shown for
 * [NO_SHOW_MS] with the link open means 3D does not come up on this phone, so Pocket XR gives up at once and sends 2D
 * back. A 2D display after the ask (3D taken and dropped) counts as a drop; [DROPS] drops in a row give up too. A pulled
 * cable does not end the watch, as that is how Josh got the glasses back each time. The user's own 3D press starts over.
 *
 * 1.6.65 (Josh again, 5 Dec 2026, his 1.6.64 log): the Aura's Ultrawide, which Steady mode turns on, is the same 3840x1080
 * picture, and his S23+ dropped it the same way. Ultrawide on at 20:32:19.893, the display gone 0.16 s later and nothing
 * shown again until he pulled the cable; at 20:46:14.725 Steady mode was put back after a re-plug and the display went
 * 0.2 s later. So Ultrawide on is watched too ([Ask.ULTRAWIDE]), and the app turns Steady mode off when it gives up.
 */
class StereoNotShown {
    enum class Verdict { NONE, KEPT, DROPPED, GIVE_UP }

    /** What the watched ask turned on: 3D side by side, or Ultrawide (Steady mode). Both are a 3840x1080 picture. */
    enum class Ask { STEREO, ULTRAWIDE }

    /** The kind of the last ask watched, kept after its verdict so the app knows what to undo. */
    var ask: Ask = Ask.STEREO
        private set

    /** When the 3D ask under watch was first sent; null when none is watched. */
    private var askedMs: Long? = null
    private var shown3dMs: Long? = null
    private var goneMs: Long? = null

    /** 3D asks in a row the glasses did not keep. */
    var drops = 0
        private set

    val watching: Boolean get() = askedMs != null

    /**
     * Pocket XR sent 3D side by side, or Ultrawide ([what]). A send again for the same ask (a retry) keeps the first time.
     * Ultrawide sent while a 3D ask is watched takes the watch over: Steady mode leaves 3D on its way to Ultrawide.
     */
    fun sent(nowMs: Long, what: Ask = Ask.STEREO) {
        if (what == Ask.ULTRAWIDE) ask = what
        if (askedMs != null) return
        ask = what
        askedMs = nowMs
        shown3dMs = null
        goneMs = null
    }

    /** The glasses display came up, 3D side by side ([sbs]) or 2D. */
    fun displayUp(nowMs: Long, sbs: Boolean): Verdict {
        if (askedMs == null) return Verdict.NONE
        goneMs = null
        if (sbs) {
            shown3dMs = nowMs
            return Verdict.NONE
        }
        return drop()
    }

    /** The glasses display went away (a mode re-plug, or the cable pulled). */
    fun displayGone(nowMs: Long): Verdict {
        if (askedMs == null) return Verdict.NONE
        val shown = shown3dMs
        if (shown != null && nowMs - shown >= KEEP_MS) return kept()
        shown3dMs = null
        goneMs = nowMs
        return Verdict.NONE
    }

    /** The control loop's tick: a 3D display held long enough, or nothing shown for too long with the link open. */
    fun tick(nowMs: Long, linkOpen: Boolean): Verdict {
        if (askedMs == null) return Verdict.NONE
        val shown = shown3dMs
        if (shown != null && nowMs - shown >= KEEP_MS) return kept()
        val gone = goneMs
        if (shown == null && gone != null && linkOpen && nowMs - gone >= NO_SHOW_MS) {
            drops = DROPS
            stop()
            return Verdict.GIVE_UP
        }
        return Verdict.NONE
    }

    /** The user asked for 3D themselves (the launcher's 3D button, Side by side 3D): a fresh start. */
    fun userAsked() {
        drops = 0
        stop()
    }

    private fun drop(): Verdict {
        drops++
        stop()
        return if (drops >= DROPS) Verdict.GIVE_UP else Verdict.DROPPED
    }

    private fun kept(): Verdict {
        drops = 0
        stop()
        return Verdict.KEPT
    }

    private fun stop() {
        askedMs = null
        shown3dMs = null
        goneMs = null
    }

    companion object {
        /** A 3D display that stays this long was kept. Josh's came for 0.3 to 0.5 s. */
        const val KEEP_MS = 3_000L

        /**
         * No glasses display this long after the 3D re-plug, with the link open: 3D does not come up on this phone. Mike's
         * Aura on the Flip 7 shows the 3D display about 2.2 s after the 2D one goes; Josh's never came without a re-plug.
         */
        const val NO_SHOW_MS = 8_000L

        /**
         * 3D taken and dropped this many times in a row. One more than the two asks again a plug-in that the app's
         * GlassesDisplayControl allows, so glasses that drop 3D once or twice by themselves (Mike's Aura, 6 November 2026)
         * are still asked as before.
         */
        const val DROPS = 3

        val NOT_SHOWN: String get() = UiText.get(
            "spatial_3d_not_shown",
            "The glasses' 3D picture does not come up on this phone, so Pocket XR stays in 2D. The 3D button in the launcher tries again",
        )

        /** 1.6.65: Ultrawide, Steady mode's picture, did not come up. */
        val STEADY_NOT_SHOWN: String get() = UiText.get(
            "spatial_steady_not_shown",
            "The glasses' wide picture for Steady mode does not come up on this phone, so Steady mode is off. Its button tries again",
        )

        /**
         * Josh, 5 Dec 2026 (Galaxy S23+ with an XREAL Aura, One UI 9): One UI caps Samsung DeX at 1920x1080 on an external
         * display, so the glasses' 3840x1080 picture never came up; Good Lock's MultiStar, "High resolutions for external
         * display", fixed it for him. Added to the two notices above on Samsung phones.
         */
        val SAMSUNG_HINT: String get() = UiText.get(
            "spatial_wide_samsung_hint",
            "On a Samsung phone, turning on High resolutions for external display in Good Lock's MultiStar can fix this",
        )

        /** [NOT_SHOWN], with [SAMSUNG_HINT] on a Samsung phone. */
        fun notShownText(samsung: Boolean): String = withHint(NOT_SHOWN, samsung)

        /** [STEADY_NOT_SHOWN], with [SAMSUNG_HINT] on a Samsung phone. */
        fun steadyNotShownText(samsung: Boolean): String = withHint(STEADY_NOT_SHOWN, samsung)

        private fun withHint(text: String, samsung: Boolean) = if (samsung) "$text. $SAMSUNG_HINT" else text
    }
}

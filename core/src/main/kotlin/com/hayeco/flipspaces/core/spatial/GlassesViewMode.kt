package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText
import java.util.Locale

/**
 * 0.5.14, Mike's decision: the Space starts in side by side 3D (3840 x 1080 at
 * 60 Hz), with 2D (1920 x 1080 at 120 Hz) one switch away and
 * remembered.
 */
enum class GlassesView(val label: String, val short: String) {
    SBS_3D("3D side by side", "3D"),
    FLAT_2D("2D", "2D"),
    ;

    fun toggled(): GlassesView = if (this == SBS_3D) FLAT_2D else SBS_3D

    companion object {
        val DEFAULT = SBS_3D

        fun parse(name: String?): GlassesView = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * What the Space does for a [GlassesView] with the modes Android offers on the glasses display.
 *
 * [modeIndex]: the mode to ask for (preferredDisplayModeId), an index into the offered modes; null
 * when there is nothing to ask. [draws]: how the surface is split. [sameForBothEyes]: side by side
 * with no eye separation (2D wanted while Android offers only the 3D mode). [needsGlasses]: what only
 * the glasses' own control can change (Pocket XR sends nothing to the glasses); null when the view
 * is what was wanted.
 */
data class ViewPlan(
    val wanted: GlassesView,
    val modeIndex: Int?,
    val draws: StereoMode,
    val sameForBothEyes: Boolean,
    val needsGlasses: String?,
    val line: String,
    /** 1.2.8: the wide mode is drawn as one 32:9 canvas ([WideCanvas]), not two eyes. */
    val canvas: Boolean = false,
) {
    /** True when the glasses show what was wanted. */
    val met: Boolean get() = needsGlasses == null

    /** 1.6.40: each eye gets its own picture, what the launcher's 3D button shows as On. */
    val eyesApart: Boolean get() = draws == StereoMode.SIDE_BY_SIDE && !sameForBothEyes && !canvas
}

/**
 * 1.6.40 (Mike, 28 Nov 2026, XREAL Aura: "I cannot enable 3D mode in Pocket XR nor my glasses"; his log): two rules for
 * glasses whose 2D / 3D Pocket XR switches over their control link.
 */
object GlassesOwnSwitch {
    /** As [com.hayeco.flipspaces.spatial.GlassesDisplayControl]'s: a Space gone this long is a new plug-in. */
    const val NEW_PLUG_MS = 10_000L

    /** Pocket XR's own 2D / 3D ask can re-plug the display this long after it is sent (the link is held as long). */
    const val OWN_ASK_MS = 20_000L

    /**
     * The glasses came up in 3D on a display re-plug that Pocket XR did not cause, so their own 3D switch was used: the
     * Space was up moments ago ([spaceSeenMs]), the glasses never left USB since ([usbUnpluggedMs]), Pocket XR sent no
     * 2D / 3D change in [OWN_ASK_MS] ([stereoSentMs]) and nothing of its own is under way ([busy]: Steady mode, a pending
     * ask). In his log the Space wanted 2D, and sent 2D back 0.1 s after he pressed the glasses' own 3D switch.
     */
    fun likely(nowMs: Long, spaceSeenMs: Long, usbUnpluggedMs: Long, stereoSentMs: Long, busy: Boolean): Boolean =
        !busy && nowMs - spaceSeenMs < NEW_PLUG_MS && usbUnpluggedMs < spaceSeenMs && nowMs - stereoSentMs > OWN_ASK_MS

    /**
     * Whether a 2D / 3D ask made at [askedMs] is for the plug-in now starting, with the Space last up at [spaceSeenMs]. In
     * his log the glasses came back on USB in 2D, 3D was asked for at once, and the new plug-in's reset 0.1 s later
     * cleared that ask, so 3D was never sent.
     */
    fun askForThisPlug(pending: Boolean, askedMs: Long, spaceSeenMs: Long): Boolean = pending && askedMs > spaceSeenMs
}

object ViewModeChoice {
    private fun fmt(m: Triple<Int, Int, Float>) = "${m.first}x${m.second}@%.0f".format(Locale.ROOT, m.third)

    /**
     * 1.6.29 (Crr66, VITURE Luma XR in its own 3D mode: Android offered 3840x1080 and 640x480, and the Space asked for
     * 640x480 as "2D"): a mode narrower than this is a fallback every display lists, not the glasses' picture.
     */
    const val FLAT_MIN_WIDTH = 1280

    /** The flat mode to ask for: the widest mode that is not side by side, at its highest refresh. */
    fun pickFlatMode(modes: List<Triple<Int, Int, Float>>): Int? =
        modes.withIndex().filter { !StereoLayout.isSbsMode(it.value.first, it.value.second) && it.value.first >= FLAT_MIN_WIDTH }
            .maxWithOrNull(compareBy<IndexedValue<Triple<Int, Int, Float>>> { it.value.first }.thenBy { it.value.third })?.index

    /**
     * 1.6.29 (Crr66: "could you autodetect when I switch the mode in the glasses (display reconnects!) and then apply the
     * proper mode on your own?"): on glasses only their own menu switches ([glassesMenuOnly]), the view follows what
     * they offer. Only a side by side mode (no flat one) means their 3D is on; only a flat mode means it is off. A wide
     * mode the glasses said is their ultrawide ([WideKind.CANVAS]) is not 3D. Null: the view stays as it is.
     */
    fun followGlasses(view: GlassesView, modes: List<Triple<Int, Int, Float>>, wide: WideKind, glassesMenuOnly: Boolean): GlassesView? {
        if (!glassesMenuOnly) return null
        val sbs = StereoLayout.pickSbsMode(modes)
        val flat = pickFlatMode(modes)
        return when {
            view == GlassesView.FLAT_2D && sbs != null && flat == null && wide != WideKind.CANVAS -> GlassesView.SBS_3D
            view == GlassesView.SBS_3D && sbs == null && flat != null -> GlassesView.FLAT_2D
            else -> null
        }
    }

    /**
     * Bridge test 3 (Crr66, VITURE Luma XR, 1 Dec 2026: "3D button switches the glasses ON, but not OFF"): what to ask
     * glasses that Pocket XR switches through the Glasses Bridge, from what they offer now. They offer one mode at a time
     * (2D 1920x1080 or 1920x1200; 3D only 3840x1080), so [plan] read a 2D view on their 3D mode as one wide canvas and
     * asked them nothing. True: ask for 3D (the view is 3D and they offer only a flat mode); false: ask for 2D (the view
     * is 2D and they offer only side by side); null: they already show the view.
     */
    fun bridgeAsk(view: GlassesView, modes: List<Triple<Int, Int, Float>>): Boolean? {
        val sbs = StereoLayout.pickSbsMode(modes)
        val flat = pickFlatMode(modes)
        return when {
            view == GlassesView.SBS_3D && sbs == null && flat != null -> true
            view == GlassesView.FLAT_2D && sbs != null && flat == null -> false
            else -> null
        }
    }

    /**
     * 1.6.40: XREAL glasses switched to 3D with their own switch ([GlassesOwnSwitch.likely]) while the view is 2D: the view
     * follows to 3D, so Pocket XR does not switch them back. Only towards 3D: a drop back to 2D is often the glasses' own
     * doing just after taking 3D, and is asked again elsewhere.
     */
    fun followOwnSwitch(view: GlassesView, modes: List<Triple<Int, Int, Float>>, ownSwitch: Boolean): GlassesView? =
        if (ownSwitch && view == GlassesView.FLAT_2D && StereoLayout.pickSbsMode(modes) != null && pickFlatMode(modes) == null) GlassesView.SBS_3D else null

    /**
     * 1.6.40 (Mike's log: the Space wanted 3D, the glasses showed 2D, and the launcher's 3D button turned the view to 2D):
     * the button works from what the glasses show ([current]), not from the view wanted. Off means turn 3D on.
     */
    fun afterPress(current: ViewPlan?, view: GlassesView): GlassesView =
        if (current?.eyesApart ?: (view == GlassesView.SBS_3D)) GlassesView.FLAT_2D else GlassesView.SBS_3D

    /**
     * The plan for [wanted] given Android's [modes] (width, height, Hz). Only these modes are
     * asked for: switching the glasses themselves between 2D and 3D needs their control channel
     * (EDID index 5), which Pocket XR does not use without Mike's approval.
     */
    fun plan(
        wanted: GlassesView,
        modes: List<Triple<Int, Int, Float>>,
        fastestAllowed: Boolean = true,
        // 1.2.8 (Discussion #24): what the wide mode is on these glasses ([WideCanvas.kind]), and whether only their own
        // menu can switch them to 3D (every glasses but XREAL's with the control link).
        wide: WideKind = WideKind.SIDE_BY_SIDE,
        glassesMenuOnly: Boolean = false,
    ): ViewPlan {
        val sbs = StereoLayout.pickSbsMode(modes)
        val flat = pickFlatMode(modes)
        val all = modes.joinToString { fmt(it) }
        val turnOn3d = if (glassesMenuOnly) DepthPress.GLASSES_MENU else UiText.get("spatial_view_turn_on_3d", "Turn on the glasses' 3D mode (Full SBS) for 3D")
        // Thermal limits keep the rate Android picked: ask only for the size, at the slowest rate offered there.
        fun atSize(i: Int?): Int? = i?.let { pick ->
            if (fastestAllowed) pick else modes.withIndex().filter { it.value.first == modes[pick].first && it.value.second == modes[pick].second }.minByOrNull { it.value.third }!!.index
        }
        return when (wanted) {
            GlassesView.SBS_3D -> if (sbs != null && wide == WideKind.CANVAS) {
                // The glasses said their wide mode is one canvas: two eyes drawn on it would show as two pictures.
                ViewPlan(
                    wanted, atSize(sbs), StereoMode.MONO, false, turnOn3d,
                    "view: 3D side by side wanted, but the glasses' ${fmt(modes[atSize(sbs)!!])} is their ultrawide mode (${wide.label}): one wide canvas until 3D is on in their own menu (modes $all)",
                    canvas = true,
                )
            } else if (sbs != null) {
                ViewPlan(wanted, atSize(sbs), StereoMode.SIDE_BY_SIDE, false, null, "view: 3D side by side at ${fmt(modes[atSize(sbs)!!])}, one half per eye (modes $all)")
            } else {
                ViewPlan(
                    wanted, atSize(flat), StereoMode.MONO, false,
                    turnOn3d,
                    "view: 3D side by side wanted, but Android offers no 3840x1080 mode on the glasses now (modes $all): the glasses are in their 2D mode, " +
                        "and only their own 3D switch (or the control channel, not used) changes that; one picture for both eyes" + (flat?.let { " at ${fmt(modes[atSize(it)!!])}" } ?: ""),
                )
            }
            GlassesView.FLAT_2D -> if (flat != null) {
                ViewPlan(wanted, atSize(flat), StereoMode.MONO, false, null, "view: 2D at ${fmt(modes[atSize(flat)!!])}, one picture for both eyes (modes $all)")
            } else if (sbs != null && wide != WideKind.SIDE_BY_SIDE) {
                // 1.2.8: glasses that are not XREAL's show their 3840 x 1080 as one 32:9 screen unless they said 3D.
                ViewPlan(wanted, atSize(sbs), StereoMode.MONO, false, null, "view: 2D on the glasses' wide mode at ${fmt(modes[atSize(sbs)!!])}: one wide canvas (${wide.label}) (modes $all)", canvas = true)
            } else {
                ViewPlan(
                    wanted, atSize(sbs), if (sbs != null) StereoMode.SIDE_BY_SIDE else StereoMode.MONO, sbs != null,
                    UiText.get("spatial_view_turn_off_3d", "Turn off the glasses' 3D mode for 2D at 120 Hz"),
                    "view: 2D wanted, but Android offers only the side by side mode now (modes $all): the same picture goes to both halves" +
                        (sbs?.let { " at ${fmt(modes[atSize(it)!!])}" } ?: "") + " until the glasses' own 3D mode is off",
                )
            }
        }
    }

    /**
     * The eyes to draw for [plan] on a [width] by [height] surface. The split follows the surface
     * (a 3840 x 1080 surface is side by side even before the plan knows); 2D on a side by side
     * surface puts the same picture in both halves.
     */
    fun eyes(plan: ViewPlan?, width: Int, height: Int, ipdMm: Float): List<EyeView> {
        val sbsSurface = StereoLayout.isSbsMode(width, height)
        // 1.2.8: a plan that draws one picture on a wide surface is one wide canvas ([WideCanvas]), not two halves.
        if (!sbsSurface || plan?.canvas == true) {
            return StereoLayout.eyes(StereoMode.MONO, width, height, ipdMm)
        }
        val same = plan?.wanted == GlassesView.FLAT_2D
        val eyes = StereoLayout.eyes(StereoMode.SIDE_BY_SIDE, width, height, ipdMm)
        return if (same) eyes.map { it.copy(offset = Vec3.ZERO) } else eyes
    }
}

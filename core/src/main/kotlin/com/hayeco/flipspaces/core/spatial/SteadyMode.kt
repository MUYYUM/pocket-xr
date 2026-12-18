package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText

/**
 * Steady mode, a key on the trackpad and a button in the launcher: one button for what the user otherwise sets in the glasses' menu each time. On is
 * Spatial Anchor off, Ultrawide on and the largest screen size Ultrawide offers. Off is Ultrawide off, then 3D as usual.
 * Each screen size belongs to its mode, so nothing has to be put back: 2D and 3D keep their own.
 *
 * 1.4.0 (docs/6DOF-PLAN.md): Steady mode in 6DoF, for the XREAL Aura. Its Spatial Anchor tracks the head's position as
 * well as its turn, and holds Pocket XR's Ultrawide canvas in place in the room (Mike, 10 November 2026; 3D side by
 * side stops it). So on is 2D, Ultrawide on and the largest screen size, then Spatial Anchor **on**, last. Off puts
 * Spatial Anchor off first, so normal tracking is not moved twice, then Ultrawide off.
 */
object SteadyMode {
    enum class Step { WAIT, ANCHOR_OFF, ANCHOR_ON, LEAVE_3D, ULTRAWIDE_ON, SCREEN_MAX, ULTRAWIDE_OFF, DONE }

    /** The glasses' answers, null until read on this link. */
    data class Glasses(
        val stereo: Int? = null,
        val ultrawide: Int? = null,
        val anchor: Int? = null,
        val screenSize: Float? = null,
        val screenSizeMax: Float? = null,
    )

    /**
     * The one thing to do next. Ultrawide can only be turned on from 2D. With [sixDof] the glasses' Spatial Anchor is
     * turned on last, after Ultrawide and the screen size (each of those re-plugs the display), and off first on the
     * way out.
     */
    fun next(on: Boolean, g: Glasses, sixDof: Boolean = false, appAnchor: Boolean = true): Step {
        val ultrawide = g.ultrawide ?: return Step.WAIT
        // 1.4.1: with the One series and the XREAL Eye, the 6DoF switch is in the glasses' own menu, and Pocket XR has no
        // confirmed command for it, so it neither reads nor sets the anchor there; the user turns 6DoF on and off.
        if (sixDof && !appAnchor) return when {
            !on -> if (ultrawide == 1) Step.ULTRAWIDE_OFF else Step.DONE
            g.stereo == null -> Step.WAIT
            g.stereo == 1 -> Step.LEAVE_3D
            ultrawide != 1 -> Step.ULTRAWIDE_ON
            g.screenSize == null || g.screenSizeMax == null -> Step.WAIT
            g.screenSize < g.screenSizeMax - SIZE_SAME -> Step.SCREEN_MAX
            else -> Step.DONE
        }
        if (!on) return when {
            sixDof && g.anchor == 1 -> Step.ANCHOR_OFF
            ultrawide == 1 -> Step.ULTRAWIDE_OFF
            else -> Step.DONE
        }
        val anchor = g.anchor ?: return Step.WAIT
        val stereo = g.stereo ?: return Step.WAIT
        return when {
            !sixDof && anchor == 1 -> Step.ANCHOR_OFF
            stereo == 1 -> Step.LEAVE_3D
            ultrawide != 1 -> Step.ULTRAWIDE_ON
            g.screenSize == null || g.screenSizeMax == null -> Step.WAIT
            g.screenSize < g.screenSizeMax - SIZE_SAME -> Step.SCREEN_MAX
            sixDof && anchor != 1 -> Step.ANCHOR_ON
            else -> Step.DONE
        }
    }

    /**
     * Glasses that can hold Steady mode in 6DoF: the Aura (checked on 10 November 2026), and 1.4.1 the One series with
     * the XREAL Eye ([eye], [XrealEye]), whose own 6DoF anchor the user turns on in the glasses' menu. Untested there.
     */
    fun sixDofOn(model: GlassesModel?, eye: Boolean = false): Boolean =
        model == GlassesModel.AURA || (eye && XrealEye.oneFamily(model))

    /** Glasses whose 6DoF hold Pocket XR turns on and off itself (Spatial Anchor, 10405): the Aura only. */
    fun appAnchor(model: GlassesModel?): Boolean = model == GlassesModel.AURA

    /** 1.4.1: said on the glasses when Steady mode in 6DoF is ready on glasses where the user turns 6DoF on. */
    val TURN_ON_6DOF: String get() = UiText.get("spatial_steady_turn_on_6dof", "Steady mode in 6DoF: turn on 6DoF in your glasses' menu (Spatial Display) so the screen stays put as you move")

    /** 1.4.1: said when it ends there, as normal tracking needs the glasses' own anchor off. */
    val TURN_OFF_6DOF: String get() = UiText.get("spatial_steady_turn_off_6dof", "Steady mode is off: turn 6DoF off again in your glasses' menu, and use Follow mode with Stabilizer off")

    /**
     * 1.4.3 (Mike, 10 November 2026: "everything is upside down"): the Ultrawide canvas's pose from the head's when it is
     * set, level. Only the heading is taken, and the look up or down while it is within [CANVAS_PITCH_MAX] degrees; the
     * roll never is. Glasses lying upside down on a desk when the Space opens again (a re-plug in Steady mode) put the
     * whole canvas upside down until a Recentre.
     */
    fun levelCanvas(head: Quat): Quat {
        val a = Angles.of(head.forward)
        val pitch = if (kotlin.math.abs(a.pitchDeg) <= CANVAS_PITCH_MAX) a.pitchDeg else 0f
        return Quat.fromYawPitch(a.yawDeg, pitch)
    }

    const val CANVAS_PITCH_MAX = 45f

    /** Glasses that get the key. The One series is untested (7 November 2026): it should work, so a refusal only ends the change. */
    fun offeredOn(model: GlassesModel?): Boolean = model == GlassesModel.AURA || model == GlassesModel.ONE || model == GlassesModel.ONE_PRO || model == GlassesModel.ONE_PRO_PLUS || model == GlassesModel.ONE_S

    /** Glasses whose menu settings are read and put right on every link. Others only once Steady mode has been used. */
    fun managedOn(model: GlassesModel?): Boolean = model == GlassesModel.AURA

    /**
     * Whether the glasses' Spatial Anchor, read on ([anchor] 1) as a link opens, is turned off: it moves the picture as
     * Pocket XR's own head tracking does, so both together move it twice. Not while a Steady mode change runs
     * ([steadyChanging]) or Steady mode in 6DoF holds the canvas ([sixDofHold]), and only on [managed] glasses (the Aura).
     *
     * Unreleased (Mike, 13 December 2026, README): not with Pocket XR's Head tracking off either. Then the anchor is
     * the user's way to 6DoF in the normal Space (Head tracking and 3D off, Spatial Anchor on in the glasses' menu; Mike's
     * Aura, 10 November 2026, docs/6DOF-PLAN.md 2.2), and turning it off at the next re-plug undid it.
     */
    fun anchorAutoOff(anchor: Int?, steadyChanging: Boolean, managed: Boolean, sixDofHold: Boolean, headTracking: Boolean): Boolean =
        anchor == 1 && !steadyChanging && managed && !sixDofHold && headTracking

    private const val SIZE_SAME = 0.005f

    /**
     * 1.3.3 (a tester: "pressing the action button on the glasses twice exits 'ultrawide mode' which completely screws
     * things up and is easy to do by accident"): what Pocket XR does when the glasses leave Ultrawide by themselves in
     * Steady mode. The first time it puts Ultrawide back ([Dropped.BACK_IN]); a second time within [SECOND_DROP_MS]
     * means the user wants out, so Steady mode ends properly, with 3D and the windows back ([Dropped.LEAVE]).
     */
    enum class Dropped { BACK_IN, LEAVE, REPLUG }

    const val SECOND_DROP_MS = 30_000L

    /**
     * 1.4.2 (Mike, 10 November 2026: Steady mode came back as plain 2D after unplugging the glasses): Ultrawide seen off
     * within this long of a new link is the glasses coming back from a re-plug without it, not their button. Steady mode
     * is put back ([Dropped.REPLUG]) and it does not count toward [Dropped.LEAVE].
     */
    const val REPLUG_MS = 15_000L

    fun dropped(nowMs: Long, lastDropMs: Long?, linkOpenedMs: Long? = null): Dropped = when {
        linkOpenedMs != null && nowMs - linkOpenedMs in 0 until REPLUG_MS -> Dropped.REPLUG
        lastDropMs != null && nowMs - lastDropMs in 0 until SECOND_DROP_MS -> Dropped.LEAVE
        else -> Dropped.BACK_IN
    }

    /**
     * 1.6.29 (Steve Fenwick, XREAL 1S on firmware 2.10 with a Galaxy Z Fold 5: "I get the xreal logo then it says
     * disconnected"): on his 1S, Ultrawide on made the glasses restart, and they came back about 17 s later without it,
     * every time. Pocket XR put Steady mode back after each re-plug ([Dropped.REPLUG]), so the glasses restarted again,
     * over and over, and as Steady mode was remembered it began again at every plug-in. Coming back from a re-plug
     * without Ultrawide within this long of Pocket XR turning it on (Steady mode on, or a put-back), with Ultrawide never
     * held on a settled link since, is that loop: Steady mode ends. His log had 30 to 125 s between them; the Aura comes
     * back from its re-plug in Ultrawide and holds it, so it never gets here.
     */
    const val REPLUG_LOOP_MS = 180_000L

    fun replugLoop(nowMs: Long, lastPutBackMs: Long?): Boolean =
        lastPutBackMs != null && nowMs - lastPutBackMs in 0 until REPLUG_LOOP_MS

    val NOT_KEPT: String get() = UiText.get("spatial_steady_not_kept", "Steady mode is off: these glasses restart when Ultrawide is turned on and come back without it")
}

package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs

/**
 * 0.5.37 (Mike: "an Immersive button which makes it so only that window appears as a perfectly sized movie like widescreen
 * experience, with auto dimming making the other open app windows, in a cool motion designed visual way, disappear into
 * nothingness, leaving an immersive movie watching experience, kind of like Apple Vision Pro").
 *
 * The motion, in the premium manner (no overshoot, eased both ends for the hero, ease in for what leaves):
 * - **Entering**: the hero window glides from where it is to the cinema spot ([cinema]: straight ahead at [CINEMA_M], as big as fits
 *   in [FIT] of the view, its own shape kept) over [ENTER_MS]. Every other window recedes to [RECEDE] times its distance
 *   (so it shrinks as it goes) and fades to nothing, one after the other [STAGGER_MS] apart, each over [LEAVE_MS].
 * - **Exiting**: the hero glides back over [EXIT_MS]; the others come back from the distance and fade in, staggered.
 * Hidden windows take no presses ([hidden]). The end of each phase is committed (saved, the hero's display resized).
 */
class ImmersiveMode {
    enum class Phase { IDLE, ENTERING, ON, EXITING }

    var phase = Phase.IDLE
        private set
    var heroId: Int? = null
        private set
    private var startMs = 0L
    private var from: Map<Int, SpacePanel> = emptyMap()
    private var cinema: SpacePanel? = null
    private var order: List<Int> = emptyList()

    val active: Boolean get() = phase != Phase.IDLE

    /** 1.6.63: the movie screen's curve while active (for the log), else null. */
    val cinemaCurve: Float? get() = cinema?.curve

    /** Enters with [heroId]'s window from [layout], the cinema in front of [gazeYaw], [gazePitch]. False if it is not there. */
    fun enter(layout: SpaceLayout, heroId: Int, gazeYaw: Float, gazePitch: Float, nowMs: Long, viewWDeg: Float = VIEW_W_DEG, viewHDeg: Float = VIEW_H_DEG, fixedView: Boolean = false): Boolean {
        val hero = layout.panel(heroId) ?: return false
        this.heroId = heroId
        from = layout.panels.associateBy { it.id }
        cinema = cinema(hero, gazeYaw, gazePitch, viewWDeg, viewHDeg, fixedView)
        // The others leave nearest first from the hero outward, so the room empties away from it.
        order = layout.panels.filter { it.id != heroId }.sortedBy { abs(wrapDegrees(it.yawDeg - hero.yawDeg)) }.map { it.id }
        phase = Phase.ENTERING
        startMs = nowMs
        return true
    }

    fun exit(nowMs: Long) {
        if (phase == Phase.ENTERING || phase == Phase.ON) {
            phase = Phase.EXITING
            startMs = nowMs
        }
    }

    /**
     * Unreleased (a Galaxy S23 Ultra tester: "when I'm in immersive mode and try to switch layouts, immersive mode doesn't
     * close and the layout doesn't change"): a layout chosen while Immersive runs (an Arrange or a saved one) leaves it at
     * once. Returns [layout] with every window back where it was before Immersive ([home]) and ends Immersive with no
     * motion of its own, so the layout's own motion starts from there and nothing of Immersive's plays over it later.
     * Before, Immersive stayed on with the others hidden, and its exit glided every window back to where it was before,
     * undoing the layout. Null while idle.
     */
    fun leave(layout: SpaceLayout): SpaceLayout? {
        if (!active) return null
        val back = home(layout)
        phase = Phase.IDLE
        heroId = null
        cinema = null
        from = emptyMap()
        order = emptyList()
        return back
    }

    data class Step(val layout: SpaceLayout, val commit: Boolean)

    /**
     * The layout to show at [nowMs] from the current [layout] (windows opened or closed meanwhile are left as they are),
     * and whether this step ends a phase (to commit), or null while idle.
     */
    fun step(layout: SpaceLayout, nowMs: Long): Step? {
        val hero = heroId ?: return null
        val c = cinema ?: return null
        val home = from[hero] ?: return null
        val t = nowMs - startMs
        return when (phase) {
            Phase.IDLE, Phase.ON -> null
            Phase.ENTERING -> {
                val k = easeInOut(t.toFloat() / ENTER_MS)
                var l = layout.panel(hero)?.let { layout.replace(blend(home, c, k)) } ?: layout
                for ((i, id) in order.withIndex()) {
                    val o = from[id] ?: continue
                    if (l.panel(id) == null) continue
                    val e = easeIn(((t - i * STAGGER_MS).toFloat() / LEAVE_MS))
                    l = l.replace(PadWindowMath.atDistance(o, o.distanceM * (1f + (RECEDE - 1f) * e)))
                }
                val done = t >= enterTotalMs()
                if (done) phase = Phase.ON
                Step(l, done)
            }
            Phase.EXITING -> {
                val k = easeInOut(t.toFloat() / EXIT_MS)
                var l = layout.panel(hero)?.let { layout.replace(blend(c, home, k)) } ?: layout
                for ((i, id) in order.withIndex()) {
                    val o = from[id] ?: continue
                    if (l.panel(id) == null) continue
                    val e = easeOut(((t - RETURN_DELAY_MS - i * STAGGER_MS).toFloat() / RETURN_MS))
                    l = l.replace(PadWindowMath.atDistance(o, o.distanceM * (RECEDE - (RECEDE - 1f) * e)))
                }
                val done = t >= exitTotalMs()
                if (done) {
                    phase = Phase.IDLE
                    heroId = null
                    cinema = null
                    from = emptyMap()
                }
                Step(l, done)
            }
        }
    }

    /** How visible window [id] is at [nowMs]: 1 for the hero and while idle, fading for the others. */
    fun alpha(id: Int, nowMs: Long): Float {
        if (!active || id == heroId) return 1f
        val i = order.indexOf(id).takeIf { it >= 0 } ?: return 1f
        val t = nowMs - startMs
        return when (phase) {
            Phase.ENTERING -> 1f - easeIn((t - i * STAGGER_MS).toFloat() / LEAVE_MS)
            Phase.ON -> 0f
            Phase.EXITING -> easeOut((t - RETURN_DELAY_MS - i * STAGGER_MS).toFloat() / RETURN_MS)
            Phase.IDLE -> 1f
        }
    }

    /**
     * 1.6.63: [layout] as it is to be saved. While Immersive runs, each window it moves is saved where it was before
     * (the movie's own place, size and curve; the others at their own distance), so a Space that ends in Immersive opens
     * as it was before it, with the window's own curve, not the cinema's. Only the place, size and curve are taken back;
     * anything else changed meanwhile is kept. Idle, [layout] itself.
     */
    fun home(layout: SpaceLayout): SpaceLayout {
        if (!active) return layout
        var l = layout
        for (p in layout.panels) {
            val o = from[p.id] ?: continue
            l = l.replace(p.copy(yawDeg = o.yawDeg, pitchDeg = o.pitchDeg, distanceM = o.distanceM, widthDeg = o.widthDeg, heightDeg = o.heightDeg, curve = o.curve))
        }
        return l
    }

    /** A window that takes no presses now: the others while entering, on, and until they have mostly faded back in. */
    fun hidden(id: Int, nowMs: Long): Boolean = active && id != heroId && alpha(id, nowMs) < 0.5f

    private fun enterTotalMs() = maxOf(ENTER_MS, (order.size - 1).coerceAtLeast(0) * STAGGER_MS + LEAVE_MS)
    private fun exitTotalMs() = maxOf(EXIT_MS, RETURN_DELAY_MS + (order.size - 1).coerceAtLeast(0) * STAGGER_MS + RETURN_MS)

    companion object {
        // 0.5.38 (Mike: "the screen is too close. it needs to fit well within the user's FoV so the edges aren't cut off"):
        // 0.5.37's 66 deg at 3 m was wider than the glasses' 52 deg view. Now further, and inside [FIT] of the view each way.
        const val CINEMA_M = 5.0f
        // 1.6.1 (issue 118, an XREAL One Pro's logs: a 16:9 YouTube window filled only 88 % of the view, with visible room
        // round it): more of the view. 0.96 reached the very edges on Mike's Aura (he had to turn his head a little to see
        // them), and 0.92 still left no margin; 0.90 nearly fills it with a small margin all round.
        const val FIT = 0.90f

        /** 1.6.0: how far a window's shape may be from the view's before Immersive gives it the view's shape. */
        const val RESHAPE_RATIO = 1.2f

        /** The Aura's picture, degrees (vc57's log: 52.2 by 30.8), when the renderer does not pass its own. */
        const val VIEW_W_DEG = 52.2f
        const val VIEW_H_DEG = 30.8f
        const val RECEDE = 1.35f
        const val ENTER_MS = 700L
        const val EXIT_MS = 550L
        const val LEAVE_MS = 450L
        const val RETURN_MS = 400L
        const val RETURN_DELAY_MS = 150L
        const val STAGGER_MS = 60L

        /**
         * 1.6.63 (Mike: Immersive made the window bigger but did not curve it): the cinema screen's curve ([SpacePanel.curve]),
         * half of [PanelCurve.MAX] (50 %, the Curve key's middle step until test 14). At the cinema's 5 m a curve of 1 or under hardly
         * shows (its axis at or behind the head, 0.5.36); at this one the axis is 1 m in front, so the screen's sides come
         * about half a metre nearer and its top and bottom edges bow as a curved cinema screen's do. Leaving puts the
         * window's own curve back. A first choice, untested on the glasses.
         */
        const val CINEMA_CURVE = 0.5f * PanelCurve.MAX

        /**
         * 1.6.63: how far past the height it is fitted to ([FIT], or Steady mode's [SteadyArrange.HEIGHT_FIT]) a curved
         * screen's sides may reach. They are its tallest part, being nearer: up to 0.96 of the view (0.96 was where Mike
         * had to turn his head a little to see the edges, 1.6.1). Where the cinema's curve would take them further, the
         * curve is lessened until they fit, so the screen keeps its size.
         */
        const val CORNER_ROOM = 0.96f / FIT

        /**
         * The cinema screen for [p]: in front of the gaze, nearly level, as big as fits in [FIT] of a [viewWDeg] by [viewHDeg] view,
         * its shape kept, curved by [curve] (1.6.63). With [fixedView] (Steady mode) looking up or down shows no more, so it is
         * centred on the view and fits with the buttons above and below it.
         */
        fun cinema(p: SpacePanel, gazeYaw: Float, gazePitch: Float, viewWDeg: Float = VIEW_W_DEG, viewHDeg: Float = VIEW_H_DEG, fixedView: Boolean = false, curve: Float = CINEMA_CURVE): SpacePanel {
            // 1.6.63: the shape along the window's surface (the app's own picture's, [PanelDisplaySize.aspect]), which is
            // the flat shape for a flat window as before. A curved screen keeps it along its arc, so a 16:9 video is still
            // 16:9 on the curve and Fit video has nothing to reshape when Immersive's motion ends.
            val shapeAspect = 1f / PanelDisplaySize.aspect(p).coerceAtLeast(1e-3f)
            val d = CINEMA_M
            // 1.6.0 (GitHub #118: Immersive left much of the view empty for a tall YouTube window): a window whose shape is
            // far from the view's (more than [RESHAPE_RATIO] either way) takes the view's shape, so the app lays itself out
            // to fill it; a window near it (a 16:9 video) keeps its own, so its picture is not letterboxed. Not in Steady
            // mode, whose shape is the ultrawide row's.
            val viewAspect = kotlin.math.tan(viewHDeg * DEG / 2f) / kotlin.math.tan(viewWDeg * DEG / 2f)
            val ratio = shapeAspect / viewAspect.coerceAtLeast(1e-3f)
            val reshape = !fixedView && (ratio > RESHAPE_RATIO || ratio < 1f / RESHAPE_RATIO)
            val aspect = if (reshape) viewAspect else shapeAspect
            // 1.6.1: at the window's own height, not the head's tilt while pressing the button below it (the One Pro's log: pressed
            // looking down at pitch -25, so the screen sat low and left room above). Lying back, the window is up there too.
            val pitch = if (fixedView) gazePitch else p.pitchDeg
            fun metres(deg: Float) = 2f * d * kotlin.math.tan(deg * DEG / 2f)
            fun at(wM: Float, hM: Float, c: Float): SpacePanel {
                val (wDeg, hDeg) = PadWindowMath.anglesKeepingShape(wM, hM, d)
                return p.copy(yawDeg = wrapDegrees(gazeYaw), pitchDeg = pitch, distanceM = d, widthDeg = wDeg, heightDeg = hDeg, curve = c)
            }
            // The height for [wM] metres across (flat): the view's shape as seen (reshaped), else the window's own along its arc.
            fun heightFor(wM: Float, c: Float): Float =
                if (reshape || c <= PanelCurve.FLAT_EPS) wM * aspect
                else PanelCurve.arcWidthM(p.copy(distanceM = d, widthDeg = PadWindowMath.angleFor(wM, d), curve = c)) * aspect
            fun fitted(roomM: Float, c: Float): SpacePanel {
                var wM = metres(FIT * viewWDeg)
                if (heightFor(wM, c) > roomM) {
                    wM = if (reshape || c <= PanelCurve.FLAT_EPS) roomM / aspect else solve(0f, wM) { heightFor(it, c) >= roomM }
                }
                return at(wM, heightFor(wM, c), c)
            }
            val share = if (fixedView) SteadyArrange.HEIGHT_FIT else FIT
            val room = metres(share * viewHDeg)
            fun fit(c: Float): SpacePanel {
                var s = fitted(room, c)
                // Twice: the buttons' share grows a little as the window shrinks.
                if (fixedView) repeat(2) { s = fitted(room / (1f + WindowControls.aboveShare(s) + WindowControls.belowShare(s)), c) }
                return s
            }
            // 1.6.63: the sides' height, against [CORNER_ROOM] past the share fitted to.
            val want = curve.coerceIn(0f, PanelCurve.MAX)
            val best = fit(want)
            if (want <= PanelCurve.FLAT_EPS) return best
            // Never stricter than the flat screen itself (a tall window in Steady mode can pass it with its buttons, flat).
            val cornerLimit = maxOf(kotlin.math.tan(minOf(1f, share * CORNER_ROOM) * viewHDeg * DEG / 2f), cornerTan(fit(0f), fixedView))
            fun fits(s: SpacePanel) = cornerTan(s, fixedView) <= cornerLimit * (1f + 1e-4f)
            if (fits(best)) return best
            // The strongest curve whose sides still fit (flat always does: its sides are the centre's height).
            var lo = 0f
            var hi = want
            repeat(20) { val m = (lo + hi) / 2f; if (fits(fit(m))) lo = m else hi = m }
            return fit(if (lo <= PanelCurve.FLAT_EPS) 0f else lo)
        }

        /**
         * 1.6.63: how tall a window's sides are seen from the head, the tangent of half their height (the buttons above and
         * below too with [withButtons]): the height at the side's depth along the window's own direction. A curved window's
         * sides are nearer, so taller than its centre; a flat window's are as tall.
         */
        fun cornerTan(p: SpacePanel, withButtons: Boolean = false): Float {
            val depth = (PanelCurve.point(p, 0.5f, 0f) dot p.centreDir).coerceAtLeast(1e-3f)
            val extent = if (withButtons) 1f + WindowControls.aboveShare(p) + WindowControls.belowShare(p) else 1f
            return p.heightM * extent / 2f / depth
        }

        /** The first value in [from]..[to] where [reached] turns true (monotonic), by bisection. */
        private fun solve(from: Float, to: Float, reached: (Float) -> Boolean): Float {
            var a = from
            var b = to
            repeat(40) {
                val m = (a + b) / 2f
                if (reached(m)) b = m else a = m
            }
            return b
        }

        /** [a] to [b] at [k]: direction the short way round, distance, size and (1.6.63) curve eased together. */
        fun blend(a: SpacePanel, b: SpacePanel, k: Float): SpacePanel = a.copy(
            yawDeg = wrapDegrees(a.yawDeg + wrapDegrees(b.yawDeg - a.yawDeg) * k),
            pitchDeg = a.pitchDeg + (b.pitchDeg - a.pitchDeg) * k,
            distanceM = a.distanceM + (b.distanceM - a.distanceM) * k,
            widthDeg = a.widthDeg + (b.widthDeg - a.widthDeg) * k,
            heightDeg = a.heightDeg + (b.heightDeg - a.heightDeg) * k,
            curve = if (k >= 1f) b.curve else a.curve + (b.curve - a.curve) * k,
        )

        /** Cubic ease in and out (a smooth start and landing, no overshoot). */
        fun easeInOut(x: Float): Float {
            val t = x.coerceIn(0f, 1f)
            return if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).let { it * it * it } / 2f
        }

        fun easeIn(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * it }

        fun easeOut(x: Float): Float = 1f - (1f - x.coerceIn(0f, 1f)).let { it * it * it }
    }
}

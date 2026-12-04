package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.pointer.HandSide
import com.hayeco.flipspaces.core.pointer.Point
import com.hayeco.flipspaces.core.pointer.PointerSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.tan

/** 1.6.63 (Mike: Immersive made the window bigger but did not curve it): the movie screen is curved, and the window's own curve comes back. */
class ImmersiveCurve1663Test {
    private val video = SpacePanel(1, "YouTube", "y", "y", yawDeg = -30f, pitchDeg = 0f, distanceM = 1.4f, widthDeg = 40f, heightDeg = 22.5f)
    private val curvedChat = SpacePanel(2, "Chat", "c", "c", yawDeg = 25f, pitchDeg = 0f, distanceM = 1.2f, widthDeg = 24f, heightDeg = 34f, curve = 0.35f)
    private val mail = SpacePanel(3, "Mail", "m", "m", yawDeg = 60f, pitchDeg = 0f, distanceM = 1.6f, widthDeg = 30f, heightDeg = 30f, curve = PanelCurve.MAX)
    private val layout = SpaceLayout(listOf(video, curvedChat, mail))

    private fun enterFully(m: ImmersiveMode, start: SpaceLayout, heroId: Int): Pair<SpaceLayout, Long> {
        assertTrue(m.enter(start, heroId, gazeYaw = 0f, gazePitch = 0f, nowMs = 0L))
        var l = start
        var t = 0L
        while (m.phase != ImmersiveMode.Phase.ON) { t += 16L; m.step(l, t)?.let { l = it.layout } }
        return l to t
    }

    private fun exitFully(m: ImmersiveMode, start: SpaceLayout, from: Long): SpaceLayout {
        var l = start
        var t = from
        m.exit(t)
        while (m.phase != ImmersiveMode.Phase.IDLE) { t += 16L; m.step(l, t)?.let { l = it.layout } }
        return l
    }

    // ---- the state change ----

    @Test
    fun immersiveCurvesTheMovieScreen() {
        val m = ImmersiveMode()
        val (l, _) = enterFully(m, layout, 1)
        assertEquals(ImmersiveMode.CINEMA_CURVE, l.panel(1)!!.curve, 1e-4f)
        assertEquals(ImmersiveMode.CINEMA_CURVE, m.cinemaCurve!!, 1e-4f)
        assertTrue(PanelCurve.isCurved(l.panel(1)!!))
        // Only the movie: the others keep their own curve as they recede.
        assertEquals(0.35f, l.panel(2)!!.curve, 0f)
        assertEquals(PanelCurve.MAX, l.panel(3)!!.curve, 0f)
    }

    @Test
    fun leavingPutsEachWindowsOwnCurveBack() {
        // A flat window, a gently curved one and a fully curved one, each in turn the movie.
        for (id in listOf(1, 2, 3)) {
            val m = ImmersiveMode()
            val (on, t) = enterFully(m, layout, id)
            // The cinema's curve, or less where its sides would not fit (the tall Chat, reshaped to fill the view's height).
            assertTrue("movie $id curved ${on.panel(id)!!.curve}", on.panel(id)!!.curve > 0.25f * PanelCurve.MAX && on.panel(id)!!.curve <= ImmersiveMode.CINEMA_CURVE)
            assertEquals(m.cinemaCurve!!, on.panel(id)!!.curve, 1e-4f)
            val back = exitFully(m, on, t)
            for (p in layout.panels) assertEquals("window ${p.id}, movie $id", p.curve, back.panel(p.id)!!.curve, 0f)
        }
    }

    @Test
    fun theCurveEasesInAndOutWithTheMotionWithNoJump() {
        val m = ImmersiveMode()
        m.enter(layout, 1, 0f, 0f, 0L)
        var l = layout
        var prev = 0f
        var maxStep = 0f
        for (t in 16L..ImmersiveMode.ENTER_MS step 16) {
            l = m.step(l, t)!!.layout
            val c = l.panel(1)!!.curve
            assertTrue("never less curved than the frame before", c >= prev - 1e-5f)
            maxStep = maxOf(maxStep, c - prev)
            prev = c
        }
        assertTrue("no frame bends it more than a tenth of the range ($maxStep)", maxStep < 0.1f * PanelCurve.MAX)
        // Leaving, back the same way.
        while (m.phase != ImmersiveMode.Phase.ON) { m.step(l, 10_000L)?.let { l = it.layout } }
        m.exit(20_000L)
        prev = l.panel(1)!!.curve
        for (t in 20_016L..20_000L + ImmersiveMode.EXIT_MS step 16) {
            l = m.step(l, t)!!.layout
            val c = l.panel(1)!!.curve
            assertTrue("never more curved than the frame before", c <= prev + 1e-5f)
            prev = c
        }
    }

    @Test
    fun aVideoStays16By9AlongItsCurveSoFitVideoHasNothingToReshape() {
        val v = VideoFit.snap(video)
        assertTrue(VideoFit.isVideoShaped(v))
        val c = ImmersiveMode.cinema(v, 0f, 0f, 52.2f, 30.8f)
        assertTrue(PanelCurve.isCurved(c))
        assertTrue("16:9 along the arc (${PanelDisplaySize.aspect(c)})", VideoFit.isVideoShaped(c))
        assertSame("Fit video leaves it as it is", c, VideoFit.keep(c))
        // As wide across the view as the flat screen was.
        val flat = ImmersiveMode.cinema(v, 0f, 0f, 52.2f, 30.8f, curve = 0f)
        assertEquals(flat.widthDeg, c.widthDeg, 0.01f)
    }

    @Test
    fun aFlatCinemaIsTheOldOne() {
        // curve 0 gives the screen 1.6.62 made: shape and size by its flat metres.
        val c = ImmersiveMode.cinema(video, 0f, 0f, 52.2f, 30.8f, curve = 0f)
        assertEquals(0f, c.curve, 0f)
        assertEquals(video.widthM / video.heightM, c.widthM / c.heightM, 0.01f)
        assertEquals(ImmersiveMode.FIT * 52.2f, c.widthDeg, 0.05f)
    }

    @Test
    fun theCurvedSidesStayInTheView() {
        // The Aura's view, a One Pro's wider one and Steady mode's 79 degree canvas; a 16:9 window and a tall one.
        val views = listOf(Triple(52.2f, 30.8f, false), Triple(57f, 32f, false), Triple(79f, 26f, true))
        val tall = video.copy(id = 9, widthDeg = 12f, heightDeg = 24f)
        for ((w, h, fixed) in views) for (p in if (fixed) listOf(video) else listOf(video, tall)) {
            val c = ImmersiveMode.cinema(p, 0f, 0f, w, h, fixedView = fixed)
            val share = if (fixed) SteadyArrange.HEIGHT_FIT else ImmersiveMode.FIT
            val limit = tan(minOf(1f, share * ImmersiveMode.CORNER_ROOM) * h * DEG / 2f)
            assertTrue("view $w by $h, ${p.label} ${p.id}: sides ${ImmersiveMode.cornerTan(c, fixed)} within $limit", ImmersiveMode.cornerTan(c, fixed) <= limit * 1.001f)
            // Never smaller than the flat screen across: a curve that would not fit is lessened, the size kept.
            val flat = ImmersiveMode.cinema(p, 0f, 0f, w, h, fixedView = fixed, curve = 0f)
            assertTrue("view $w by $h: ${c.widthDeg} as wide as flat ${flat.widthDeg}", c.widthDeg >= flat.widthDeg - 0.05f)
            assertTrue("view $w by $h: still curved (${c.curve})", PanelCurve.isCurved(c))
        }
        // On the Aura a 16:9 video takes the whole cinema curve.
        assertEquals(ImmersiveMode.CINEMA_CURVE, ImmersiveMode.cinema(video, 0f, 0f, 52.2f, 30.8f).curve, 1e-4f)
        // A curve never makes the sides of a window taller than its flat self in Steady mode would be where flat
        // already passes (a tall window with its buttons): it is then left flat, as 1.6.62 had it.
        val tallSteady = ImmersiveMode.cinema(tall, 0f, 0f, 79f, 26f, fixedView = true)
        val tallFlat = ImmersiveMode.cinema(tall, 0f, 0f, 79f, 26f, fixedView = true, curve = 0f)
        assertTrue(ImmersiveMode.cornerTan(tallSteady, true) <= ImmersiveMode.cornerTan(tallFlat, true) * 1.001f)
    }

    // ---- what is saved ----

    @Test
    fun aSaveWhileImmersiveKeepsEachWindowAsItWasBefore() {
        val m = ImmersiveMode()
        assertSame("idle: the layout itself", layout, m.home(layout))
        val (on, _) = enterFully(m, layout, 2)
        // Something besides the place changed meanwhile (the app switched in the movie's window): kept.
        val switched = on.replace(on.panel(2)!!.copy(label = "Chat 2"))
        val saved = LayoutCodec.decode(LayoutCodec.encode(m.home(switched)))
        for (p in layout.panels) {
            val s = saved.panel(p.id)!!
            assertEquals("window ${p.id}'s own curve saved", p.curve, s.curve, 1e-4f)
            assertEquals(p.distanceM, s.distanceM, 1e-3f)
            assertEquals(p.widthDeg, s.widthDeg, 1e-2f)
            assertEquals(p.heightDeg, s.heightDeg, 1e-2f)
            assertEquals(p.yawDeg, s.yawDeg, 1e-3f)
        }
        assertEquals("Chat 2", saved.panel(2)!!.label)
    }

    @Test
    fun theCinemaCurveIsSavedAsIs() {
        // A window left at the cinema's curve (Mike curving it himself to 50 %) saves and opens at that curve.
        val c = ImmersiveMode.cinema(video, 0f, 0f, 52.2f, 30.8f).withAppSize()
        val back = LayoutCodec.decode(LayoutCodec.encode(SpaceLayout(listOf(c))))
        assertEquals(ImmersiveMode.CINEMA_CURVE, back.panel(1)!!.curve, 1e-4f)
    }

    // ---- pointing at the curved screen ----

    @Test
    fun aRayAtAnyPointOfTheCurvedScreenHitsItThere() {
        val m = ImmersiveMode()
        val (on, _) = enterFully(m, layout, 1)
        val c = on.panel(1)!!
        for (i in 0..10) for (j in 0..10) {
            val u = 0.002f + 0.996f * i / 10f
            val v = 0.002f + 0.996f * j / 10f
            val target = PanelCurve.point(c, u - 0.5f, 0.5f - v)
            val hit = PanelHitTester.hit(Ray(Vec3.ZERO, target.normalized()), c)
            assertNotNull("u $u, v $v", hit)
            // Inside, the app's (the very corner is the resize handle's).
            if (u in 0.1f..0.9f && v in 0.1f..0.9f) assertEquals(PanelZone.BODY, hit!!.zone)
            assertEquals("u", u, hit!!.u, 1e-3f)
            assertEquals("v", v, hit.v, 1e-3f)
            assertEquals(0f, (hit.point - target).length, 2e-3f)
        }
    }

    @Test
    fun theFlatScreensSpotIsNotWhereTheCurvedOnesIs() {
        // A ray at 18 degrees right: on the curved screen it meets nearer the edge than the flat plane's spot would say.
        val m = ImmersiveMode()
        val (on, _) = enterFully(m, layout, 1)
        val c = on.panel(1)!!
        val flat = c.copy(curve = 0f)
        val ray = Ray(Vec3.ZERO, Vec3.direction(18f, 0f))
        val curved = PanelHitTester.hit(ray, c)!!
        val plane = PanelHitTester.hit(ray, flat)!!
        assertTrue("curved ${curved.u}, flat ${plane.u}", abs(curved.u - plane.u) > 0.005f)
        // And the curved hit is where the curve is drawn.
        assertEquals(0f, (PanelCurve.point(c, curved.u - 0.5f, 0.5f - curved.v) - curved.point).length, 2e-3f)
    }

    @Test
    fun aHandPressOnTheCurvedScreenTouchesTheAppWhereItAims() {
        val m = ImmersiveMode()
        val (on, _) = enterFully(m, layout, 1)
        val frustum = ViewFrustum(1920, 1080, 58f)
        val pixels = { _: Int -> Pair(1920, 1080) }
        val c = on.panel(1)!!
        for ((u, v) in listOf(0.5f to 0.5f, 0.1f to 0.2f, 0.9f to 0.8f, 0.97f to 0.5f, 0.03f to 0.95f)) {
            val p = SpatialPointer(frustum)
            p.hiddenPanels = setOf(2, 3)
            p.frame(Quat.IDENTITY, on, 10_000L)
            val dir = PanelCurve.point(c, u - 0.5f, 0.5f - v).normalized()
            fun hand(s: PointerSignal) = PointerSignal.ForHand(HandSide.RIGHT, s, Vec3.ZERO, dir)
            p.handle(hand(PointerSignal.MoveTo(0f, 0f)), Quat.IDENTITY, on, pixels)
            val out = p.handle(hand(PointerSignal.Down(Point(0f, 0f))), Quat.IDENTITY, on, pixels) +
                p.handle(hand(PointerSignal.Up(Point(0f, 0f))), Quat.IDENTITY, on, pixels)
            val down = out.filterIsInstance<SpaceAction.Touch>().firstOrNull { it.phase == TouchPhase.DOWN }
            assertNotNull("a touch at $u, $v", down)
            assertEquals("the movie's window", 1, down!!.panelId)
            assertEquals("u at $u, $v", u, down.u, 2e-3f)
            assertEquals("v at $u, $v", v, down.v, 2e-3f)
        }
    }
}

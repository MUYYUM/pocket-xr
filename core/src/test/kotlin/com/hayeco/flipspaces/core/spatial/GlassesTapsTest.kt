package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class GlassesTapsTest {
    private val rate = 1000.0
    private val gravity = Vec3(0f, 9.81f, 0f)

    private fun run(seconds: Double, sensitivity: Int = 100, accelAt: (Double) -> Vec3, gyroAt: (Double) -> Vec3 = { Vec3.ZERO }): List<Int> {
        val taps = GlassesTaps().also { it.sensitivity = sensitivity }
        val out = ArrayList<Int>()
        var i = 0
        while (i < seconds * rate) {
            val t = i / rate
            val n = taps.feed(t, gyroAt(t), accelAt(t))
            if (n != 0) out += n
            i++
        }
        return out
    }

    /** Still glasses with a sharp jolt of [g] g along z for [ms] ms at each of [at] (rising within 1 ms). */
    private fun jolts(g: Float, ms: Double, vararg at: Double): (Double) -> Vec3 = { t ->
        if (at.any { t >= it && t < it + ms / 1000 }) Vec3(0f, 9.81f, g * 9.81f) else gravity
    }

    @Test fun softTapsLikePierresCount() {
        // 0.4 g taps about 320 ms apart, as on his XBX: two recentre, three switch
        assertEquals(listOf(2), run(3.0, accelAt = jolts(0.4f, 20.0, 1.0, 1.32)))
        assertEquals(listOf(3), run(3.0, accelAt = jolts(0.4f, 20.0, 1.0, 1.32, 1.64)))
    }

    @Test fun firmLongerTapsCount() {
        // 0.7.7 left out firm taps of about 100 ms
        assertEquals(listOf(3), run(3.0, accelAt = jolts(2.5f, 100.0, 1.0, 1.45, 1.9)))
    }

    @Test fun crr66sFirmLumaTapsNowCount() {
        // Bridge test 4: jolts from his log (VITURE Luma XR through the bridge, 1 Dec 2026, sensitivity 200 %), each
        // "not a tap: too long (a tap is under 150 ms)" before. Peak g, jump g in 3 ms, length s, still before s, turn.
        val taps = GlassesTaps().also { it.sensitivity = 200 }
        val deg = Math.PI / 180
        assertEquals(null, taps.whyNot(0.86, 1.12, 0.182, 0.091, 6 * deg, null))
        assertEquals(null, taps.whyNot(0.84, 1.10, 0.218, 1.261, 1 * deg, null))
        assertEquals(null, taps.whyNot(1.73, 1.72, 0.211, 1.119, 2 * deg, null))
        // still too long: jolts cut off at 300 ms
        assertTrue(taps.whyNot(2.19, 2.18, 0.304, 0.800, 2 * deg, null)!!.startsWith("too long"))
        // the rebound right after a tap stays out, as before
        assertEquals("too soon after other movement", taps.whyNot(0.28, 0.09, 0.091, 0.004, 14 * deg, null))
    }

    @Test fun aLongJoltWithoutTheSharpJumpIsStillTooLong() {
        val taps = GlassesTaps()
        // 0.4 g jumping 0.3 g within 3 ms and lasting 190 ms: no tap, as before bridge test 4
        assertTrue(taps.whyNot(0.4, 0.3, 0.19, 0.5, 0.0, null)!!.startsWith("too long (a tap is under 150 ms)"))
        // and a sharp one over 250 ms neither
        assertTrue(taps.whyNot(1.0, 1.0, 0.26, 0.5, 0.0, null)!!.startsWith("too long (a tap is under 250 ms)"))
    }

    @Test fun oneOrFourDoNothingAndTooFarApartIsSingle() {
        assertEquals(emptyList<Int>(), run(3.0, accelAt = jolts(0.6f, 20.0, 1.0)))
        assertEquals(emptyList<Int>(), run(4.0, accelAt = jolts(0.6f, 20.0, 1.0, 1.4, 1.8, 2.2)))
        assertEquals(emptyList<Int>(), run(4.0, accelAt = jolts(0.6f, 20.0, 1.0, 2.0)))
    }

    @Test fun lowSensitivityNeedsFirmerTaps() {
        assertEquals(emptyList<Int>(), run(3.0, sensitivity = 25, accelAt = jolts(0.4f, 20.0, 1.0, 1.32)))
        assertEquals(listOf(2), run(3.0, sensitivity = 25, accelAt = jolts(1.5f, 20.0, 1.0, 1.32)))
    }

    @Test fun headMovementWalkingAndPushesAreNotTaps() {
        val turning: (Double) -> Vec3 = { Vec3(0f, 3f, 0f) }
        assertEquals(emptyList<Int>(), run(3.0, accelAt = jolts(0.6f, 20.0, 1.0, 1.32), gyroAt = turning))
        val walk: (Double) -> Vec3 = { t -> Vec3(0f, 9.81f + 0.5f * 9.81f * sin(2 * PI * 2 * t).toFloat(), 0f) }
        assertEquals(emptyList<Int>(), run(6.0, accelAt = walk))
        // a slow push: the same size, but rising over 50 ms, not within 3 ms
        val push: (Double) -> Vec3 = { t ->
            val ramp = { s: Double -> ((t - s) / 0.05).coerceIn(0.0, 1.0) * (if (t < s + 0.1) 1.0 else 0.0) }
            Vec3(0f, 9.81f, (0.6 * 9.81 * maxOf(ramp(1.0), ramp(1.32))).toFloat())
        }
        assertEquals(emptyList<Int>(), run(3.0, accelAt = push))
    }

    @Test fun everyJoltIsLogged() {
        val lines = ArrayList<String>()
        val taps = GlassesTaps { lines += it }
        val accel = jolts(0.4f, 20.0, 1.0)
        var i = 0
        while (i < 2000) { taps.feed(i / rate, Vec3.ZERO, accel(i / rate)); i++ }
        assertTrue(lines.any { it.startsWith("taps: jolt") })
    }

    @Test fun theSliderReachesCrr66sSecondTaps() {
        // Bridge test 8: jolts from his bridge test 6 log at 300 % (VITURE Luma XR, 2 Dec 2026, 22:59), turned down
        // though the slider was at the top. Peak g, jump g in 3 ms, length s, still before s, turn, last tap s before.
        val deg = Math.PI / 180
        val top = GlassesTaps().also { it.sensitivity = 300 }
        val mid = GlassesTaps().also { it.sensitivity = 100 }
        // a firm second tap 414 ms after the first, 51 ms after the first one's rebound
        assertEquals(null, top.whyNot(0.27, 0.18, 0.074, 0.051, 18 * deg, 0.414))
        assertEquals("too soon after other movement", mid.whyNot(0.27, 0.18, 0.074, 0.051, 18 * deg, 0.414))
        // a hard tap 25 ms after other movement
        assertEquals(null, top.whyNot(0.43, 0.54, 0.136, 0.025, 16 * deg, null))
        // a 242 ms tap that only just failed "too long"
        assertEquals(null, top.whyNot(0.36, 0.15, 0.242, 0.5, 17 * deg, null))
        assertTrue(mid.whyNot(0.36, 0.15, 0.242, 0.5, 17 * deg, null)!!.startsWith("too long"))
        // the rebound straight after a tap still stays out at 300 %, and a jolt cut off at 300 ms is never a tap
        assertEquals("too soon after other movement", top.whyNot(0.28, 0.09, 0.091, 0.004, 14 * deg, null))
        assertTrue(top.whyNot(2.19, 2.18, 0.304, 0.800, 2 * deg, null)!!.startsWith("too long"))
    }

    @Test fun atTheTopOfTheSliderASecondTapSoonAfterTheReboundCounts() {
        // Bridge test 8: a tap, its soft rebound (0.11 g, rising and falling over 30 ms), then the second tap about 40 ms
        // after the rebound settled. At 300 % that rebound is a jolt, and the 60 ms of stillness asked before turned the
        // second tap down; at 300 % 20 ms is asked now.
        val rebound = { t: Double ->
            val x = 1.0 - kotlin.math.abs(t - 1.195) / 0.015
            if (x > 0) 0.11 * x else 0.0
        }
        val taps = jolts(0.4f, 20.0, 1.0, 1.25)
        val accel: (Double) -> Vec3 = { t ->
            val a = taps(t)
            Vec3(0f, 9.81f, a.z + (rebound(t) * 9.81).toFloat())
        }
        assertEquals(listOf(2), run(3.0, sensitivity = 300, accelAt = accel))
    }

    /**
     * Still glasses tapped at each of [at]: the frame rings [g] g along z, 25 times a second, dying away over [tauS]
     * (about 120 ms to fade under 0.15 g, as Crr66's Luma taps lasted 100 to 160 ms).
     */
    private fun ringingTaps(g: Double, tauS: Double, vararg at: Double): (Double) -> Vec3 = { t ->
        var z = 0.0
        for (s in at) if (t >= s) z += g * kotlin.math.exp(-(t - s) / tauS) * kotlin.math.cos(2 * PI * 25.0 * (t - s))
        Vec3(0f, 9.81f, (z * 9.81).toFloat())
    }

    @Test fun crr66sQuickSecondTapsCount() {
        // 1.6.64 (Crr66, bridge test 8: "tapping twice rapidly does not work"): second taps from his logs (VITURE Luma
        // XR through the bridge), all turned down before. Peak g, jump g in 3 ms, length s, still before s, turn, gap s.
        val deg = Math.PI / 180
        val mid = GlassesTaps()
        // 1 Dec 19:45:06, 100 %: 155 ms after the first tap, 16 ms after its jolt died away
        assertEquals(null, mid.whyNot(2.54, 2.48, 0.143, 0.016, 15 * deg, 0.155))
        // 1 Dec 19:45:04, 100 %: 162 ms after, 8 ms still
        assertEquals(null, mid.whyNot(0.84, 1.07, 0.123, 0.008, 10 * deg, 0.162))
        // 2 Dec 22:53:04, 100 %: a first tap 34 ms after a small jostle (0.15 to 0.23 g)
        assertEquals(null, mid.whyNot(1.52, 1.50, 0.061, 0.034, 11 * deg, null, before = 0.23))
        // 2 Dec 20:17:39, 175 %: 208 ms after, 55 ms still
        val high = GlassesTaps().also { it.sensitivity = 175 }
        assertEquals(null, high.whyNot(1.95, 1.89, 0.145, 0.055, 9 * deg, 0.208))
    }

    @Test fun reboundsAndRattlesStillDoNotCount() {
        // 1.6.64: only a jolt that jumps 0.5 g within 3 ms may come straight after other movement. A tap's rebound
        // (0.09 g jump, too soft to be a jolt at all under 200 %) and the rattle 38 ms after a soft tap (0.37 g jump,
        // 2 Dec 22:53:50) stay out, at 300 % too.
        val deg = Math.PI / 180
        for (s in listOf(200, 300)) {
            val taps = GlassesTaps().also { it.sensitivity = s }
            assertEquals("too soon after other movement", taps.whyNot(0.28, 0.09, 0.091, 0.004, 14 * deg, null))
        }
        for (s in listOf(100, 300)) {
            val taps = GlassesTaps().also { it.sensitivity = s }
            assertEquals("too soon after other movement", taps.whyNot(0.42, 0.37, 0.020, 0.002, 11 * deg, 0.038))
            // a sharp jolt within 120 ms of a tap is still part of it
            assertEquals("too soon after the last tap", taps.whyNot(1.0, 1.0, 0.05, 0.002, 0.0, 0.06))
            // and a sharp drop straight after a push more than a third its size (a push let go of) is no tap
            assertEquals("too soon after other movement", taps.whyNot(0.6, 0.6, 0.05, 0.01, 0.0, null, before = 0.29))
        }
    }

    @Test fun aQuickDoubleTapCounts() {
        // 1.6.64: two firm taps 150 ms apart, the second about 25 ms after the first one's ringing dies away. Before,
        // the second was "too soon after other movement" (and "too soon after the last tap", 200 ms asked), and the lone
        // first tap waited for the next try. At 100 % and at Crr66's 150 %.
        val taps = ringingTaps(1.5, 0.05, 1.0, 1.15)
        assertEquals(listOf(2), run(3.0, accelAt = taps))
        assertEquals(listOf(2), run(3.0, sensitivity = 150, accelAt = taps))
        // and three quick ones open the launcher
        assertEquals(listOf(3), run(3.0, sensitivity = 150, accelAt = ringingTaps(1.5, 0.05, 1.0, 1.15, 1.3)))
    }

    @Test fun oneRingingTapIsOneTap() {
        // 1.6.64: a single firm tap's ringing never makes a second one, even at 300 %.
        for (s in listOf(100, 150, 300)) assertEquals("$s %", emptyList<Int>(), run(3.0, sensitivity = s, accelAt = ringingTaps(2.5, 0.05, 1.0)))
    }

    @Test fun droppingARunKeepsTapsReady() {
        // 1.6.64: while a shake was under way the head reader reset the taps, which then asked half a second of warm-up:
        // a double tap at 0.15 and 0.45 s after it was lost. [GlassesTaps.dropRun] forgets the run but not the averages.
        val accel = ringingTaps(1.5, 0.05, 1.65, 1.95)
        val dropped = GlassesTaps()
        val wasReset = GlassesTaps()
        val outDropped = ArrayList<Int>()
        val outReset = ArrayList<Int>()
        var i = 0
        while (i < 3.0 * rate) {
            val t = i / rate
            if (t in 1.0..1.5) {
                dropped.feed(t, Vec3.ZERO, accel(t))
                dropped.dropRun(t)
                wasReset.reset()
            } else {
                dropped.feed(t, Vec3.ZERO, accel(t)).let { if (it != 0) outDropped += it }
                wasReset.feed(t, Vec3.ZERO, accel(t)).let { if (it != 0) outReset += it }
            }
            i++
        }
        assertEquals(listOf(2), outDropped)
        assertEquals(emptyList<Int>(), outReset)
    }
}

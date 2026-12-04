package com.hayeco.flipspaces.core.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The hand between camera sightings (3 December 2026). The sighting times copy what the phones gave: Mike's Flip 7 in
 * PC VR about 7 a second, 66 to 367 ms apart, 150 to 260 ms late; the fast case about 30 a second.
 */
class SightingGlideTest {
    private val frameMs = 1000.0 / 60.0

    /** Sighting capture times about [meanMs] apart, unevenly, as MediaPipe on the CPU gives them. */
    private fun sightings(meanMs: Int, untilMs: Int, seed: Long): List<Long> {
        val rnd = Random(seed)
        val out = mutableListOf(0L)
        while (out.last() < untilMs) out += out.last() + (meanMs * (0.5 + rnd.nextDouble())).toLong()
        return out
    }

    private class Run(val shown: List<Pair<Long, Float>>)

    /**
     * A hand at [truth] (degrees, by capture time), seen at [times] through a One Euro filter as the Space's aim uses
     * it, arriving [lateMs] after capture, drawn at 60 Hz by [glide] (or by a fixed 25 ms glide when null).
     */
    private fun run(truth: (Long) -> Float, times: List<Long>, lateMs: Long, glide: SightingGlide?, noise: Float = 0f, seed: Long = 1): Run {
        val rnd = Random(seed)
        val euro = OneEuroFilter(0.8f, 0.05f, 1f, 2f)
        val fixed = FixedGlide()
        val out = mutableListOf<Pair<Long, Float>>()
        var next = 0
        var t = times.first() + lateMs.toDouble()
        val end = times.last() + lateMs
        val buf = FloatArray(1)
        while (t <= end) {
            val now = t.toLong()
            while (next < times.size && times[next] + lateMs <= now) {
                val at = times[next]
                val v = euro.filter(truth(at) + (rnd.nextGaussian() * noise).toFloat(), at)
                if (glide != null) glide.sample(floatArrayOf(v), at, now) else fixed.target = v
                next++
            }
            out += now to (glide?.frame(now, buf)?.get(0) ?: fixed.frame(now))
            t += frameMs
        }
        return Run(out)
    }

    /** The glide as it was (1.2.5 to 1.6.62): a fixed 25 ms time constant toward the newest filtered sighting. */
    private class FixedGlide {
        var target = Float.NaN
        private var shown = Float.NaN
        private var lastMs = 0L
        fun frame(now: Long): Float {
            shown = if (shown.isNaN()) target else shown + (target - shown) * (1f - kotlin.math.exp(-(now - lastMs).coerceIn(0L, 100L) / 25f))
            lastMs = now
            return shown
        }
    }

    /** Share of display frames in which the cursor stood (almost) still while the hand swept at [speed] deg/s. */
    private fun stalled(r: Run, speed: Float, fromMs: Long): Double {
        val steps = r.shown.zipWithNext().filter { it.first.first >= fromMs }.map { abs(it.second.second - it.first.second) }
        return steps.count { it < 0.1f * speed / 60f }.toDouble() / steps.size
    }

    @Test
    fun aSweepAtSevenSightingsASecondKeepsMoving() {
        val times = sightings(140, 4000, 7)
        val sweep = { ms: Long -> ms * 0.03f } // 30 degrees a second
        val before = stalled(run(sweep, times, 220, null), 30f, 500)
        val after = stalled(run(sweep, times, 220, SightingGlide(1)), 30f, 500)
        assertTrue("still on ${"%.0f".format(before * 100)} % of frames before, ${"%.0f".format(after * 100)} % after", after < before / 2)
        assertTrue("before ${"%.0f".format(before * 100)} %: the staircase this fixes", before > 0.3)
    }

    @Test
    fun theSweepIsNotDrawnMuchLater() {
        val times = sightings(140, 4000, 7)
        val sweep = { ms: Long -> ms * 0.03f }
        fun lagMs(r: Run): Double {
            // The cursor's average distance behind the hand (degrees) over the speed, from 1 s in.
            val behind = r.shown.filter { it.first > 1220 }.map { (now, v) -> sweep(now - 220) - v }
            return behind.average() / 0.03
        }
        val before = lagMs(run(sweep, times, 220, null))
        val after = lagMs(run(sweep, times, 220, SightingGlide(1)))
        assertTrue("lag ${"%.0f".format(before)} ms before, ${"%.0f".format(after)} ms after", after < before + 30)
    }

    @Test
    fun aStillNoisyHandIsNoLessSteady() {
        val times = sightings(140, 6000, 11)
        val still = { _: Long -> 5f }
        fun spread(r: Run): Double {
            val v = r.shown.filter { it.first > 1500 }.map { it.second.toDouble() }
            val m = v.average()
            return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
        }
        // 0.2 degrees of landmark noise, about what the raw palm showed on the glasses.
        val before = spread(run(still, times, 220, null, noise = 0.2f))
        val after = spread(run(still, times, 220, SightingGlide(1), noise = 0.2f))
        assertTrue("spread ${"%.3f".format(before)} deg before, ${"%.3f".format(after)} after", after <= before * 1.1)
    }

    @Test
    fun atThirtySightingsASecondTheGlideIsTheOldOne() {
        val g = SightingGlide(1)
        var t = 0L
        repeat(30) { g.sample(floatArrayOf(0f), t, t); t += 33 }
        assertEquals(25f, g.glideMs(), 0.01f)
    }

    @Test
    fun theGlideStretchesWithTheInterval() {
        val g = SightingGlide(1)
        var t = 0L
        repeat(30) { g.sample(floatArrayOf(0f), t, t); t += 140 }
        assertEquals(70f, g.glideMs(), 1f)
    }

    @Test
    fun itCarriesOnNoFurtherThanOneInterval() {
        val g = SightingGlide(1, minGlideMs = 0.001f, glideShare = 0f)
        // 10 degrees a second, a sighting every 100 ms.
        for (i in 0..10) g.sample(floatArrayOf(i * 1f), i * 100L, i * 100L)
        assertEquals(10.5f, g.frame(1050)[0], 0.01f)
        // Long after, with no new sighting: held one interval ahead, not run away.
        assertEquals(11f, g.frame(1900)[0], 0.01f)
    }

    @Test
    fun aClosingPinchHoldsTheAim() {
        val g = SightingGlide(1, minGlideMs = 0.001f, glideShare = 0f)
        for (i in 0..9) g.sample(floatArrayOf(i * 1f), i * 100L, i * 100L)
        g.sample(floatArrayOf(10f), 1000, 1000, carry = false)
        assertEquals(10f, g.frame(1080)[0], 0.01f)
    }

    @Test
    fun staleCountsFromArrivalNotCapture() {
        val g = SightingGlide(1)
        // Taken at 1000, arrived 220 ms later, as on the Flip 7 with MediaPipe on the CPU.
        g.sample(floatArrayOf(0f), 1000, 1220)
        assertFalse(g.stale(1400))
        assertTrue(g.stale(1480))
        assertTrue(SightingGlide(1).stale(0))
    }

    @Test
    fun aSightingAlreadyTakenIsNotNew() {
        val g = SightingGlide(1)
        assertTrue(g.isNew(5))
        g.sample(floatArrayOf(1f), 5, 10)
        assertFalse(g.isNew(5))
        assertTrue(g.isNew(6))
        // An older one is ignored.
        g.sample(floatArrayOf(9f), 4, 20)
        assertEquals(1f, g.frame(20)[0], 0f)
    }

    @Test
    fun afterAResetTheHandIsDrawnWhereItIs() {
        val g = SightingGlide(1)
        g.sample(floatArrayOf(0f), 0, 0)
        g.frame(0)
        g.reset()
        g.sample(floatArrayOf(20f), 2000, 2000)
        assertEquals(20f, g.frame(2000)[0], 0f)
    }

    @Test
    fun aLongGapCarriesNoVelocity() {
        val g = SightingGlide(1, minGlideMs = 0.001f, glideShare = 0f)
        g.sample(floatArrayOf(0f), 0, 0)
        g.sample(floatArrayOf(10f), 1000, 1000)
        assertEquals(10f, g.frame(1100)[0], 0.01f)
    }
}

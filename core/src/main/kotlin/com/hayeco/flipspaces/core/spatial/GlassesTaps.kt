package com.hayeco.flipspaces.core.spatial

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Taps on the glasses' frame, read from their own motion sensor: two taps recentre, three open or close the launcher.
 *
 * 1.6.17: ported from Pocket XR for Steam Deck's taps.py as of 0.7.11, which a tester (Pierre Zammit, XREAL XBX A01+)
 * tuned with his recordings; 1.6.12's first port needed firm taps ("they still need a lot of force to register").
 * What sets a tap apart is how suddenly it starts: his taps jumped 0.23 to 0.42 g within 3 ms, plain head movement
 * never over 0.10 g. So a jolt starts at [LOG_G] away from the 30 ms average and ends once it has stayed under it for
 * [SETTLE_S] (the swing after a tap is part of the same jolt). It counts as a tap when it peaked at [TAP_G] or more,
 * jumped [JERK_G] within 3 ms, lasted no longer than [SPIKE_MAX_S], came [QUIET_BEFORE_S] after the last jolt, while
 * the head turned slower than [TURN_MAX]. Taps [TAP_GAP_MIN_S] to [TAP_GAP_MAX_S] apart make a run; once [RUN_END_S]
 * passes, a run of two or three is reported. [sensitivity] (25 to 300 %) divides the jolt and jump a tap needs and the
 * stillness before it, and lets a tap last longer and the head turn faster (by its square root).
 *
 * 1.6.64 (Crr66, bridge test 8, 4 Dec 2026: "tapping twice rapidly does not work"): in his logs a quick second tap
 * comes 147 to 211 ms after the first, 8 to 55 ms after the first one's jolt dies away. All were turned down, as "too
 * soon after other movement" (60 ms of stillness asked) or "too soon after the last tap" (200 ms asked), and the run
 * of one left behind was finished by the next try, so every second try worked. A jolt that jumps [SHARP_JERK_G]
 * within 3 ms is a tap, not a rebound (his rebounds and rattles jump 0.02 to 0.45 g, his second taps 0.8 to 2.6 g),
 * so it no longer needs the stillness, and taps may come [TAP_GAP_MIN_S] apart.
 *
 * Every jolt goes to [onLog] with why it did or didn't count, at most [LOG_MAX] lines a minute.
 */
class GlassesTaps(private val onLog: ((String) -> Unit)? = null) {
    var sensitivity: Int = 100
        set(value) {
            field = value.coerceIn(SENSITIVITY_MIN, SENSITIVITY_MAX)
            val k = 100.0 / field
            tapG = TAP_G * k
            jerkG = JERK_G * k
            logG = minOf(LOG_G, tapG * 0.6)
            // Bridge test 8 (Crr66, bridge test 7: "double tap seems to ignore the slider, no difference between 25 % and
            // 300 %"): his log at 300 % turned real second taps down as "too soon after other movement" (25 to 51 ms
            // still, 60 needed: the first tap's rebound counts as movement, and at 300 % even small rebounds are jolts)
            // and "too long" (242 ms, 150 allowed). The slider moved only the two thresholds his taps already passed. It
            // now sets the stillness before a tap, how long a tap may last and how fast the head may turn too.
            quietBeforeS = QUIET_BEFORE_S * k
            spikeScale = sqrt(1.0 / k)
            turnMax = TURN_MAX * sqrt(1.0 / k)
        }

    private var tapG = TAP_G
    private var jerkG = JERK_G
    private var logG = LOG_G
    private var quietBeforeS = QUIET_BEFORE_S
    private var spikeScale = 1.0
    private var turnMax = TURN_MAX

    private var t0 = 0.0
    private var lastT = Double.NaN
    private val avg = DoubleArray(3)
    private var turn = 0.0
    private val recentT = ArrayDeque<Double>()
    private val recentA = ArrayDeque<DoubleArray>()
    private var quietFrom = -1e9
    private var jolt: Jolt? = null
    /** The peak of the last jolt, g, or 0 when it was a tap. */
    private var lastJoltPeak = 0.0
    private val taps = ArrayList<Double>()
    private val logged = ArrayDeque<Double>()

    private class Jolt(val start: Double, var peak: Double, var jerk: Double, val turn: Double, val quiet: Double, val before: Double, var under: Double?)

    /**
     * 1.6.64: forget the jolt under way and the taps so far (a head shake is under way, [GlassesShake.busy]) but keep the
     * averages, so taps count again as soon as it ends. [reset] here asked [WARMUP_S] more on top.
     */
    fun dropRun(t: Double) {
        jolt?.let { lastJoltPeak = maxOf(lastJoltPeak, it.peak) }
        jolt = null
        taps.clear()
        quietFrom = t
    }

    fun reset() {
        lastT = Double.NaN
        turn = 0.0
        lastJoltPeak = 0.0
        recentT.clear(); recentA.clear()
        quietFrom = -1e9
        jolt = null
        taps.clear()
    }

    /** One report: [t] seconds, [gyro] rad/s, [accel] m/s2. Returns 2 or 3 when a run of that many just ended, else 0. */
    fun feed(t: Double, gyro: Vec3, accel: Vec3): Int {
        val a = doubleArrayOf(accel.x.toDouble(), accel.y.toDouble(), accel.z.toDouble())
        val dt = t - lastT
        if (lastT.isNaN() || !(dt > 0.0 && dt < 0.1)) {
            reset()
            t0 = t
            lastT = t
            a.copyInto(avg)
            recentT.addLast(t); recentA.addLast(a)
            return 0
        }
        lastT = t
        val d = dist(a, avg) / G
        val k = 1.0 - exp(-dt / AVG_S)
        for (i in 0..2) avg[i] += (a[i] - avg[i]) * k
        var old: DoubleArray? = null
        for (i in recentT.indices.reversed()) if (t - recentT[i] >= JERK_S) { old = recentA[i]; break }
        val jump = old?.let { dist(a, it) / G } ?: 0.0
        recentT.addLast(t); recentA.addLast(a)
        while (recentT.size > 2 && t - recentT[1] >= JERK_S) { recentT.removeFirst(); recentA.removeFirst() }
        val w = sqrt((gyro.x * gyro.x + gyro.y * gyro.y + gyro.z * gyro.z).toDouble())
        val turnBefore = turn
        turn += (w - turn) * (1.0 - exp(-dt / TURN_AVG_S))
        if (t - t0 < WARMUP_S) {
            quietFrom = t
            return 0
        }
        val j = jolt
        if (j == null) {
            if (d >= logG) jolt = Jolt(t, d, jump, turnBefore, t - quietFrom, lastJoltPeak, null)
        } else {
            j.peak = maxOf(j.peak, d)
            j.jerk = maxOf(j.jerk, jump)
            if (d >= logG) j.under = null else if (j.under == null) j.under = t
            val under = j.under
            if ((under != null && t - under >= SETTLE_S) || t - j.start > JOLT_CUT_S) {
                jolt = null
                quietFrom = t
                judge(j, (under ?: t) - j.start)
            }
        }
        if (taps.isNotEmpty() && jolt == null && t - taps.last() > RUN_END_S) {
            val n = taps.size
            taps.clear()
            if (n == 2 || n == 3) return n
            log(t, "taps: a run of $n ended: only two or three do something")
        }
        return 0
    }

    private fun judge(j: Jolt, lasted: Double) {
        val gap = if (taps.isEmpty()) null else j.start - taps.last()
        val why = whyNot(j.peak, j.jerk, lasted, j.quiet, j.turn, gap, j.before)
        lastJoltPeak = if (why == null) 0.0 else j.peak
        val verdict = if (why == null) {
            if (gap != null && gap > TAP_GAP_MAX_S) taps.clear()
            taps += j.start
            "a tap, ${taps.size} in this run"
        } else {
            "not a tap: $why"
        }
        log(j.start, "taps: jolt %.2f g (jump %.2f g in 3 ms), %.0f ms, still %.0f ms before, head turning %.0f deg/s, last tap %s before: %s".format(
            java.util.Locale.ROOT, j.peak, j.jerk, lasted * 1000, minOf(j.quiet, 9.99) * 1000, Math.toDegrees(j.turn),
            gap?.let { "%.0f ms".format(java.util.Locale.ROOT, it * 1000) } ?: "none", verdict,
        ))
    }

    /**
     * Why a jolt that peaked at [peak] g, jumped [jerk] g within 3 ms, lasted [lasted] s, came [quiet] s after the last
     * jolt with the head turning [turn] rad/s and [gap] s after the last tap (null for none) is not a tap; null when it is.
     * [before] is the peak of the jolt before it, g, or 0 when that was a tap.
     *
     * 1.6.64: a jolt that jumps [SHARP_JERK_G] within 3 ms needs no stillness before it when it comes after a tap or
     * after movement under a third its size ([SHARP_OVER_BEFORE]). A push let go of at once drops as sharply, but the
     * push before it was more than a third as big.
     */
    internal fun whyNot(peak: Double, jerk: Double, lasted: Double, quiet: Double, turn: Double, gap: Double?, before: Double = 0.0): String? = when {
        peak < tapG -> "too soft (under %.2f g)".format(java.util.Locale.ROOT, tapG)
        jerk < jerkG -> "not sharp (a tap jumps %.2f g within 3 ms)".format(java.util.Locale.ROOT, jerkG)
        lasted >= JOLT_CUT_S || lasted > spikeMax(jerk) -> "too long (a tap is under ${(spikeMax(jerk) * 1000).toInt()} ms)"
        quiet < quietBeforeS && (jerk < SHARP_JERK_G || before * SHARP_OVER_BEFORE > peak) -> "too soon after other movement"
        turn >= turnMax -> "the head was turning"
        gap != null && gap < TAP_GAP_MIN_S -> "too soon after the last tap"
        else -> null
    }

    /**
     * Bridge test 4 (Crr66, VITURE Luma XR through the Glasses Bridge, 1 Dec 2026: "tapping very rarely works"): his firm
     * taps jumped 0.85 to 2.98 g within 3 ms but the frame swung for 170 to 300 ms, so [SPIKE_MAX_S] turned them all down
     * as "too long". A jump that sharp is never head movement (that stays under 0.10 g), so such a jolt may last up to
     * [SHARP_SPIKE_MAX_S].
     */
    private fun spikeMax(jerk: Double): Double =
        minOf((if (jerk >= SHARP_JERK_G) SHARP_SPIKE_MAX_S else SPIKE_MAX_S) * spikeScale, JOLT_CUT_S)

    private fun log(t: Double, line: String) {
        val l = onLog ?: return
        while (logged.isNotEmpty() && t - logged.first() >= 60.0) logged.removeFirst()
        if (logged.size >= LOG_MAX) return
        logged.addLast(t)
        l(line)
    }

    private fun dist(a: DoubleArray, b: DoubleArray): Double {
        val x = a[0] - b[0]; val y = a[1] - b[1]; val z = a[2] - b[2]
        return sqrt(x * x + y * y + z * z)
    }

    companion object {
        const val G = 9.81
        const val LOG_G = 0.15
        const val TAP_G = 0.25
        const val JERK_G = 0.15
        const val JERK_S = 0.003
        const val SETTLE_S = 0.008
        const val SPIKE_MAX_S = 0.15
        /** A jolt still going after this is cut off, and is never a tap. */
        const val JOLT_CUT_S = 0.3
        const val SHARP_JERK_G = 0.5
        const val SHARP_SPIKE_MAX_S = 0.25
        /** 1.6.64: a sharp jolt straight after other movement is a tap when it is this many times bigger. */
        const val SHARP_OVER_BEFORE = 3.0
        const val QUIET_BEFORE_S = 0.06
        val TURN_MAX = Math.toRadians(60.0)
        /** 1.6.64: 0.2 before; Crr66's quick double taps were 147 to 211 ms apart. A tap's own jolts last into its first 60 ms. */
        const val TAP_GAP_MIN_S = 0.12
        const val TAP_GAP_MAX_S = 0.7
        const val RUN_END_S = 0.75
        const val WARMUP_S = 0.5
        const val AVG_S = 0.03
        const val TURN_AVG_S = 0.15
        const val SENSITIVITY_MIN = 25
        const val SENSITIVITY_MAX = 300
        const val LOG_MAX = 120
    }
}

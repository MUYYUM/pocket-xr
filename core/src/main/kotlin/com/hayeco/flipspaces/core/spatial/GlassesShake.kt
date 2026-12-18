package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Bridge test 5 (Crr66, VITURE Luma XR, 2 Dec 2026: "If you have no hands free or have dirty hands, fast shaking the head
 * left/right could also center"): a quick left-right shake of the head recenters, as two taps on the frame do.
 *
 * The turn about "up" is read from the glasses' own motion sensor in any axis layout: up is the accelerometer averaged
 * over [UP_AVG_S], and the turn rate is the gyro along it. A swing is that rate past [swingRad] one way for at least
 * [MIN_SWING_S]; a shake is [SWINGS] swings, each the other way from the last, within [windowS], or [HARD_SWINGS] hard
 * ones ([hardRad], each under [HARD_MAX_ANGLE_RAD]). A swing with as much nodding or tilting ([OFF_AXIS_SHARE]) does
 * not count, a pause of [GAP_S] ends a try, and after a shake nothing counts for [REST_S]. An ordinary "no" turns the
 * head at well under [SWING_RAD_S], so it does not recenter; and like taps it only runs with Taps on the glasses on.
 *
 * 1.6.64 (Crr66, bridge test 8, 4 Dec 2026: "I still don't get it on the first try. Its more like every 2nd try ...
 * short hard shakes that span only a small angle ... do not work"): a short hard shake (left, right, left) is three
 * swings, and four were needed. The swings of a failed try stayed for the whole window, so the next try only had to
 * add the missing one: every second try worked. Now three hard, short swings are a shake on their own, and a try
 * that stops for [GAP_S] is dropped, so each try is judged alone.
 */
class GlassesShake(private val onLog: ((String) -> Unit)? = null) {
    /**
     * Bridge test 7 (Crr66: "even at 300% I need to shake so hard that I get a headache"): the Tap sensitivity slider
     * (25 to 300 %) sets the shake's speed too. The speed a swing needs is [SWING_RAD_S] divided by the square root of
     * sensitivity / 100, so 300 % takes about 80 deg/s and 25 % about 275.
     *
     * Bridge test 8 (Crr66: "300 % still feels too weak"): above 100 % the speed falls with sensitivity itself, not its
     * square root, and the four swings may take longer, so 300 % takes about 46 deg/s within 2.0 s: slow enough that
     * looking left and right quickly may recenter, which is what the top of the slider is for. Below 100 % is as before.
     */
    var sensitivity: Int = 100
        set(value) {
            field = value.coerceIn(GlassesTaps.SENSITIVITY_MIN, GlassesTaps.SENSITIVITY_MAX)
            swingRad = if (field >= 100) SWING_RAD_S * 100.0 / field else SWING_RAD_S * sqrt(100.0 / field)
            windowS = if (field >= 100) WINDOW_S + WINDOW_PER_100_S * (field - 100) / 100.0 else WINDOW_S
            hardRad = maxOf(swingRad * HARD_SHARE, HARD_MIN_RAD_S)
        }

    /** The turn rate a swing needs now, rad/s. */
    var swingRad = SWING_RAD_S
        private set

    /** The time the swings of one shake may take now, s. */
    var windowS = WINDOW_S
        private set

    /** 1.6.64: the turn rate each of [HARD_SWINGS] swings needs to be a shake without a fourth, rad/s. */
    var hardRad = maxOf(SWING_RAD_S * HARD_SHARE, HARD_MIN_RAD_S)
        private set

    /** One counted swing: when it started past [swingRad], which way, its fastest turn (rad/s) and its angle (rad). */
    private class Swing(val t: Double, val sign: Int, var peak: Double, var angle: Double)

    private val up = DoubleArray(3)
    private var haveUp = false
    private var lastT = Double.NaN
    private var swingSign = 0
    private var swingStart = 0.0
    private var swingPeak = 0.0
    private var swingOff = 0.0
    private var swingCounted = false
    private var lastSwingEnd = -1e9
    private var phaseSign = 0
    private var phaseAngle = 0.0
    private val swings = ArrayDeque<Swing>()
    private var restUntil = -1.0
    private var fastSince = Double.NaN
    private var lastFastT = -1e9

    /**
     * Bridge test 6 (Crr66: "when it works, then some seconds after shaking when I didn't expect it"): the shake's own
     * jolts passed as taps, and the tap run recentered once it ended. While the head turns this fast, or did within
     * [BUSY_S], taps are not taken ([GlassesTaps.dropRun]).
     *
     * 1.6.64: only a turn that lasts [MIN_SWING_S] makes it busy, so the brief twitch of a tap on the frame does not
     * throw that tap's own run away, and [BUSY_S] is shorter, so a double tap soon after looking round counts.
     */
    fun busy(t: Double): Boolean = t - lastFastT < BUSY_S

    fun reset() {
        haveUp = false
        lastT = Double.NaN
        swingSign = 0
        swingCounted = false
        lastSwingEnd = -1e9
        phaseSign = 0
        phaseAngle = 0.0
        swings.clear()
        restUntil = -1.0
        fastSince = Double.NaN
        lastFastT = -1e9
    }

    /** One report: [t] seconds, [gyro] rad/s, [accel] in any unit. True when a shake just ended. */
    fun feed(t: Double, gyro: Vec3, accel: Vec3): Boolean {
        val dt = t - lastT
        if (lastT.isNaN() || !(dt > 0.0 && dt < 0.1)) {
            reset()
            lastT = t
            up[0] = accel.x.toDouble(); up[1] = accel.y.toDouble(); up[2] = accel.z.toDouble()
            haveUp = true
            return false
        }
        lastT = t
        // Bridge test 6 (Crr66's log: a shake swings the accelerometer by 200 to 330 %): up is learned only while the
        // head is nearly still, so a shake does not drag it round.
        val rate = sqrt((gyro.x * gyro.x + gyro.y * gyro.y + gyro.z * gyro.z).toDouble())
        if (rate < UP_STILL_RAD_S) {
            val k = 1.0 - exp(-dt / UP_AVG_S)
            up[0] += (accel.x - up[0]) * k
            up[1] += (accel.y - up[1]) * k
            up[2] += (accel.z - up[2]) * k
        }
        val n = sqrt(up[0] * up[0] + up[1] * up[1] + up[2] * up[2])
        if (!haveUp || n < 1e-6) return false
        val ux = up[0] / n; val uy = up[1] / n; val uz = up[2] / n
        val w = gyro.x * ux + gyro.y * uy + gyro.z * uz
        val ox = gyro.x - w * ux; val oy = gyro.y - w * uy; val oz = gyro.z - w * uz
        val off = sqrt(ox * ox + oy * oy + oz * oz)
        // Bridge test 8: taps are held off only from a turn of at least [BUSY_MIN_RAD_S], so a gentle shake at 300 % does
        // not also hold taps off whenever the head turns a little. 1.6.64: and only once it has lasted [MIN_SWING_S].
        if (abs(w) > maxOf(swingRad * BUSY_SHARE, BUSY_MIN_RAD_S)) {
            if (fastSince.isNaN()) fastSince = t
            if (t - fastSince >= MIN_SWING_S) lastFastT = t
        } else {
            fastSince = Double.NaN
        }
        // 1.6.64: the angle of the turn one way, from where it last changed direction, so a big look round is told apart
        // from a short shake.
        val ps = if (w > PHASE_EPS_RAD_S) 1 else if (w < -PHASE_EPS_RAD_S) -1 else 0
        if (ps != 0 && ps != phaseSign) { phaseSign = ps; phaseAngle = 0.0 }
        if (ps != 0) phaseAngle += abs(w) * dt
        if (t < restUntil) return false

        val sign = if (w > swingRad) 1 else if (w < -swingRad) -1 else 0
        if (sign != 0) {
            if (sign != swingSign) {
                endSwing(t)
                swingSign = sign
                swingStart = t
                swingPeak = abs(w)
                swingOff = off
                swingCounted = false
            } else {
                swingPeak = maxOf(swingPeak, abs(w))
                swingOff = maxOf(swingOff, off)
            }
            // A swing is counted once it has lasted [MIN_SWING_S] (a tap's twitch does not), so the last one of a shake
            // ends it without waiting for it to finish.
            if (!swingCounted && t - swingStart >= MIN_SWING_S && swingOff < swingPeak * OFF_AXIS_SHARE) {
                // 1.6.64: a swing after a pause of [GAP_S] starts a new try; the old one's swings do not help it.
                if (swings.isNotEmpty() && swingStart - lastSwingEnd > GAP_S) dropSwings()
                swingCounted = true
                // The same way as the last counted swing (it slowed and went on): still that swing.
                if (swings.lastOrNull()?.sign != sign) swings.addLast(Swing(swingStart, sign, swingPeak, phaseAngle))
            }
            if (swingCounted) swings.lastOrNull()?.takeIf { it.sign == sign }?.let {
                it.peak = maxOf(it.peak, swingPeak)
                it.angle = maxOf(it.angle, phaseAngle)
            }
        } else if (abs(w) < swingRad * 0.5) {
            endSwing(t)
        }
        if (swings.isNotEmpty() && (t - swings.first().t > windowS || (swingSign == 0 && t - lastSwingEnd > GAP_S))) dropSwings()

        val hard = swings.size >= HARD_SWINGS &&
            swings.takeLast(HARD_SWINGS).all { it.peak >= hardRad && it.angle <= HARD_MAX_ANGLE_RAD }
        if (swings.size >= SWINGS || hard) {
            onLog?.invoke("shake: %d%s swings in %.0f ms, the head turning up to %.0f deg/s, each swing up to %.0f deg: recenter".format(
                java.util.Locale.ROOT, swings.size, if (hard && swings.size < SWINGS) " hard" else "",
                (t - swings.first().t) * 1000, Math.toDegrees(swings.maxOf { it.peak }),
                Math.toDegrees(swings.maxOf { it.angle }),
            ))
            swings.clear()
            swingSign = 0
            swingCounted = false
            restUntil = t + REST_S
            return true
        }
        return false
    }

    private fun dropSwings() {
        // A near miss is logged once, so a tester's logs show shakes that were too slow, too few or too wide.
        if (swings.size >= 2) onLog?.invoke("shake: only %d swings (%d, or %d past %.0f deg/s and under %.0f deg each) within %.1f s past %.0f deg/s, up to %.0f deg/s and %.0f deg: no recenter".format(
            java.util.Locale.ROOT, swings.size, SWINGS, HARD_SWINGS, Math.toDegrees(hardRad), Math.toDegrees(HARD_MAX_ANGLE_RAD),
            windowS, Math.toDegrees(swingRad), Math.toDegrees(swings.maxOf { it.peak }), Math.toDegrees(swings.maxOf { it.angle }),
        ))
        swings.clear()
    }

    private fun endSwing(t: Double) {
        if (swingSign != 0) {
            // A swing that had as much nod or tilt as turn was not a shake: it is taken back.
            if (swingCounted && swingOff >= swingPeak * OFF_AXIS_SHARE && swings.lastOrNull()?.sign == swingSign) swings.removeLast()
            lastSwingEnd = t
        }
        swingSign = 0
        swingCounted = false
    }

    companion object {
        /**
         * About 137 deg/s at 100 % ([sensitivity] scales it). Bridge test 6: Crr66's shakes peaked at 3 to 4 rad/s and 3.0 (bridge test 5) missed most;
         * a plain "no" (about 115 deg/s) or looking around stays under it.
         */
        const val SWING_RAD_S = 2.4
        const val SWINGS = 4
        /** Bridge test 7: 1.2 s before; a third of Crr66's recenters took 1.0 to 1.2 s, so slower shakes missed. */
        const val WINDOW_S = 1.6
        /** Bridge test 8: the window grows by this for each 100 % over 100, so 2.0 s at 300 %. */
        const val WINDOW_PER_100_S = 0.2
        const val REST_S = 1.5
        const val OFF_AXIS_SHARE = 0.7
        const val UP_AVG_S = 0.5
        /** Up is learned only while the head turns slower than this. */
        const val UP_STILL_RAD_S = 0.6
        /** Taps are held off while the head turns past this share of [SWING_RAD_S], and for [BUSY_S] after. */
        const val BUSY_SHARE = 0.75
        /** 1.6.64: 0.8 s before, which with the taps' warm-up kept taps off for 1.3 s after any brisk turn. */
        const val BUSY_S = 0.5
        /** Bridge test 8: about 60 deg/s, what bridge test 7 held taps off from at 300 %. */
        const val BUSY_MIN_RAD_S = 1.05

        /**
         * 1.6.64: a swing must stay past its speed this long. A human shake does for 40 ms or more even at 6 a second;
         * the twitch from a tap on the frame lasts a few ms. 10 reports at the bridge's 505 a second.
         */
        const val MIN_SWING_S = 0.02
        /** 1.6.64: three swings in a row are a shake when each is this hard ... */
        const val HARD_SWINGS = 3
        /** ... this share of [swingRad] ... */
        const val HARD_SHARE = 1.4
        /** ... and never under about 137 deg/s (bridge test 6's speed at 100 %), wherever the slider is ... */
        const val HARD_MIN_RAD_S = 2.4
        /**
         * ... and each turns the head no more than about 40 degrees, so looking left, right and back is not a shake.
         * Crr66's shakes (3 to 4 rad/s, 3.5 a second) turn about 18 degrees a swing.
         */
        val HARD_MAX_ANGLE_RAD = Math.toRadians(40.0)
        /**
         * 1.6.64: a turn that drops under half [swingRad] for this long ends the try. Between the swings of a shake it
         * does so for about 0.1 s, even at 0.85 shakes a second at 300 %.
         */
        const val GAP_S = 0.3
        /** The angle of a turn is counted from when the head turns faster than this one way (about 11 deg/s). */
        const val PHASE_EPS_RAD_S = 0.2
    }
}

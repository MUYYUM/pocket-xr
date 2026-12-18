package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * 1.6.84: a slow yaw hold from the magnetometer ([FusionSettings.magYaw], a Developer switch, off by default).
 *
 * The calibrated field, turned into the room by the fusion's pose, should point the same way all session. After the
 * start gate (and again after each recenter) [FusionSettings.magRefS] seconds of a slow head take the field's heading,
 * size and dip as the reference. From then on, each reading whose size and dip still agree with the reference (so no
 * desk lamp, laptop or steel frame is bending it) pulls the pose's yaw back toward the reference heading with a time
 * constant of [FusionSettings.magTauS], never faster than [FusionSettings.magMaxRate]. Roll and pitch are left to
 * gravity. A reading that disagrees is counted and dropped, so indoors the hold simply does nothing more often.
 *
 * Nothing here has been tried on glasses yet: which way the factory turn from the magnetometer's axes to the gyro's
 * goes is not known, so [diagnose] measures the spread of the dip both ways ([line]); the right way keeps it small as
 * the head turns and nods, the wrong way does not, and the dip check then refuses its readings.
 */
class MagYaw {
    private var lastNs = Long.MIN_VALUE
    private var lp: Vec3? = null
    private var refSum = Vec3.ZERO
    private var refS = 0f
    private var refHeading = Float.NaN
    private var refNorm = 0f
    private var refDip = 0f

    var accepted = 0L
        private set
    var rejectedMoving = 0L
        private set
    var rejectedSize = 0L
        private set
    var rejectedDip = 0L
        private set
    var rejectedFlat = 0L
        private set

    /** The last accepted reading's yaw error (degrees, + when the pose has turned right of the reference). */
    var lastErrDeg = Float.NaN
        private set

    /** Yaw the hold has turned the pose by since the reference, degrees. */
    var appliedDeg = 0.0
        private set

    val hasReference: Boolean get() = !refHeading.isNaN()

    private val dipHamilton = Spread()
    private val dipTransposed = Spread()

    /** Starts the reference over (a recenter, or the fusion's reset); the dip spreads are kept. */
    fun reset() {
        lastNs = Long.MIN_VALUE
        lp = null
        refSum = Vec3.ZERO
        refS = 0f
        refHeading = Float.NaN
        refNorm = 0f
        refDip = 0f
        lastErrDeg = Float.NaN
        appliedDeg = 0.0
    }

    /** Records the dip of [head] (Hamilton) and [headT] (transposed) under the pose [q], while the head is slower than [maxGyro]. */
    fun diagnose(q: Quat, head: Vec3, headT: Vec3, omega: Vec3, maxGyro: Float) {
        if (omega.length > maxGyro) return
        dipOf(q.rotate(head))?.let { dipHamilton.add(it) }
        dipOf(q.rotate(headT))?.let { dipTransposed.add(it) }
    }

    /**
     * One calibrated reading [head] (head axes) at [ns], with the pose [q] and the head's rate [omega]. Returns the
     * small turn about the room's up to apply to the pose (`turn * q`), or null for none.
     */
    fun step(q: Quat, head: Vec3, omega: Vec3, ns: Long, s: FusionSettings): Quat? {
        val dt = if (lastNs == Long.MIN_VALUE) -1f else (ns - lastNs) / 1e9f
        lastNs = ns
        val w = q.rotate(head)
        if (!(dt > 0f && dt < GAP_S) || lp == null) {
            lp = w
            return null
        }
        val f = lp!! + (w - lp!!) * (dt / (LOW_PASS_S + dt))
        lp = f
        if (omega.length > s.magMaxGyro) {
            rejectedMoving++
            return null
        }
        val norm = f.length
        val dip = dipOf(f) ?: return null
        val flat = sqrt(f.x * f.x + f.z * f.z)
        if (flat < MIN_FLAT * norm) {
            rejectedFlat++
            return null
        }
        if (refHeading.isNaN()) {
            refSum += f * dt
            refS += dt
            if (refS >= s.magRefS) {
                val m = refSum * (1f / refS)
                refNorm = m.length
                refDip = dipOf(m) ?: 0f
                refHeading = atan2(m.x, m.z)
            }
            return null
        }
        // Both the smoothed field and this reading must agree, so the low pass's way from a good field to a bent one is not taken.
        if (abs(norm / refNorm - 1f) > s.magNormTol || abs(w.length / refNorm - 1f) > s.magNormTol) {
            rejectedSize++
            return null
        }
        if (abs(dip - refDip) > s.magDipTolDeg || abs((dipOf(w) ?: dip) - refDip) > s.magDipTolDeg * 2f) {
            rejectedDip++
            return null
        }
        // A turn of the pose by +a about up turns the field's heading atan2(x, z) by +a too.
        val err = wrapRad(atan2(f.x, f.z) - refHeading)
        lastErrDeg = err * RAD
        accepted++
        val cap = s.magMaxRate * dt
        val c = (err * dt / s.magTauS).coerceIn(-cap, cap)
        appliedDeg += c * RAD
        return Quat.axisAngle(Vec3.UP, -c)
    }

    fun line(reports: Long, hasCalibration: Boolean, on: Boolean): String {
        if (reports == 0L) return "head magnetometer: no magnetometer readings"
        if (!hasCalibration) return "head magnetometer: $reports readings, but no magnetometer calibration from the glasses"
        val ref = if (hasReference) String.format(java.util.Locale.ROOT, "reference size %.1f dip %.1f deg", refNorm, refDip) else "no reference yet"
        val dips = String.format(
            java.util.Locale.ROOT, "dip spread %.2f deg one way (%d), %.2f deg the other (%d)",
            dipHamilton.std(), dipHamilton.n, dipTransposed.std(), dipTransposed.n,
        )
        val hold = if (!on) "yaw hold off" else String.format(
            java.util.Locale.ROOT, "yaw hold on: %d accepted, %d moving, %d size, %d dip, %d flat; last error %.2f deg, turned %.2f deg",
            accepted, rejectedMoving, rejectedSize, rejectedDip, rejectedFlat, lastErrDeg, appliedDeg,
        )
        return "head magnetometer: $reports readings, $ref, $dips (the hold uses the other way), $hold"
    }

    private class Spread {
        var n = 0L
        private var mean = 0.0
        private var m2 = 0.0
        fun add(v: Float) {
            n++
            val d = v - mean
            mean += d / n
            m2 += d * (v - mean)
        }
        fun std(): Float = if (n < 2) Float.NaN else sqrt(m2 / (n - 1)).toFloat()
    }

    companion object {
        /** The field's low pass, seconds. */
        const val LOW_PASS_S = 0.2f
        /** A gap longer than this between readings starts the low pass over, seconds. */
        const val GAP_S = 0.5f
        /** A field closer to vertical than this share of its size has no heading worth reading. */
        const val MIN_FLAT = 0.1f

        /** The field's angle from the room's up, degrees, or null for a zero field. */
        fun dipOf(v: Vec3): Float? {
            val n = v.length
            if (!(n > 0f) || !n.isFinite()) return null
            return acos((v.y / n).coerceIn(-1f, 1f)) * RAD
        }

        fun wrapRad(a: Float): Float {
            var x = a
            val tau = (2.0 * Math.PI).toFloat()
            while (x > Math.PI) x -= tau
            while (x < -Math.PI) x += tau
            return x
        }
    }
}

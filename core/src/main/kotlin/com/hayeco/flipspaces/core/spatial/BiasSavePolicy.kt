package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs

/**
 * 0.5.15: what of the gyro bias is saved for the next session.
 * 0.5.14 saved the worn bias every minute of learning, so the walk it took (y 0.3 to 0.66 deg/s off)
 * became the next session's seed. Now:
 * - a bias the static detector measured this session is saved as the static bias;
 * - a worn bias is saved only when it is within [maxFromStaticRadS] per axis of the last static one,
 *   and never when no static one is known.
 */
object BiasSavePolicy {
    const val MAX_FROM_STATIC = 0.003f

    data class Save(val static: Vec3?, val worn: Vec3?, val line: String)

    fun decide(bias: Vec3, staticBias: Vec3?, staticThisSession: Boolean, maxFromStaticRadS: Float = MAX_FROM_STATIC): Save {
        val static = if (staticThisSession) staticBias else null
        if (staticBias == null) {
            return Save(static, null, "gyro bias: worn bias %s not saved (no static bias known to check it against)".format(java.util.Locale.ROOT, fmt(bias)))
        }
        val d = bias - staticBias
        val near = abs(d.x) <= maxFromStaticRadS && abs(d.y) <= maxFromStaticRadS && abs(d.z) <= maxFromStaticRadS
        val worn = if (near) bias else null
        val line = buildString {
            append("gyro bias: ")
            if (static != null) append("static %s saved; ".format(java.util.Locale.ROOT, fmt(static)))
            append(
                if (near) "worn %s saved (%s from the static one)".format(java.util.Locale.ROOT, fmt(bias), fmt(d))
                else "worn %s not saved: %s from the static one, over %.4f rad/s".format(java.util.Locale.ROOT, fmt(bias), fmt(d), maxFromStaticRadS),
            )
        }
        return Save(static, worn, line)
    }

    /**
     * 1.6.65 (Josh, 5 Dec 2026, an XREAL Aura on a Galaxy S23+, his log): glasses that never lie still on a table have no
     * static bias, so no worn bias was ever saved, and each session started from 0. His Aura's gyro turns about 0.53 deg/s
     * by itself (worn bias y -0.0093 rad/s), so every re-plug drifted left for a minute or two until the rested yaw windows
     * learned it again. In his log the worn bias settled at -0.0091 to -0.0094 after 28 yaw updates, moved under 0.0002
     * rad/s a minute from then, and came out the same in the next session (-0.0085 and still learning, then -0.0089).
     *
     * So with no static bias known, a worn bias is saved as the next session's start once it has [SETTLED_UPDATES] yaw
     * updates behind it and moved at most [SETTLED_MOVE] rad/s on every axis over the last minute ([minuteAgo]). 0.5.14's
     * walked bias (0.3 to 0.66 deg/s off) moved far more than that a minute, so it would not have been saved.
     */
    const val SETTLED_UPDATES = 15
    const val SETTLED_MOVE = 0.001f

    fun settled(bias: Vec3, minuteAgo: Vec3?, staticBias: Vec3?, yawUpdates: Int, maxMove: Float = SETTLED_MOVE): Vec3? {
        if (staticBias != null || minuteAgo == null || yawUpdates < SETTLED_UPDATES) return null
        val d = bias - minuteAgo
        return if (abs(d.x) <= maxMove && abs(d.y) <= maxMove && abs(d.z) <= maxMove) bias else null
    }

    private fun fmt(v: Vec3) = "%.5f, %.5f, %.5f".format(java.util.Locale.ROOT, v.x, v.y, v.z)
}

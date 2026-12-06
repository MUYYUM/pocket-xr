package com.hayeco.flipspaces.core.spatial

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

enum class GlassesGesture(val key: String, val label: String) {
    TAP_SINGLE("tap_single", "轻敲 1 下"),
    TAP_DOUBLE("tap_double", "轻敲 2 下"),
    TAP_TRIPLE("tap_triple", "轻敲 3 下"),
    TAP_HEAVY("tap_heavy", "重敲 1 下"),
    TAP_LEFT("tap_left", "敲左镜腿(双敲)"),
    TAP_RIGHT("tap_right", "敲右镜腿(双敲)"),
    HEAD_SHAKE("head_shake", "快速摇头"),
}

enum class TapSide { UNKNOWN, LEFT, RIGHT }

data class DetectedGesture(
    val gesture: GlassesGesture,
    val side: TapSide = TapSide.UNKNOWN,
    val peakRadS: Float = 0f,
)

/**
 * 2.6.0: Recognizes temple taps (single/double/triple/heavy + left/right temple) and deliberate
 * horizontal head shakes from 60 Hz+ VITURE Pro Gen1 / XR glasses IMU streams.
 */
class GlassesGestureDetector {
    var sensitivityPct: Int = 100
        set(value) {
            field = value.coerceIn(50, 200)
        }

    var invertSidePolarity: Boolean = false
    var sideDoubleTapEnabled: Boolean = true

    private data class TapEvent(
        val startS: Double,
        val heavy: Boolean,
        val side: TapSide,
        val peakRadS: Float,
    )

    private class Jolt(
        val startS: Double,
        val preTurnRadS: Double,
        val quietBeforeS: Double,
        var peakOmega: Double,
        var peakJerk: Double,
        var peakAccelG: Double,
        var sideAccum: Double,
        var firstSignedOmegaY: Double,
        var underSince: Double?,
    )

    private var lastT = Double.NaN
    private var prevGyro: Vec3? = null
    private val avgAccel = DoubleArray(3)
    private var slowTurn = 0.0
    private var quietSince = 0.0
    private var jolt: Jolt? = null
    private val tapRun = ArrayList<TapEvent>(4)

    // Head-shake state machine
    private var shakeLastSign = 0
    private var shakeAccumRad = 0.0
    private var shakePeakRate = 0.0
    private var shakeHalfCount = 0
    private var shakeWindowStart = 0.0
    private var shakeLastFlip = 0.0
    private var shakeCooldownUntil = -1e9

    fun reset() {
        lastT = Double.NaN
        prevGyro = null
        avgAccel.fill(0.0)
        slowTurn = 0.0
        quietSince = 0.0
        jolt = null
        tapRun.clear()
        resetShake()
    }

    private fun resetShake() {
        shakeLastSign = 0
        shakeAccumRad = 0.0
        shakePeakRate = 0.0
        shakeHalfCount = 0
        shakeWindowStart = 0.0
        shakeLastFlip = 0.0
    }

    fun feed(timestampNs: Long, gyro: Vec3, accel: Vec3): DetectedGesture? {
        val t = timestampNs / 1e9
        val dt = if (lastT.isNaN()) -1.0 else (t - lastT)
        if (lastT.isNaN() || dt <= 0.0 || dt > 0.2) {
            reset()
            lastT = t
            prevGyro = gyro
            avgAccel[0] = accel.x.toDouble()
            avgAccel[1] = accel.y.toDouble()
            avgAccel[2] = accel.z.toDouble()
            quietSince = t
            return null
        }
        lastT = t

        val scale = 100.0 / sensitivityPct.coerceIn(50, 200)
        val omega = gyro.length.toDouble()
        val prevG = prevGyro ?: gyro
        prevGyro = gyro
        val dgx = (gyro.x - prevG.x).toDouble()
        val dgy = (gyro.y - prevG.y).toDouble()
        val dgz = (gyro.z - prevG.z).toDouble()
        val jerk = sqrt(dgx * dgx + dgy * dgy + dgz * dgz) / dt

        val ka = 1.0 - exp(-dt / 0.04)
        avgAccel[0] += (accel.x - avgAccel[0]) * ka
        avgAccel[1] += (accel.y - avgAccel[1]) * ka
        avgAccel[2] += (accel.z - avgAccel[2]) * ka
        val ax = accel.x - avgAccel[0]
        val ay = accel.y - avgAccel[1]
        val az = accel.z - avgAccel[2]
        val accelDeltaG = sqrt(ax * ax + ay * ay + az * az) / 9.81

        val preTurn = slowTurn
        slowTurn += (omega - slowTurn) * (1.0 - exp(-dt / 0.14))

        // 1. Check horizontal head shake (rapid yaw reversal >= 3 half-cycles in 1.2s)
        val gy = gyro.y.toDouble()
        val pitchRollMag = sqrt((gyro.x * gyro.x + gyro.z * gyro.z).toDouble())
        val shakeRateMin = 1.55 * scale
        if (t >= shakeCooldownUntil && pitchRollMag < 1.35) {
            if (abs(gy) >= 0.45 * scale) {
                val sign = if (gy > 0.0) 1 else -1
                if (shakeLastSign == 0) {
                    shakeLastSign = sign
                    shakeAccumRad = gy * dt
                    shakePeakRate = abs(gy)
                    shakeWindowStart = t
                    shakeLastFlip = t
                    shakeHalfCount = 0
                } else if (sign == shakeLastSign) {
                    shakeAccumRad += gy * dt
                    shakePeakRate = maxOf(shakePeakRate, abs(gy))
                } else {
                    if (abs(shakeAccumRad) >= 0.13 && shakePeakRate >= shakeRateMin && t - shakeLastFlip <= 0.45) {
                        shakeHalfCount++
                        shakeLastFlip = t
                        shakeLastSign = sign
                        shakeAccumRad = gy * dt
                        shakePeakRate = abs(gy)
                        if (shakeHalfCount >= 3 && t - shakeWindowStart <= 1.25) {
                            resetShake()
                            tapRun.clear()
                            jolt = null
                            shakeCooldownUntil = t + 1.5
                            return DetectedGesture(GlassesGesture.HEAD_SHAKE, TapSide.UNKNOWN, omega.toFloat())
                        }
                    } else {
                        shakeLastSign = sign
                        shakeAccumRad = gy * dt
                        shakePeakRate = abs(gy)
                        shakeWindowStart = t
                        shakeLastFlip = t
                        shakeHalfCount = 0
                    }
                }
            } else if (shakeLastSign != 0 && t - shakeLastFlip > 0.45) {
                resetShake()
            }
        } else if (shakeLastSign != 0 && t - shakeLastFlip > 0.45) {
            resetShake()
        }

        // 2. Check short temple tap impulse
        val startGate = minOf(0.32 * scale, 0.36)
        val startJerk = 10.0 * scale
        val accelStartG = 0.20 * scale
        val activeJ = jolt
        val torqueSignal = (-gyro.y * 0.78 + -gyro.z * 0.22) * (if (invertSidePolarity) -1.0 else 1.0)
        if (activeJ == null) {
            val triggered = (omega >= startGate && jerk >= startJerk) || accelDeltaG >= accelStartG
            if (triggered) {
                jolt = Jolt(
                    startS = t,
                    preTurnRadS = preTurn,
                    quietBeforeS = t - quietSince,
                    peakOmega = omega,
                    peakJerk = jerk,
                    peakAccelG = accelDeltaG,
                    sideAccum = torqueSignal,
                    firstSignedOmegaY = torqueSignal,
                    underSince = null,
                )
            } else if (omega < 0.22 * scale && accelDeltaG < 0.12 * scale) {
                // steady background
            } else {
                quietSince = t
            }
        } else {
            activeJ.peakOmega = maxOf(activeJ.peakOmega, omega)
            activeJ.peakJerk = maxOf(activeJ.peakJerk, jerk)
            activeJ.peakAccelG = maxOf(activeJ.peakAccelG, accelDeltaG)
            if (t - activeJ.startS <= 0.045) {
                activeJ.sideAccum += torqueSignal * 0.4
            }
            val inSpike = omega >= startGate * 0.75 || accelDeltaG >= accelStartG * 0.75
            if (inSpike) {
                activeJ.underSince = null
            } else if (activeJ.underSince == null) {
                activeJ.underSince = t
            }
            val ended = (activeJ.underSince != null && t - activeJ.underSince!! >= 0.018) || (t - activeJ.startS >= 0.18)
            if (ended) {
                val duration = (activeJ.underSince ?: t) - activeJ.startS
                jolt = null
                quietSince = t
                judgeJolt(activeJ, duration, scale)
            }
        }

        if (tapRun.isNotEmpty() && jolt == null && t - tapRun.last().startS >= RUN_END_S) {
            val run = tapRun.toList()
            tapRun.clear()
            return resolveRun(run)
        }
        return null
    }

    private fun judgeJolt(j: Jolt, durationS: Double, scale: Double) {
        val omegaNeed = 0.42 * scale
        val jerkNeed = 12.0 * scale
        val accelNeed = 0.22 * scale
        val validRot = j.peakOmega >= omegaNeed && j.peakJerk >= jerkNeed
        val validAcc = j.peakAccelG >= accelNeed
        if ((!validRot && !validAcc) || durationS > 0.15) return
        val minQuiet = if (tapRun.isEmpty()) 0.08 else 0.045
        if (j.preTurnRadS > 0.85 || j.quietBeforeS < minQuiet) return
        val lastGap = if (tapRun.isEmpty()) Double.MAX_VALUE else j.startS - tapRun.last().startS
        if (lastGap < 0.11) return
        if (tapRun.isNotEmpty() && lastGap > TAP_GAP_MAX_S) tapRun.clear()

        val heavy = (j.peakOmega >= 1.50 * scale && j.peakJerk >= 38.0 * scale) || j.peakAccelG >= 1.05 * scale
        val sideGate = 0.18 * scale
        val side = when {
            j.firstSignedOmegaY > sideGate || j.sideAccum > sideGate * 1.4 -> TapSide.LEFT
            j.firstSignedOmegaY < -sideGate || j.sideAccum < -sideGate * 1.4 -> TapSide.RIGHT
            else -> TapSide.UNKNOWN
        }
        tapRun += TapEvent(j.startS, heavy, side, j.peakOmega.toFloat())
    }

    private fun resolveRun(run: List<TapEvent>): DetectedGesture? {
        if (run.isEmpty()) return null
        val peak = run.maxOf { it.peakRadS }
        if (run.size == 1) {
            val ev = run[0]
            return if (ev.heavy) {
                DetectedGesture(GlassesGesture.TAP_HEAVY, ev.side, peak)
            } else {
                DetectedGesture(GlassesGesture.TAP_SINGLE, ev.side, peak)
            }
        }
        if (run.size == 2) {
            val leftVotes = run.count { it.side == TapSide.LEFT }
            val rightVotes = run.count { it.side == TapSide.RIGHT }
            val side = when {
                leftVotes > rightVotes -> TapSide.LEFT
                rightVotes > leftVotes -> TapSide.RIGHT
                else -> run[0].side
            }
            if (sideDoubleTapEnabled && side == TapSide.LEFT) {
                return DetectedGesture(GlassesGesture.TAP_LEFT, TapSide.LEFT, peak)
            }
            if (sideDoubleTapEnabled && side == TapSide.RIGHT) {
                return DetectedGesture(GlassesGesture.TAP_RIGHT, TapSide.RIGHT, peak)
            }
            return DetectedGesture(GlassesGesture.TAP_DOUBLE, side, peak)
        }
        return DetectedGesture(GlassesGesture.TAP_TRIPLE, TapSide.UNKNOWN, peak)
    }

    companion object {
        private const val TAP_GAP_MAX_S = 0.45
        private const val RUN_END_S = 0.46
    }
}

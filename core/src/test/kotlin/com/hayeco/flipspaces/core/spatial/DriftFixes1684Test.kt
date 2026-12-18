package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 1.6.84 (Mike: use the glasses' temperature table, the magnetometer, and be stricter about learning the bias): the
 * table and magnetometer calibration from the factory JSON, the gyro corrected by the table's change of bias, the worn
 * yaw learning held while the table is in use, and the magnetometer's slow yaw hold. None of it tried on glasses yet.
 */
class DriftFixes1684Test {
    private val g = 9.81f
    private val stepNs = 1_000_000L

    /** Points from Mike's Aura's own calibration (24 to 43 C), cut to four, under a made-up serial. */
    private val json = """
        {"FSN": "TEST00002", "IMU": {"device_1": {
          "bias_temperature": 25.955,
          "gyro_bias_temp_data": [
            {"bias": [-0.000185, -0.003241, -0.003610], "temp": 24.0},
            {"bias": [-0.000195, -0.003262, -0.003497], "temp": 24.99},
            {"bias": [-0.000300, -0.003600, -0.003900], "temp": 35.0},
            {"bias": [-0.000350, -0.003850, -0.004200], "temp": 43.06}
          ],
          "mag_bias": [550.5, 657.27, -297.56],
          "scale_mag": [1.0, 1.0442, 1.0439],
          "gyro_q_mag": [-0.299, 0.0445, 0.0093, 0.9532]
        }}}
    """.trimIndent()

    @Test
    fun theTableAndMagnetometerCalibrationParse() {
        val c = FactoryCalibration.parse(json)
        assertNotNull("a calibration with only the table and magnetometer still counts", c)
        c!!
        assertNull(c.gyroMatrix)
        assertNull(c.displayMount)
        val t = c.gyroTempTable!!
        assertEquals(4, t.size)
        assertEquals(24f, t.minC, 1e-3f)
        assertEquals(43.06f, t.maxC, 1e-3f)
        assertEquals(25.955f, t.referenceC, 1e-3f)
        val m = c.mag!!
        assertEquals(550.5f, m.bias.x, 1e-3f)
        assertEquals(1.0442f, m.scale.y, 1e-4f)
        assertTrue("about a 35 deg turn", m.toGyro.angleTo(Quat.IDENTITY) in 30f..40f)
        assertTrue(c.line(), c.line().contains("gyro temperature table 4 points"))
    }

    @Test
    fun theTableInterpolatesAndHoldsItsEnds() {
        val t = GyroTempTable(floatArrayOf(40f, 20f), listOf(Vec3(0f, 0.003f, 0f), Vec3(0f, 0.001f, 0f)), 20f)
        assertEquals(0.001f, t.biasAt(20f).y, 1e-7f)
        assertEquals(0.002f, t.biasAt(30f).y, 1e-7f)
        assertEquals(0.001f, t.biasAt(5f).y, 1e-7f)
        assertEquals(0.003f, t.biasAt(60f).y, 1e-7f)
        assertEquals(0f, t.delta(20f).y, 1e-7f)
        assertEquals(0.0015f, t.delta(35f).y, 1e-7f)
    }

    @Test
    fun aTableWithBadPointsIsLeftOut() {
        assertNull(GyroTempTable.parse(mapOf("gyro_bias_temp_data" to listOf(mapOf("bias" to listOf(0.0, 0.0, 0.0), "temp" to 25.0)))))
        val t = GyroTempTable.parse(
            mapOf(
                "gyro_bias_temp_data" to listOf(
                    mapOf("bias" to listOf(0.0, 0.001, 0.0), "temp" to 20.0),
                    mapOf("bias" to listOf(0.0, 9.0, 0.0), "temp" to 30.0),
                    mapOf("bias" to listOf(0.0, 0.003, 0.0), "temp" to 40.0),
                ),
            ),
        )!!
        assertEquals("the 9 rad/s point is dropped", 2, t.size)
        assertEquals("no bias_temperature: the middle", 30f, t.referenceC, 1e-4f)
    }

    private fun still(f: HeadFusion, seconds: Float, rawGyro: Vec3, tempC: Float, startNs: Long = 0L): Long {
        var t = startNs
        repeat((seconds * 1000).toInt()) {
            f.update(ImuReport(0, t, ImuReportType.IMU, rawGyro, Vec3(0f, g, 0f), Vec3.ZERO, tempC))
            t += stepNs
        }
        return t
    }

    private val table = GyroTempTable(floatArrayOf(20f, 40f), listOf(Vec3(0f, 0.001f, 0f), Vec3(0f, 0.003f, 0f)), 20f)

    /**
     * Warm glasses at 40 C whose gyro rests at the table's 0.003: with the table, the bias the fusion measures is the
     * reference temperature's 0.001, so the bias it keeps (and saves) does not move as the glasses warm.
     */
    @Test
    fun theTableTakesTheWarmUpChangeOffTheGyro() {
        val raw = Vec3(0f, 0.003f, 0f)
        val with = HeadFusion(FusionSettings(gyroTempTable = table))
        still(with, 10f, raw, 40f)
        assertTrue(with.tempActive)
        assertEquals(0.001f, with.gyroBias.y, 2e-4f)
        assertTrue(with.tempLine(), with.tempLine().contains("gyro corrected by"))
        val without = HeadFusion(FusionSettings())
        still(without, 10f, raw, 40f)
        assertEquals(0.003f, without.gyroBias.y, 2e-4f)
    }

    /** A source whose temperature is not Celsius (far outside the table) is left alone. */
    @Test
    fun aTemperatureFarOutsideTheTableIsNotUsed() {
        val f = HeadFusion(FusionSettings(gyroTempTable = table))
        still(f, 10f, Vec3(0f, 0.003f, 0f), 3000f)
        assertTrue(!f.tempActive)
        assertEquals(0.003f, f.gyroBias.y, 2e-4f)
        assertTrue(f.tempLine(), f.tempLine().contains("outside the table"))
    }

    /** With the table in use and the bias measured at rest, the worn yaw learning is held; without the table it is not. */
    @Test
    fun theTableHoldsTheWornYawLearning() {
        val f = HeadFusion(FusionSettings(gyroTempTable = table))
        still(f, 10f, Vec3(0f, 0.002f, 0f), 30f)
        assertTrue(f.tempLine(), f.tempLine().contains("held"))
        val off = HeadFusion(FusionSettings(gyroTempTable = table, tempHoldsWornYaw = false))
        still(off, 10f, Vec3(0f, 0.002f, 0f), 30f)
        assertTrue(off.tempLine(), off.tempLine().contains("as before"))
    }

    // ---- the magnetometer ----

    private val field = Vec3(0.25f, -0.4f, 0.1f)

    /** Feeds [seconds] of the room's [field] at 100 Hz as the head axes see it under [truth], into [hold] at the pose [pose]. */
    private fun feed(hold: MagYaw, pose: Quat, truth: Quat, seconds: Float, startNs: Long, s: FusionSettings, scale: Float = 1f): Pair<Quat, Long> {
        var q = pose
        var t = startNs
        repeat((seconds * 100).toInt()) {
            val head = truth.conjugate().rotate(field * scale)
            hold.step(q, head, Vec3.ZERO, t, s)?.let { q = (it * q).normalized() }
            t += 10_000_000L
        }
        return Pair(q, t)
    }

    /** The pose drifted 5 deg in yaw from the head's true heading: the hold brings it back, slowly. */
    @Test
    fun theMagnetometerPullsYawDriftBack() {
        val s = FusionSettings(magYaw = true)
        val hold = MagYaw()
        val truth = Quat.fromYawPitch(10f, -5f)
        var (q, t) = feed(hold, truth, truth, 4f, 0L, s)
        assertTrue(hold.hasReference)
        val drifted = (Quat.axisAngle(Vec3.UP, 5f * DEG) * truth).normalized()
        q = drifted
        // At most 0.003 rad/s (0.17 deg/s): after 10 s no more than 1.8 deg has come back.
        feed(hold, q, truth, 10f, t, s).also { q = it.first; t = it.second }
        val after10 = q.angleTo(truth)
        assertTrue("$after10", after10 in 3f..4.9f)
        feed(hold, q, truth, 200f, t, s).also { q = it.first; t = it.second }
        assertTrue("${q.angleTo(truth)} deg left", q.angleTo(truth) < 0.5f)
        assertTrue(hold.accepted > 0)
    }

    /** A field whose size changed (a laptop near the glasses) is refused, and the pose is left alone. */
    @Test
    fun aBentFieldIsRefused() {
        val s = FusionSettings(magYaw = true)
        val hold = MagYaw()
        val truth = Quat.IDENTITY
        val (_, t) = feed(hold, truth, truth, 4f, 0L, s)
        val drifted = Quat.axisAngle(Vec3.UP, 5f * DEG)
        val acceptedBefore = hold.accepted
        val (q, _) = feed(hold, drifted, truth, 20f, t, s, scale = 1.3f)
        assertEquals(drifted.angleTo(truth), q.angleTo(truth), 1e-4f)
        assertTrue(hold.rejectedSize > 0)
        assertEquals(acceptedBefore, hold.accepted)
    }

    /** With the hold off (the default) a magnetometer reading turns nothing; it is only counted. */
    @Test
    fun theHoldIsOffByDefault() {
        val f = HeadFusion(FusionSettings(magCalibration = MagCalibration(Vec3.ZERO, Vec3(1f, 1f, 1f), Quat.IDENTITY)))
        val t = still(f, 6f, Vec3.ZERO, 30f)
        val before = f.pose().orientation
        repeat(500) { f.update(ImuReport(0, t + it * 10_000_000L, ImuReportType.MAGNETOMETER, Vec3.ZERO, Vec3.ZERO, Vec3(0.3f, -0.2f, 0.1f), 30f)) }
        assertEquals(0f, f.pose().orientation.angleTo(before), 1e-4f)
        assertEquals(500L, f.magReports)
        assertTrue(f.magLine(), f.magLine().contains("yaw hold off"))
    }

    @Test
    fun theDipSpreadIsMeasuredBothWays() {
        val f = HeadFusion(FusionSettings(magCalibration = MagCalibration(Vec3.ZERO, Vec3(1f, 1f, 1f), Quat.axisAngle(Vec3.RIGHT, 0.6f))))
        val t = still(f, 6f, Vec3.ZERO, 30f)
        repeat(50) { f.update(ImuReport(0, t + it * 10_000_000L, ImuReportType.MAGNETOMETER, Vec3.ZERO, Vec3.ZERO, Vec3(0.3f, -0.2f, 0.1f), 30f)) }
        assertTrue(f.magLine(), f.magLine().contains("dip spread"))
        assertTrue(abs(f.magReports - 50L) == 0L)
    }
}

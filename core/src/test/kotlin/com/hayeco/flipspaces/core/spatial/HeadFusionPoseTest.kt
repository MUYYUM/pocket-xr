package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HeadFusionPoseTest {

    @Test
    fun updatePoseFollowsDirectQuaternionAcrossPacketDropsWithoutDrift() {
        val fusion = HeadFusion()
        val q1 = VitureGen1Protocol.orientation(Vec3(0f, 0f, 30f))
        val p1 = fusion.update(
            ImuReport(
                deviceId = 2L,
                timestampNs = 1_000_000_000L,
                type = ImuReportType.POSE,
                gyro = Vec3(0.4f, 0.1f, 0f),
                accel = Vec3.ZERO,
                mag = Vec3.ZERO,
                temperatureC = 0f,
                orientation = q1,
            ),
        )
        assertNotNull(p1)
        assertEquals(q1.w, p1!!.orientation.w, 1e-4f)
        assertEquals(q1.y, p1.orientation.y, 1e-4f)

        // Recentre zeroes yaw at q1 without requiring gyro integration settling
        fusion.recentre()
        val centered = fusion.pose(1_050_000_000L)
        assertEquals(1f, abs(centered.orientation.w), 1e-3f)

        // Simulate a 2-second packet drop jump straight to a new orientation: zero accumulated gyro error
        val pAfterDrop = fusion.update(
            ImuReport(
                deviceId = 2L,
                timestampNs = 3_050_000_000L,
                type = ImuReportType.POSE,
                gyro = Vec3.ZERO,
                accel = Vec3.ZERO,
                mag = Vec3.ZERO,
                temperatureC = 0f,
                orientation = q1,
            ),
        )
        assertNotNull(pAfterDrop)
        assertEquals(1f, abs(pAfterDrop!!.orientation.w), 1e-3f)
    }

    @Test
    fun vitureGen1FramerAttachesExactOrientationQuaternion() {
        val framer = VitureGen1Framer()
        val out = ArrayList<ImuReport>()
        val rawPkt = VitureGen1Encoder.imu(3.5f, -7.2f, 42.0f)
        assertTrue(framer.append(rawPkt, rawPkt.size, 1_000_000_000L, out))
        assertEquals(1, out.size)
        val expected = VitureGen1Protocol.orientation(Vec3(3.5f, -7.2f, 42.0f))
        val attached = out[0].orientation
        assertNotNull(attached)
        assertEquals(expected.w, attached!!.w, 1e-5f)
        assertEquals(expected.x, attached.x, 1e-5f)
        assertEquals(expected.y, attached.y, 1e-5f)
        assertEquals(expected.z, attached.z, 1e-5f)
    }
}

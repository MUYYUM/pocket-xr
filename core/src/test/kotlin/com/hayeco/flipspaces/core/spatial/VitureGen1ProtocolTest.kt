package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class VitureGen1ProtocolTest {
    private val check = "123456789".toByteArray()

    @Test fun crcMatchesTheStandardCheckValues() {
        // CRC-16/CCITT-FALSE (start 0xFFFF) and CRC-16/XMODEM (start 0) of "123456789"
        assertEquals(0x29B1, VitureGen1Protocol.crc16(check, 0, check.size, 0xFFFF))
        assertEquals(0x31C3, VitureGen1Protocol.crc16(check, 0, check.size, 0x0000))
    }

    @Test fun lumaIsFirstGenerationAndTheBeastIsNot() {
        assertTrue(VitureGen1Protocol.isGen1(0x1131))
        assertTrue(VitureGen1Protocol.isGen1(0x101D))
        assertFalse(VitureGen1Protocol.isGen1(0x1211))
        assertFalse(VitureGen1Protocol.isGen1(0x1201))
        assertFalse(VitureGen1Protocol.isGen1(null))
    }

    @Test fun webxrStartIsLaidOutAsItsWriteUpBuildsIt() {
        val p = VitureGen1Protocol.imuOn(0, VitureGen1Protocol.Variant.WEBXR)
        assertEquals(64, p.size)
        assertEquals(0xFF, p[0].toInt() and 0xFF)
        assertEquals(0xFE, p[1].toInt() and 0xFF)
        assertEquals(14, p[4].toInt()) // 8 + 2 + 2 + 1 data + 1 end marker
        assertEquals(0, p[5].toInt())
        assertEquals(0x15, p[14].toInt())
        assertEquals(1, p[18].toInt())
        assertEquals(3, p[19].toInt())
        val crc = VitureGen1Protocol.crc16(p, 4, 16, 0xFFFF)
        assertEquals(crc ushr 8, p[2].toInt() and 0xFF)
        assertEquals(crc and 0xFF, p[3].toInt() and 0xFF)
    }

    @Test fun cStartIsLaidOutAsItsWriteUpBuildsIt() {
        val p = VitureGen1Protocol.imuOn(0, VitureGen1Protocol.Variant.C)
        assertEquals(13, p[4].toInt()) // 0x0c + 1 data byte, no end marker
        assertEquals(1, p[18].toInt())
        assertEquals(0, p[19].toInt())
        val crc = VitureGen1Protocol.crc16(p, 4, 15, 0)
        assertEquals(crc and 0xFF, p[2].toInt() and 0xFF)
        assertEquals(crc ushr 8, p[3].toInt() and 0xFF)
    }

    @Test fun stopSendsZero() {
        assertEquals(0, VitureGen1Protocol.imuOff(3, VitureGen1Protocol.Variant.WEBXR)[18].toInt())
        assertEquals(3, VitureGen1Protocol.imuOff(3, VitureGen1Protocol.Variant.WEBXR)[16].toInt())
    }

    @Test fun anglesAreBigEndianFloats() {
        val a = VitureGen1Protocol.angles(VitureGen1Encoder.imu(1.5f, -20f, 90f), 64)
        assertNotNull(a)
        assertEquals(1.5f, a!!.x, 0f)
        assertEquals(-20f, a.y, 0f)
        assertEquals(90f, a.z, 0f)
    }

    @Test fun onlyMotionPacketsHoldAngles() {
        val p = VitureGen1Encoder.imu(1f, 2f, 3f)
        p[1] = 0xFD.toByte()
        assertNull(VitureGen1Protocol.angles(p, 64))
        assertNull(VitureGen1Protocol.angles(VitureGen1Encoder.imu(1f, 2f, 3f), 20))
    }

    @Test fun levelPoseReadsGravityUp() {
        val f = VitureGen1Framer()
        val out = ArrayList<ImuReport>()
        assertTrue(f.append(VitureGen1Encoder.imu(0f, 0f, 0f), 64, 0L, out))
        val a = out.single().accel
        assertEquals(0f, a.x, 1e-4f)
        assertEquals(AirImuProtocol.G, a.y, 1e-4f)
        assertEquals(0f, a.z, 1e-4f)
        assertEquals(Vec3.ZERO, out.single().gyro)
    }

    @Test fun aNodTiltsGravityTowardTheFront() {
        // 1.6.8: a1 is the nod (negated). A nod of 30 degrees leaves gravity's reaction 30 degrees off the head's y,
        // toward -z, and keeps its size
        val out = ArrayList<ImuReport>()
        VitureGen1Framer().append(VitureGen1Encoder.imu(0f, -30f, 0f), 64, 0L, out)
        val a = out.single().accel
        assertEquals(AirImuProtocol.G, kotlin.math.sqrt(a.x * a.x + a.y * a.y + a.z * a.z), 1e-3f)
        assertEquals(AirImuProtocol.G * kotlin.math.cos(PI / 6).toFloat(), a.y, 1e-3f)
        assertEquals(-AirImuProtocol.G * kotlin.math.sin(PI / 6).toFloat(), a.z, 1e-3f)
        assertEquals(0f, a.x, 1e-4f)
    }

    @Test fun rollIsAboutTheHeadsFrontWhateverTheHeading() {
        // 1.6.59 (a Pro XR on Reddit: rolling the head pivoted the picture the same way, faster): a roll of a0 is the
        // same turn about the head's own front at every heading; up to 1.6.58 it was about a fixed axis, inverted at 180
        for (heading in listOf(0f, 90f, 180f, -135f)) {
            val level = VitureGen1Protocol.orientation(Vec3(0f, 0f, heading))
            val rolled = VitureGen1Protocol.orientation(Vec3(10f, 0f, heading))
            val inHead = level.conjugate() * rolled
            val want = Quat.axisAngle(Vec3(0f, 0f, 1f), Math.toRadians(-10.0).toFloat())
            assertTrue("heading $heading: ${inHead.angleTo(want)} rad off", inHead.angleTo(want) < 1e-3f)
        }
    }

    @Test fun rollingReadsAsATurnAboutTheFrontFacingBackwardsToo() {
        // The reported case: facing away from the glasses' zero heading, a roll is still a turn about the head's z with
        // the same sign as facing it, not a nod and not inverted.
        for (heading in listOf(0f, 180f)) {
            val f = VitureGen1Framer(nominalHz = 100f)
            val out = ArrayList<ImuReport>()
            for (i in 0..5) f.append(VitureGen1Encoder.imu(i.toFloat(), 0f, heading), 64, i * 10_000_000L, out)
            val g = out.last().gyro
            assertEquals("heading $heading", -Math.toRadians(100.0).toFloat(), g.z, 0.02f)
            assertTrue("heading $heading: $g", abs(g.x) < 1e-3f && abs(g.y) < 1e-3f)
        }
    }

    @Test fun turningLeftReadsAsATurnAboutUp() {
        val f = VitureGen1Framer(nominalHz = 100f)
        val out = ArrayList<ImuReport>()
        // a2 is the left and right angle: 1 degree a sample at 100 Hz is 100 deg/s about y
        for (i in 0..5) f.append(VitureGen1Encoder.imu(0f, 0f, i.toFloat()), 64, i * 10_000_000L, out)
        val g = out.last().gyro
        assertEquals(Math.toRadians(100.0).toFloat(), g.y, 0.02f)
        assertTrue(abs(g.x) < 1e-3f && abs(g.z) < 1e-3f)
    }

    /**
     * 1.6.8: nineteen real motion packets from a VITURE Pro (35CA:101D), hand-held through big rotations in every
     * direction. Each line is one packet: the three angles (offsets 18/22/26) and the unit quaternion the glasses sent
     * beside them (offsets 38/42/46/50, w x y z). [VitureGen1Protocol.orientation] has to land on the quaternion the
     * glasses themselves computed, so the axis order and the composition are checked against the hardware and not
     * against a write-up. The glasses' frame (x back, y right, z up) becomes the head's (x right, y up, z back) by
     * taking x to -z, y to -x and z to y — a third of a turn about (-1, 1, 1), the quaternion below. Which physical
     * axis each angle moves the head seen through the preview settled, not this test: every rotation of the frame fits
     * these packets alike.
     */
    @Test fun orientationMatchesTheGlassesOwnQuaternion() {
        data class Sample(
            val a0: Float, val a1: Float, val a2: Float,
            val w: Float, val x: Float, val y: Float, val z: Float,
        )
        val samples = listOf(
            Sample(1.7611f, 0.4285f, 129.4113f, 0.4272f, 0.0032f, 0.0155f, 0.9040f),
            Sample(6.0353f, 2.2370f, 131.4290f, 0.4097f, 0.0039f, 0.0560f, 0.9105f),
            Sample(1.6138f, -15.9393f, -173.5950f, 0.0534f, -0.1376f, -0.0217f, -0.9888f),
            Sample(-1.2051f, 19.5784f, -169.5901f, 0.0876f, 0.1684f, 0.0257f, -0.9815f),
            Sample(12.5121f, 14.2739f, -161.3186f, 0.1734f, 0.1394f, -0.0866f, -0.9711f),
            Sample(2.5018f, 6.5052f, 171.9062f, 0.0692f, -0.0550f, 0.0257f, 0.9957f),
            Sample(19.7200f, 8.1891f, 164.8073f, 0.1178f, -0.0472f, 0.1786f, 0.9757f),
            Sample(6.9569f, -2.7666f, 174.5512f, 0.0489f, 0.0270f, 0.0594f, 0.9967f),
            Sample(15.6903f, 9.5202f, 166.3578f, 0.1060f, -0.0655f, 0.1448f, 0.9816f),
            Sample(38.6452f, 18.1629f, 154.9838f, 0.1508f, -0.0746f, 0.3512f, 0.9210f),
            Sample(-5.4350f, 10.4891f, 169.1584f, 0.0983f, -0.0954f, -0.0384f, 0.9898f),
            Sample(-0.4234f, 17.4985f, 166.8430f, 0.1138f, -0.1515f, 0.0138f, 0.9818f),
            Sample(-2.4901f, 26.1513f, 164.9144f, 0.1327f, -0.2270f, 0.0087f, 0.9648f),
            Sample(-13.3633f, 68.5237f, 156.2055f, 0.2333f, -0.5670f, 0.0212f, 0.7897f),
            Sample(31.4564f, 97.2918f, 142.2792f, 0.0130f, -0.6258f, 0.4031f, 0.6676f),
            Sample(65.8097f, -89.9719f, -67.2497f, 0.2818f, -0.0087f, -0.7070f, -0.6486f),
            Sample(40.7804f, 18.5267f, -165.9819f, 0.1686f, 0.1917f, -0.3229f, -0.9114f),
            Sample(-51.9414f, 59.0744f, 113.3160f, 0.6103f, -0.5797f, -0.0747f, 0.5348f),
            Sample(-65.8748f, -160.2155f, -146.0176f, 0.5544f, -0.8180f, -0.1523f, 0.0186f),
        )
        val intoHead = Quat(0.5f, -0.5f, 0.5f, 0.5f) // x to -z, y to -x, z to y
        val back = intoHead.conjugate()
        for (s in samples) {
            val got = VitureGen1Protocol.orientation(Vec3(s.a0, s.a1, s.a2))
            val want = (intoHead * Quat(s.w, s.x, s.y, s.z) * back).normalized()
            val dot = abs(got.w * want.w + got.x * want.x + got.y * want.y + got.z * want.z).coerceAtMost(1f)
            val degrees = Math.toDegrees(2.0 * kotlin.math.acos(dot.toDouble()))
            assertTrue(
                "a=(${s.a0}, ${s.a1}, ${s.a2}): built pose is %.2f degrees from the glasses' own quaternion".format(degrees),
                degrees < 3.0,
            )
        }
    }

    @Test fun answersAreCountedNotTakenAsMotion() {
        val f = VitureGen1Framer()
        val p = ByteArray(64)
        p[0] = 0xFF.toByte()
        p[1] = 0xFD.toByte()
        assertFalse(f.append(p, 64, 0L, ArrayList()))
        assertEquals(1L, f.counts.unknownType)
        assertEquals(0L, f.counts.imu)
    }

    @Test fun turnRateOfNoTurnIsZero() {
        assertEquals(Vec3.ZERO, VitureGen1Framer.turnRate(Quat.IDENTITY, Quat.IDENTITY, 0.01f))
    }

    @org.junit.Test
    fun firstGenerationGlassesAreTrackedHereEvenWithTheBridge() {
        // Vladyslav's VITURE Pro XR (35CA:101D): through the bridge its raw gyro drifted.
        org.junit.Assert.assertTrue(VitureGen1Protocol.ownReaderTracks(0x101D, bridgeTakes = true, experimentalOn = true))
        // The switch off: the bridge tracks, with its taps (a Luma XR tester uses them).
        org.junit.Assert.assertFalse(VitureGen1Protocol.ownReaderTracks(0x1131, bridgeTakes = true, experimentalOn = false))
        // No bridge: the experimental switch decides, as before.
        org.junit.Assert.assertFalse(VitureGen1Protocol.ownReaderTracks(0x101D, bridgeTakes = false, experimentalOn = true))
        // Later VITURE glasses still go through the bridge.
        org.junit.Assert.assertFalse(VitureGen1Protocol.ownReaderTracks(0x1201, bridgeTakes = true, experimentalOn = true))
        org.junit.Assert.assertFalse(VitureGen1Protocol.ownReaderTracks(null, bridgeTakes = true, experimentalOn = true))
    }
}

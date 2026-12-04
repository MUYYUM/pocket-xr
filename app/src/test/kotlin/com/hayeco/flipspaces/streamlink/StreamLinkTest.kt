package com.hayeco.flipspaces.streamlink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StreamLinkTest {

    @Test
    fun parseImuSamplePreservesUnsigned32BitTimestampAndVectors() {
        val ts1 = 1_000_000_000L
        val ts2 = 3_000_000_000L // > Int.MAX_VALUE (~49 days uptime / high bit set)

        for (ts in listOf(ts1, ts2)) {
            val payload = Wire.imuPayload(ts, 0.125f, -1.5f, 2.25f, 0.1f, 9.81f, -0.3f)
            val sample = Wire.parseImuSample(payload, payload.size)
            assertNotNull(sample)
            assertEquals(ts, sample!!.tsMs)
            assertEquals(0.125f, sample.gx, 1e-6f)
            assertEquals(-1.5f, sample.gy, 1e-6f)
            assertEquals(2.25f, sample.gz, 1e-6f)
            assertEquals(0.1f, sample.ax, 1e-6f)
            assertEquals(9.81f, sample.ay, 1e-6f)
            assertEquals(-0.3f, sample.az, 1e-6f)
        }
    }

    private fun makeVideoPacket(frameId: Int, frag: Int, frags: Int, ptsMs: Long, key: Boolean, data: ByteArray): Wire.Packet {
        val head = Wire.videoHeader(frameId, frag, frags, ptsMs)
        val payload = ByteArray(head.size + data.size)
        System.arraycopy(head, 0, payload, 0, head.size)
        System.arraycopy(data, 0, payload, head.size, data.size)
        return Wire.Packet(Wire.TYPE_VIDEO, frameId * 10 + frag, key, payload)
    }

    @Test
    fun frameAssemblerTrimsExactTailAndIgnoresDuplicatesAndOutOfOrder() {
        val asm = FrameAssembler()
        val part0 = ByteArray(Wire.MAX_FRAGMENT) { (it and 0x7F).toByte() }
        val part1 = ByteArray(37) { (0x80 or (it and 0x3F)).toByte() }
        val expected = part0 + part1

        // Deliver fragment 1 before fragment 0, plus duplicate fragment 1 (must not trigger premature completion)
        assertNull(asm.push(makeVideoPacket(1, 1, 2, 1234L, true, part1)))
        assertNull(asm.push(makeVideoPacket(1, 1, 2, 1234L, true, part1)))

        // Deliver fragment 0 -> completes exact 1200 + 37 bytes frame
        val frame = asm.push(makeVideoPacket(1, 0, 2, 1234L, true, part0))
        assertNotNull(frame)
        assertEquals(1, frame!!.id)
        assertTrue(frame.keyframe)
        assertEquals(1234L, frame.ptsMs)
        assertEquals(expected.size, frame.data.size)
        assertArrayEquals(expected, frame.data)
        assertEquals(0, asm.takeLost())

        // Duplicate late packet for already completed frame 1 is ignored
        assertNull(asm.push(makeVideoPacket(1, 0, 2, 1234L, true, part0)))
    }

    @Test
    fun frameAssemblerCountsLostFragmentsAndRejectsOversizedFrags() {
        val asm = FrameAssembler()
        val small = ByteArray(16) { 1 }

        // Frame 10 starts with 3 fragments, only 1 arrives, then frame 12 arrives (skips frame 11 too)
        assertNull(asm.push(makeVideoPacket(10, 0, 3, 100L, false, small)))
        val f12 = asm.push(makeVideoPacket(12, 0, 1, 200L, true, small))
        assertNotNull(f12)
        // 2 missing frags in frame 10 + 1 skipped frame (11) = 3
        assertEquals(3, asm.takeLost())

        // Oversized frags header (60000) must be rejected without allocating huge buffer
        val badHeader = ByteBuffer.allocate(Wire.VIDEO_TAIL + 4).order(ByteOrder.LITTLE_ENDIAN)
        badHeader.putInt(99)
        badHeader.putShort(0)
        badHeader.putShort(60_000.toShort())
        badHeader.putInt(300)
        badHeader.putInt(0x11223344)
        assertNull(asm.push(Wire.Packet(Wire.TYPE_VIDEO, 99, false, badHeader.array())))
        assertEquals(1, asm.takeLost())
    }

    @Test
    fun linkSessionNegotiatesHevcAndFallbackAvcOverLoopback() {
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srvFut = pool.submit<String?> {
                LinkSession("Server", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port).accept(ss)
            }
            val cli = LinkSession("Client", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port)
            val cliErr = cli.connect("127.0.0.1")
            val srvErr = srvFut.get(5, TimeUnit.SECONDS)
            assertEquals(null, cliErr)
            assertEquals(null, srvErr)
            assertEquals(LinkSession.CODEC_HEVC, cli.negotiatedCodec)
            assertEquals("Server", cli.peerName)
            assertTrue("RTT should be positive", cli.rttNs > 0L)
            pool.shutdownNow()
        }

        // Client asks for HEVC, server prefers AVC (or legacy peer without codec) -> negotiates AVC
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srvFut = pool.submit<String?> {
                LinkSession("Legacy", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_AVC, port).accept(ss)
            }
            val cli = LinkSession("Client", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port)
            assertEquals(null, cli.connect("127.0.0.1"))
            assertEquals(null, srvFut.get(5, TimeUnit.SECONDS))
            assertEquals(LinkSession.CODEC_AVC, cli.negotiatedCodec)
            pool.shutdownNow()
        }

        // Bad pairing code must be rejected cleanly
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srvFut = pool.submit<String?> {
                LinkSession("Server", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port).accept(ss)
            }
            val cli = LinkSession("Client", "WRONG", 3840, 1080, 60, LinkSession.CODEC_HEVC, port)
            val err = cli.connect("127.0.0.1")
            assertEquals("bad code", err)
            assertEquals("bad pair code", srvFut.get(5, TimeUnit.SECONDS))
            pool.shutdownNow()
        }
    }
}

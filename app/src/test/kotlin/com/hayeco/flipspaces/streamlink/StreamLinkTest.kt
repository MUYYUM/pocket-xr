package com.hayeco.flipspaces.streamlink

import android.app.Application
import com.hayeco.flipspaces.GlassesAutoOpen
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.streamout.ImuSocketSource
import com.hayeco.flipspaces.streamout.StreamOut
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
@Config(sdk = [35], application = Application::class)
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

    private fun makeFecPacket(
        frameId: Int,
        groupStart: Int,
        groupCount: Int,
        frags: Int,
        ptsMs: Long,
        key: Boolean,
        parts: List<ByteArray>,
    ): Wire.Packet {
        var maxLen = 0
        var lenXor = 0
        for (p in parts) {
            if (p.size > maxLen) maxLen = p.size
            lenXor = lenXor xor p.size
        }
        val head = Wire.fecHeader(frameId, groupStart, groupCount, frags, ptsMs, lenXor)
        val payload = ByteArray(head.size + maxLen)
        System.arraycopy(head, 0, payload, 0, head.size)
        for (p in parts) {
            for (i in p.indices) {
                val pos = head.size + i
                payload[pos] = ((payload[pos].toInt() and 0xFF) xor (p[i].toInt() and 0xFF)).toByte()
            }
        }
        return Wire.Packet(Wire.TYPE_VIDEO_FEC, frameId * 100 + groupStart, key, payload)
    }

    @Test
    fun frameAssemblerXorFecRecoversMiddleAndShortTailFragmentsExactBytes() {
        val part0 = ByteArray(Wire.MAX_FRAGMENT) { (it * 3 + 7).toByte() }
        val part1 = ByteArray(Wire.MAX_FRAGMENT) { (it * 5 + 11).toByte() }
        val part2 = ByteArray(317) { (it * 7 + 19).toByte() }
        val expected = part0 + part1 + part2

        // Case 1: drop middle fragment (part1, full 1200 bytes)
        val asm1 = FrameAssembler()
        assertNull(asm1.push(makeVideoPacket(42, 0, 3, 5555L, true, part0)))
        assertNull(asm1.push(makeVideoPacket(42, 2, 3, 5555L, true, part2)))
        val recovered1 = asm1.push(makeFecPacket(42, 0, 3, 3, 5555L, true, listOf(part0, part1, part2)))
        assertNotNull(recovered1)
        assertArrayEquals(expected, recovered1!!.data)
        assertTrue(recovered1.keyframe)
        assertEquals(1, asm1.takeRecovered())
        assertEquals(0, asm1.takeLost())

        // Case 2: drop shorter tail fragment (part2, 317 bytes) and arrive FEC before last video frag
        val asm2 = FrameAssembler()
        assertNull(asm2.push(makeVideoPacket(43, 0, 3, 6666L, false, part0)))
        assertNull(asm2.push(makeFecPacket(43, 0, 3, 3, 6666L, false, listOf(part0, part1, part2))))
        val recovered2 = asm2.push(makeVideoPacket(43, 1, 3, 6666L, false, part1))
        assertNotNull(recovered2)
        assertArrayEquals(expected, recovered2!!.data)
        assertEquals(1, asm2.takeRecovered())
        assertEquals(0, asm2.takeLost())
    }

    @Test
    fun wireAudioAndFecPacketRoundTrip() {
        val pcm = ByteArray(Wire.AUDIO_FRAME_BYTES) { (it xor 0x5A).toByte() }
        val audioHead = Wire.audioHeader(98765L)
        val audioRaw = Wire.packet(Wire.TYPE_AUDIO, 77, false, audioHead + pcm)
        val audioParsed = Wire.parse(audioRaw, audioRaw.size)
        assertNotNull(audioParsed)
        assertEquals(Wire.TYPE_AUDIO, audioParsed!!.type)
        assertEquals(77, audioParsed.seq)
        assertEquals(Wire.AUDIO_TAIL + Wire.AUDIO_FRAME_BYTES, audioParsed.payload.size)
        val ptsParsed = ByteBuffer.wrap(audioParsed.payload, 0, Wire.AUDIO_TAIL).order(ByteOrder.LITTLE_ENDIAN).int.toLong()
        assertEquals(98765L, ptsParsed)
        assertArrayEquals(pcm, audioParsed.payload.copyOfRange(Wire.AUDIO_TAIL, audioParsed.payload.size))

        val fecHead = Wire.fecHeader(9, 8, 4, 12, 4321L, 777)
        val fecRaw = Wire.packet(Wire.TYPE_VIDEO_FEC, 88, true, fecHead + byteArrayOf(1, 2, 3))
        val fecParsed = Wire.parse(fecRaw, fecRaw.size)
        assertNotNull(fecParsed)
        assertEquals(Wire.TYPE_VIDEO_FEC, fecParsed!!.type)
        assertTrue(fecParsed.keyframe)
        assertEquals(Wire.FEC_TAIL + 3, fecParsed.payload.size)
    }

    @Test
    fun linkSessionNegotiatesAudioAnd2dResolutionWhileKeepingLegacyCompatible() {
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srvFut = pool.submit<String?> {
                LinkSession("Edge", "PXRLINK", 1920, 1080, 60, LinkSession.CODEC_HEVC, port, preferAudio = true).accept(ss)
            }
            val cli = LinkSession("OnePlus", "PXRLINK", 0, 0, 60, LinkSession.CODEC_HEVC, port, preferAudio = true)
            assertEquals(null, cli.connect("127.0.0.1"))
            assertEquals(null, srvFut.get(5, TimeUnit.SECONDS))
            assertTrue(cli.negotiatedAudio)
            assertEquals(1920, cli.peerWidth)
            assertEquals(1080, cli.peerHeight)
            pool.shutdownNow()
        }

        // Legacy peer (preferAudio = false) must result in negotiatedAudio = false
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srvFut = pool.submit<String?> {
                LinkSession("HostPy", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_AVC, port, preferAudio = false).accept(ss)
            }
            val cli = LinkSession("OnePlus", "PXRLINK", 0, 0, 60, LinkSession.CODEC_HEVC, port, preferAudio = true)
            assertEquals(null, cli.connect("127.0.0.1"))
            assertEquals(null, srvFut.get(5, TimeUnit.SECONDS))
            assertFalse(cli.negotiatedAudio)
            assertEquals(LinkSession.CODEC_AVC, cli.negotiatedCodec)
            pool.shutdownNow()
        }
    }

    @Test
    fun glassesAutoOpenStreamDisplayGuardFlagTogglesCleanly() {
        GlassesAutoOpen.streamDisplayActive = false
        assertFalse(GlassesAutoOpen.streamDisplayActive)
        GlassesAutoOpen.streamDisplayActive = true
        assertTrue(GlassesAutoOpen.streamDisplayActive)
        GlassesAutoOpen.streamDisplayActive = false
    }

    @Test
    fun linkSessionServerAdoptsClientExplicitResolutionAndReturnsServerSizeForAuto() {
        // Explicit client resolution (1920x1080) overrides server advertised 3840x1080 so decoder matches encoder
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srv = LinkSession("Edge", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port, preferAudio = true)
            val srvFut = pool.submit<String?> { srv.accept(ss) }
            val cli = LinkSession("OnePlus", "PXRLINK", 1920, 1080, 60, LinkSession.CODEC_HEVC, port, preferAudio = true)
            assertEquals(null, cli.connect("127.0.0.1"))
            assertEquals(null, srvFut.get(5, TimeUnit.SECONDS))
            assertEquals(1920, cli.peerWidth)
            assertEquals(1080, cli.peerHeight)
            assertEquals(1920, srv.peerWidth)
            assertEquals(1080, srv.peerHeight)
            pool.shutdownNow()
        }

        // AUTO client (0x0) adopts server advertised size (3840x1080)
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srv = LinkSession("Edge", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port, preferAudio = true)
            val srvFut = pool.submit<String?> { srv.accept(ss) }
            val cli = LinkSession("OnePlus", "PXRLINK", 0, 0, 60, LinkSession.CODEC_HEVC, port, preferAudio = true)
            assertEquals(null, cli.connect("127.0.0.1"))
            assertEquals(null, srvFut.get(5, TimeUnit.SECONDS))
            assertEquals(3840, cli.peerWidth)
            assertEquals(1080, cli.peerHeight)
            pool.shutdownNow()
        }
    }

    @Test
    fun wireCtrlAndLanDiscoveryBeaconRoundTrip() {
        val rawRecenter = Wire.packet(Wire.TYPE_CTRL, 5, false, Wire.ctrlPayload(Wire.CTRL_RECENTER))
        val parsed = Wire.parse(rawRecenter, rawRecenter.size)
        assertNotNull(parsed)
        assertEquals(Wire.TYPE_CTRL, parsed!!.type)
        assertEquals(Wire.CTRL_RECENTER, Wire.parseCtrl(parsed.payload))

        val rawReneg = Wire.packet(Wire.TYPE_CTRL, 6, false, Wire.ctrlPayload(Wire.CTRL_RENEGOTIATE))
        val parsed2 = Wire.parse(rawReneg, rawReneg.size)
        assertNotNull(parsed2)
        assertEquals(Wire.CTRL_RENEGOTIATE, Wire.parseCtrl(parsed2!!.payload))

        val beacon = LanDiscovery.buildBeaconJson("Edge S Pro", 3840, 1080, glassesConnected = true)
        val peer = LanDiscovery.parseBeacon(beacon, beacon.size, "192.168.1.42", 123456L)
        assertNotNull(peer)
        assertEquals("Edge S Pro", peer!!.name)
        assertEquals("192.168.1.42", peer.ip)
        assertEquals(3840, peer.width)
        assertEquals(1080, peer.height)
        assertTrue(peer.glassesConnected)
        assertEquals(Wire.PORT_CONTROL, peer.controlPort)

        val invalid = "{\"app\":\"other\",\"v\":1}".toByteArray()
        assertNull(LanDiscovery.parseBeacon(invalid, invalid.size, "192.168.1.42"))
    }

    @Test
    fun imuSocketSourceBlocksUntilFeedCorrectsClockSignAndExitsOnClose() {
        val src = ImuSocketSource()
        // LinkSession clockOffsetNs = T_server - T_client; converting server timestamp -> hostNs requires subtracting offset
        val offsetNs = 5_000_000L // +5 ms
        src.setClockOffset(offsetNs)
        src.feed(Wire.imuPayload(1_000L, 0.5f, 0.2f, -0.1f, 0f, 9.8f, 0f))

        val out = ArrayList<ImuReport>(8)
        val n = src.read(out)
        assertEquals(1, n)
        assertEquals(1_000L * 1_000_000L - offsetNs, out[0].timestampNs)
        assertEquals(0.5f, out[0].gyro.x, 1e-6f)

        // Blocking read returns -1 cleanly on close without throwing or spinning forever
        val pool = Executors.newSingleThreadExecutor()
        val fut = pool.submit<Int> { src.read(ArrayList()) }
        Thread.sleep(20)
        src.close()
        assertEquals(-1, fut.get(2, TimeUnit.SECONDS))
        assertEquals(-1, src.read(out))
        pool.shutdownNow()
    }

    @Test
    fun qualityPresetKeyRoundTripAndBitrateBounds() {
        assertEquals(StreamOut.QualityPreset.SMOOTH, StreamOut.QualityPreset.fromKey("smooth"))
        assertEquals(StreamOut.QualityPreset.BALANCED, StreamOut.QualityPreset.fromKey("balanced"))
        assertEquals(StreamOut.QualityPreset.CRISP, StreamOut.QualityPreset.fromKey("crisp"))
        assertEquals(StreamOut.QualityPreset.BALANCED, StreamOut.QualityPreset.fromKey(null))
        assertTrue(StreamOut.QualityPreset.CRISP.initHevcBps > StreamOut.QualityPreset.BALANCED.initHevcBps)
        assertTrue(StreamOut.QualityPreset.BALANCED.initHevcBps > StreamOut.QualityPreset.SMOOTH.initHevcBps)
    }

    @Test
    fun feedbackBatteryAnd120FpsAndTwoMegabyteFrameWorkCleanly() {
        val fb5 = Wire.feedbackPayload(2, 1, 83)
        assertEquals(5, fb5.size)
        assertEquals(83, Wire.parseFeedbackBattery(fb5))
        val fbLegacy = Wire.feedbackPayload(2, 1)
        assertEquals(4, fbLegacy.size)
        assertEquals(-1, Wire.parseFeedbackBattery(fbLegacy))

        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srv = LinkSession("Edge", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port)
            val srvFut = pool.submit<String?> { srv.accept(ss) }
            val cli = LinkSession("OnePlus", "PXRLINK", 0, 0, 120, LinkSession.CODEC_HEVC, port)
            assertEquals(null, cli.connect("127.0.0.1"))
            assertEquals(null, srvFut.get(5, TimeUnit.SECONDS))
            assertEquals(120, cli.peerFps)
            assertEquals(120, srv.peerFps)
            pool.shutdownNow()
        }

        // > 1 MB frame (~1.2 MB) reassembles cleanly under 2 MB Wire.MAX_FRAME
        assertEquals(2 shl 20, Wire.MAX_FRAME)
        val totalBytes = (1 shl 20) + 200_000
        val frags = (totalBytes + Wire.MAX_FRAGMENT - 1) / Wire.MAX_FRAGMENT
        val full = ByteArray(totalBytes) { (it * 13).toByte() }
        val asm = FrameAssembler()
        var out: FrameAssembler.Frame? = null
        for (f in 0 until frags) {
            val off = f * Wire.MAX_FRAGMENT
            val len = minOf(Wire.MAX_FRAGMENT, totalBytes - off)
            out = asm.push(makeVideoPacket(500, f, frags, 9999L, true, full.copyOfRange(off, off + len)))
        }
        assertNotNull(out)
        assertArrayEquals(full, out!!.data)
    }
}

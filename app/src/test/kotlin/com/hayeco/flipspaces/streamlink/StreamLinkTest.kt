package com.hayeco.flipspaces.streamlink

import android.app.Application
import android.view.Display
import com.hayeco.flipspaces.GlassesAutoOpen
import com.hayeco.flipspaces.core.spatial.GlassesView
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.core.spatial.ImuReportType
import com.hayeco.flipspaces.core.spatial.Quat
import com.hayeco.flipspaces.core.spatial.StereoMode
import com.hayeco.flipspaces.core.spatial.ViewModeChoice
import com.hayeco.flipspaces.core.spatial.WideKind
import com.hayeco.flipspaces.spatial.SpaceRenderer
import com.hayeco.flipspaces.streamin.AudioIn
import com.hayeco.flipspaces.streamin.DecoderIn
import com.hayeco.flipspaces.streamin.DisplayCursorMode
import com.hayeco.flipspaces.streamin.InDisplayActivity
import com.hayeco.flipspaces.streamin.StreamIn
import com.hayeco.flipspaces.streamin.WallBackdropMode
import com.hayeco.flipspaces.streamin.WallLayoutMath
import com.hayeco.flipspaces.streamin.WallLayoutMode
import com.hayeco.flipspaces.streamin.WallOutputEyeMode
import com.hayeco.flipspaces.streamin.WallScalePreset
import com.hayeco.flipspaces.streamout.AudioOut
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

    @Test
    fun wirePoseSubMsImuAndOpusNegotiationAndInterleavedFecBurstRecovery() {
        // 1. Sub-ms IMU 32B & legacy 28B backward compatibility
        val imu32 = Wire.imuPayload(1_234L, 0.1f, -0.2f, 0.3f, 0f, 9.8f, 0f, subMsUs = 678)
        assertEquals(32, imu32.size)
        val parsedImu32 = Wire.parseImuSample(imu32, imu32.size)!!
        assertEquals(1_234_678L, parsedImu32.tsUs)
        val imu28 = Wire.imuPayload(1_234L, 0.1f, -0.2f, 0.3f, 0f, 9.8f, 0f)
        assertEquals(28, imu28.size)
        assertEquals(1_234_000L, Wire.parseImuSample(imu28, imu28.size)!!.tsUs)

        // 2. Wire TYPE_POSE 36B round-trip & ImuSocketSource.feedPose clock subtraction
        val posePayload = Wire.posePayload(2_500_000L, 0.7071f, 0f, 0.7071f, 0f, 0.1f, -0.2f, 0.3f)
        assertEquals(Wire.POSE_PAYLOAD_BYTES, posePayload.size)
        val src = ImuSocketSource()
        src.setClockOffset(4_000_000L) // +4 ms
        src.feedPose(posePayload)
        val outReports = ArrayList<ImuReport>(4)
        assertEquals(1, src.read(outReports))
        assertEquals(ImuReportType.POSE, outReports[0].type)
        assertEquals(2_500_000L * 1_000L - 4_000_000L, outReports[0].timestampNs)
        assertEquals(0.7071f, outReports[0].orientation!!.y, 1e-4f)
        assertTrue(src.usingDirectPose)
        src.close()

        // 3. LinkSession Opus audio negotiation & legacy PCM fallback
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srv = LinkSession(
                name = "Edge",
                pairCode = "PXRLINK",
                width = 3840,
                height = 1080,
                fps = 60,
                preferredCodec = LinkSession.CODEC_HEVC,
                controlPort = port,
                preferAudio = true,
                preferredAudioCodec = LinkSession.CODEC_AUDIO_OPUS,
            )
            val srvFut = pool.submit<String?> { srv.accept(ss) }
            val cli = LinkSession(
                name = "OnePlus",
                pairCode = "PXRLINK",
                width = 0,
                height = 0,
                fps = 120,
                preferredCodec = LinkSession.CODEC_HEVC,
                controlPort = port,
                preferAudio = true,
                preferredAudioCodec = LinkSession.CODEC_AUDIO_OPUS,
            )
            assertEquals(null, cli.connect("127.0.0.1"))
            assertEquals(null, srvFut.get(5, TimeUnit.SECONDS))
            assertEquals(LinkSession.CODEC_AUDIO_OPUS, cli.negotiatedAudioCodec)
            assertEquals(LinkSession.CODEC_AUDIO_OPUS, srv.negotiatedAudioCodec)
            pool.shutdownNow()
        }

        // 4. Interleaved FEC (stride=4) recovers 4 consecutive burst lost packets (frags 4,5,6,7) including uneven tail
        val frags = 16
        val totalLen = 15 * Wire.MAX_FRAGMENT + 321
        val full = ByteArray(totalLen) { (it * 7 + 3).toByte() }
        val asm = FrameAssembler()
        val burstDrop = setOf(4, 5, 6, 7)
        for (f in 0 until frags) {
            if (f in burstDrop) continue
            val off = f * Wire.MAX_FRAGMENT
            val n = minOf(Wire.MAX_FRAGMENT, totalLen - off)
            assertNull(asm.push(makeVideoPacket(900, f, frags, 42L, true, full.copyOfRange(off, off + n))))
        }
        val stride = 4
        var finalFrame: FrameAssembler.Frame? = null
        for (phase in 0 until stride) {
            val gCount = 4
            var maxLen = 0
            var lenXor = 0
            for (j in 0 until gCount) {
                val idx = phase + j * stride
                val n = minOf(Wire.MAX_FRAGMENT, totalLen - idx * Wire.MAX_FRAGMENT)
                if (n > maxLen) maxLen = n
                lenXor = lenXor xor n
            }
            val parity = ByteArray(maxLen)
            for (j in 0 until gCount) {
                val idx = phase + j * stride
                val off = idx * Wire.MAX_FRAGMENT
                val n = minOf(Wire.MAX_FRAGMENT, totalLen - off)
                for (b in 0 until n) {
                    parity[b] = ((parity[b].toInt() and 0xFF) xor (full[off + b].toInt() and 0xFF)).toByte()
                }
            }
            val head = Wire.fecHeader(900, phase, gCount, frags, 42L, lenXor)
            val fecPayload = head + parity
            val pktBytes = Wire.packet(Wire.TYPE_VIDEO_FEC, 100 + phase, true, fecPayload, rsv = stride)
            val parsed = Wire.parse(pktBytes, pktBytes.size)!!
            finalFrame = asm.push(parsed)
        }
        assertNotNull(finalFrame)
        assertArrayEquals(full, finalFrame!!.data)
        assertEquals(4, asm.takeRecovered())
        assertEquals(0, asm.takeLost())
    }

    @Test
    fun zeroCopyHeaderRsFecLinkNegotiationAndAudioRedWorkCleanly() {
        // 1. Wire.parseHeader + FrameAssembler.pushRaw zero-copy + trailing block XOR (35 frags, tail drop 33)
        val hdr = Wire.HeaderView()
        val totalFrags = 35
        val len35 = 34 * Wire.MAX_FRAGMENT + 111
        val full35 = ByteArray(len35) { (it * 19 + 5).toByte() }
        val asmXor = FrameAssembler()
        for (f in 0 until totalFrags) {
            if (f == 33) continue // 尾块只有 3 片 (32, 33, 34), blockStride = minOf(4, 3/2) = 1
            val off = f * Wire.MAX_FRAGMENT
            val n = minOf(Wire.MAX_FRAGMENT, len35 - off)
            val payload = Wire.videoHeader(77, f, totalFrags, 555L) + full35.copyOfRange(off, off + n)
            val rawPkt = Wire.packet(Wire.TYPE_VIDEO, f, true, payload)
            assertTrue(Wire.parseHeader(rawPkt, rawPkt.size, hdr))
            assertNull(asmXor.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, rawPkt, hdr.payloadOffset, hdr.payloadLen))
        }
        // 生成尾块 (start=32, count=3, blockStride=1) XOR 校验包
        var tailMax = 0
        var tailLenXor = 0
        for (f in 32 until 35) {
            val n = minOf(Wire.MAX_FRAGMENT, len35 - f * Wire.MAX_FRAGMENT)
            if (n > tailMax) tailMax = n
            tailLenXor = tailLenXor xor n
        }
        val tailParity = ByteArray(tailMax)
        for (f in 32 until 35) {
            val off = f * Wire.MAX_FRAGMENT
            val n = minOf(Wire.MAX_FRAGMENT, len35 - off)
            for (b in 0 until n) tailParity[b] = ((tailParity[b].toInt() and 0xFF) xor (full35[off + b].toInt() and 0xFF)).toByte()
        }
        val tailFecRaw = Wire.packet(Wire.TYPE_VIDEO_FEC, 99, true, Wire.fecHeader(77, 32, 3, totalFrags, 555L, tailLenXor) + tailParity, rsv = 1)
        assertTrue(Wire.parseHeader(tailFecRaw, tailFecRaw.size, hdr))
        val done35 = asmXor.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, tailFecRaw, hdr.payloadOffset, hdr.payloadLen)
        assertNotNull(done35)
        assertArrayEquals(full35, done35!!.data)
        assertEquals(1, asmXor.takeRecovered())
        assertEquals(0, asmXor.takeLost())

        // 2. LinkSession fecMode RS bilateral negotiation & fallback XOR
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srv = LinkSession("Edge", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port, true, LinkSession.CODEC_AUDIO_OPUS, LinkSession.FEC_RS)
            val srvFut = pool.submit<String?> { srv.accept(ss) }
            val cli = LinkSession("OnePlus", "PXRLINK", 0, 0, 120, LinkSession.CODEC_HEVC, port, true, LinkSession.CODEC_AUDIO_OPUS, LinkSession.FEC_RS)
            assertNull(cli.connect("127.0.0.1"))
            assertNull(srvFut.get(5, TimeUnit.SECONDS))
            assertEquals(LinkSession.FEC_RS, cli.negotiatedFecMode)
            assertEquals(LinkSession.FEC_RS, srv.negotiatedFecMode)
            pool.shutdownNow()
        }

        // 3. FrameAssembler TYPE_VIDEO_RS recovers 3 arbitrary missing shards (0, 5, 11) in an 12-frag frame
        val rsFrags = 12
        val rsLen = 11 * Wire.MAX_FRAGMENT + 500
        val rsFull = ByteArray(rsLen) { (it * 31 + 11).toByte() }
        val expectedShards = Array(rsFrags) { f ->
            val shard = ByteArray(Wire.RS_SHARD_SIZE)
            val off = f * Wire.MAX_FRAGMENT
            val n = minOf(Wire.MAX_FRAGMENT, rsLen - off)
            shard[0] = (n and 0xFF).toByte()
            shard[1] = ((n ushr 8) and 0xFF).toByte()
            System.arraycopy(rsFull, off, shard, 2, n)
            shard
        }
        val mockRsSolver: (Int, Int, Int, ByteArray, ByteArray) -> Boolean = { dCnt, pCnt, sSize, flat, marks ->
            var missing = 0
            for (i in 0 until dCnt + pCnt) if (marks[i].toInt() != 0) missing++
            if (missing <= pCnt) {
                for (d in 0 until dCnt) {
                    if (marks[d].toInt() != 0) {
                        System.arraycopy(expectedShards[d], 0, flat, d * sSize, sSize)
                    }
                }
                true
            } else {
                false
            }
        }
        val asmRs = FrameAssembler(mockRsSolver)
        val rsDrops = setOf(0, 5, 11)
        for (f in 0 until rsFrags) {
            if (f in rsDrops) continue
            val off = f * Wire.MAX_FRAGMENT
            val n = minOf(Wire.MAX_FRAGMENT, rsLen - off)
            val raw = Wire.packet(Wire.TYPE_VIDEO, f, true, Wire.videoHeader(888, f, rsFrags, 1234L) + rsFull.copyOfRange(off, off + n))
            assertTrue(Wire.parseHeader(raw, raw.size, hdr))
            assertNull(asmRs.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, raw, hdr.payloadOffset, hdr.payloadLen))
        }
        var rsDone: FrameAssembler.Frame? = null
        val dummyParity = ByteArray(Wire.RS_SHARD_SIZE) { 0x5A.toByte() }
        for (pIdx in 0 until Wire.RS_PARITY_MAX) {
            val rsPkt = Wire.packet(
                Wire.TYPE_VIDEO_RS,
                50 + pIdx,
                true,
                Wire.rsHeader(888, 0, rsFrags, pIdx, Wire.RS_PARITY_MAX, rsFrags, 1234L) + dummyParity,
            )
            assertTrue(Wire.parseHeader(rsPkt, rsPkt.size, hdr))
            rsDone = asmRs.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, rsPkt, hdr.payloadOffset, hdr.payloadLen)
        }
        assertNotNull(rsDone)
        assertArrayEquals(rsFull, rsDone!!.data)
        assertEquals(3, asmRs.takeRecovered())
        assertEquals(0, asmRs.takeLost())

        // 4. AudioIn RFC 2198 RED slice parser & PLC late-packet seq deduplication
        val curData = byteArrayOf(1, 2, 3, 4, 5)
        val prevData = byteArrayOf(9, 8, 7)
        val redPayload = byteArrayOf(5, 0) + curData + prevData
        val redSlice = AudioIn.parseRedPacket(redPayload, redPayload.size)
        assertNotNull(redSlice)
        assertEquals(2, redSlice!!.curOff)
        assertEquals(5, redSlice.curLen)
        assertEquals(7, redSlice.prevOff)
        assertEquals(3, redSlice.prevLen)
        assertTrue(AudioIn.shouldPlayAudioSeq(Int.MIN_VALUE, 10))
        assertFalse(AudioIn.shouldPlayAudioSeq(12, 12))
        assertFalse(AudioIn.shouldPlayAudioSeq(12, 11))
        assertTrue(AudioIn.shouldPlayAudioSeq(12, 13))
    }

    @Test
    fun adaptiveRsNack10BitAndDecoderQueueProtectionWork() {
        // 1. DecoderIn 队满时必须抛弃最旧非关键帧并保留新到达的 IDR 关键帧
        val q = java.util.ArrayDeque<Pair<String, Boolean>>()
        q.addLast("p1" to false)
        q.addLast("p2" to false)
        q.addLast("p3" to false)
        q.addLast("p4" to false)
        DecoderIn.enqueuePendingFrame(q, "idr_new" to true, maxQueue = 4) { it.second }
        assertEquals(4, q.size)
        assertTrue(q.any { it.first == "idr_new" && it.second })
        assertFalse(q.any { it.first == "p1" })
        assertEquals(0, DecoderIn.congestionDepth(0, 4))
        assertEquals(0, DecoderIn.congestionDepth(0, 10))
        assertEquals(3, DecoderIn.congestionDepth(3, 6))
        assertEquals(4, DecoderIn.congestionDepth(2, 12))

        // 2. AudioIn 重启序号归零 (>50 跳跃) 允许重置恢复 + AudioOut 静音幅度检测
        assertTrue(AudioIn.shouldPlayAudioSeq(200, 0))
        assertFalse(AudioIn.shouldPlayAudioSeq(200, 198))
        val silentPcm = ByteArray(100)
        assertFalse(AudioOut.hasAudioSignal(silentPcm, silentPcm.size))
        silentPcm[10] = 30
        assertTrue(AudioOut.hasAudioSignal(silentPcm, silentPcm.size))

        // 3. AdaptiveRsController 升档与 5s 冷却回落
        val rsCtrl = AdaptiveRsController(holdMs = 5_000L)
        assertEquals(1, rsCtrl.parityFor(16, 1_000L))
        rsCtrl.onLoss(1, 2_000L)
        assertEquals(2, rsCtrl.parityFor(16, 2_100L))
        rsCtrl.onLoss(2, 3_000L)
        assertEquals(3, rsCtrl.parityFor(16, 3_100L))
        assertEquals(3, rsCtrl.parityFor(16, 6_000L))
        assertEquals(2, rsCtrl.parityFor(16, 8_100L))
        assertEquals(1, rsCtrl.parityFor(16, 13_200L))

        // 4. Wire.TYPE_NACK 与 FrameAssembler 选择性补片恢复超过 RS(16+3) 容限的 4 包丢包
        val hdr = Wire.HeaderView()
        val frags = 16
        val totalLen = 15 * Wire.MAX_FRAGMENT + 400
        val full = ByteArray(totalLen) { (it * 13 + 7).toByte() }
        val asm = FrameAssembler { _, _, _, _, _ -> false }
        val dropSet = setOf(1, 3, 5, 7)
        for (f in 0 until frags) {
            if (f in dropSet) continue
            val off = f * Wire.MAX_FRAGMENT
            val n = minOf(Wire.MAX_FRAGMENT, totalLen - off)
            val pkt = Wire.packet(Wire.TYPE_VIDEO, f, true, Wire.videoHeader(900, f, frags, 42L) + full.copyOfRange(off, off + n))
            assertTrue(Wire.parseHeader(pkt, pkt.size, hdr))
            assertNull(asm.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, pkt, hdr.payloadOffset, hdr.payloadLen))
        }
        val parityPkt = Wire.packet(
            Wire.TYPE_VIDEO_RS,
            99,
            true,
            Wire.rsHeader(900, 0, frags, 0, Wire.RS_PARITY_MAX, frags, 42L) + ByteArray(Wire.RS_SHARD_SIZE),
        )
        assertTrue(Wire.parseHeader(parityPkt, parityPkt.size, hdr))
        assertNull(asm.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, parityPkt, hdr.payloadOffset, hdr.payloadLen))

        val nackBuf = IntArray(Wire.NACK_MAX_FRAGS)
        val (nackFid, nackCount) = asm.collectNackFrags(nackBuf)
        assertEquals(900, nackFid)
        assertEquals(4, nackCount)
        val wireNack = Wire.nackPayload(nackFid, nackBuf, nackCount)
        val parsed = Wire.parseNack(wireNack)
        assertNotNull(parsed)
        assertEquals(900, parsed!!.frameId)
        assertArrayEquals(intArrayOf(1, 3, 5, 7), parsed.frags)

        // 同一帧不会对同一缺失片重复发第二次 NACK
        assertEquals(0, asm.collectNackFrags(nackBuf).second)

        var done: FrameAssembler.Frame? = null
        for (f in parsed.frags) {
            val off = f * Wire.MAX_FRAGMENT
            val n = minOf(Wire.MAX_FRAGMENT, totalLen - off)
            val pkt = Wire.packet(Wire.TYPE_VIDEO, 200 + f, true, Wire.videoHeader(900, f, frags, 42L) + full.copyOfRange(off, off + n))
            assertTrue(Wire.parseHeader(pkt, pkt.size, hdr))
            done = asm.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, pkt, hdr.payloadOffset, hdr.payloadLen)
        }
        assertNotNull(done)
        assertArrayEquals(full, done!!.data)
        assertEquals(0, asm.takeLost())

        // 5. LinkSession HEVC 10-bit 双向协商与 AVC 自动回退 8-bit
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srv = LinkSession("Edge", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_HEVC, port, true, LinkSession.CODEC_AUDIO_OPUS, LinkSession.FEC_RS, prefer10Bit = true)
            val srvFut = pool.submit<String?> { srv.accept(ss) }
            val cli = LinkSession("OnePlus", "PXRLINK", 0, 0, 120, LinkSession.CODEC_HEVC, port, true, LinkSession.CODEC_AUDIO_OPUS, LinkSession.FEC_RS, prefer10Bit = true)
            assertNull(cli.connect("127.0.0.1"))
            assertNull(srvFut.get(5, TimeUnit.SECONDS))
            assertEquals(10, cli.negotiatedBitDepth)
            assertEquals(10, srv.negotiatedBitDepth)
            pool.shutdownNow()
        }
        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srv = LinkSession("Edge", "PXRLINK", 3840, 1080, 60, LinkSession.CODEC_AVC, port, true, LinkSession.CODEC_AUDIO_PCM, LinkSession.FEC_XOR, prefer10Bit = true)
            val srvFut = pool.submit<String?> { srv.accept(ss) }
            val cli = LinkSession("OnePlus", "PXRLINK", 0, 0, 60, LinkSession.CODEC_HEVC, port, true, LinkSession.CODEC_AUDIO_PCM, LinkSession.FEC_XOR, prefer10Bit = true)
            assertNull(cli.connect("127.0.0.1"))
            assertNull(srvFut.get(5, TimeUnit.SECONDS))
            assertEquals(8, cli.negotiatedBitDepth)
            assertEquals(8, srv.negotiatedBitDepth)
            pool.shutdownNow()
        }

        // 6. RS 块尾端连丢最后 4 片 (12, 13, 14, 15) 时即使 curMaxFrag < endFrag - 1 也必须立刻触发 NACK
        val tailAsm = FrameAssembler { _, _, _, _, _ -> false }
        for (f in 0 until 12) {
            val off = f * Wire.MAX_FRAGMENT
            val n = minOf(Wire.MAX_FRAGMENT, totalLen - off)
            val pkt = Wire.packet(Wire.TYPE_VIDEO, f, true, Wire.videoHeader(901, f, frags, 88L) + full.copyOfRange(off, off + n))
            assertTrue(Wire.parseHeader(pkt, pkt.size, hdr))
            assertNull(tailAsm.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, pkt, hdr.payloadOffset, hdr.payloadLen))
        }
        val tailParity = Wire.packet(
            Wire.TYPE_VIDEO_RS,
            99,
            true,
            Wire.rsHeader(901, 0, frags, 0, Wire.RS_PARITY_MAX, frags, 88L) + ByteArray(Wire.RS_SHARD_SIZE),
        )
        assertTrue(Wire.parseHeader(tailParity, tailParity.size, hdr))
        assertNull(tailAsm.pushRaw(hdr.type, hdr.keyframe, hdr.rsv, tailParity, hdr.payloadOffset, hdr.payloadLen))
        val (tailFid, tailCnt) = tailAsm.collectNackFrags(nackBuf)
        assertEquals(901, tailFid)
        assertEquals(4, tailCnt)
        assertArrayEquals(intArrayOf(12, 13, 14, 15), nackBuf.copyOf(tailCnt))
    }

    @Test
    fun goovisD4LiteBoxDetectionMultiHostStandbyAndPeerIpWork() {
        // 1. Wire 待机/恢复信令与 peerIp 记录
        assertEquals(3, Wire.CTRL_STANDBY)
        assertEquals(4, Wire.CTRL_ACTIVE)
        val rec = Wire.parse(Wire.packet(Wire.TYPE_CTRL, 0, false, Wire.ctrlPayload(Wire.CTRL_STANDBY)), 12)
        assertNotNull(rec)
        assertEquals(Wire.CTRL_STANDBY, Wire.parseCtrl(rec!!.payload))

        ServerSocket(0).use { ss ->
            val port = ss.localPort
            val pool = Executors.newSingleThreadExecutor()
            val srv = LinkSession("GOOVIS D4 Lite", "PXRLINK", 1920, 1080, 60, LinkSession.CODEC_HEVC, port, true, LinkSession.CODEC_AUDIO_OPUS, LinkSession.FEC_RS)
            val srvFut = pool.submit<String?> { srv.accept(ss) }
            val cli = LinkSession("OnePlus 11", "PXRLINK", 0, 0, 60, LinkSession.CODEC_HEVC, port, true, LinkSession.CODEC_AUDIO_OPUS, LinkSession.FEC_RS)
            assertNull(cli.connect("127.0.0.1"))
            assertNull(srvFut.get(5, TimeUnit.SECONDS))
            assertEquals("127.0.0.1", srv.peerIp)
            assertEquals("127.0.0.1", cli.peerIp)
            pool.shutdownNow()
        }

        // 2. GOOVIS D4 Lite / 无触屏盒子自动识别 vs 常规手机不误判
        assertTrue(InDisplayActivity.isBoxDisplayDevice("GOOVIS", "D4 Lite", "rk3588s", hasTouchscreen = false))
        assertTrue(InDisplayActivity.isBoxDisplayDevice("Rockchip", "GOOVIS-D4", "rk3588", hasTouchscreen = true))
        assertTrue(InDisplayActivity.isBoxDisplayDevice("Generic", "Box", "unknown", hasTouchscreen = false))
        assertFalse(InDisplayActivity.isBoxDisplayDevice("OnePlus", "PHB110", "kalama", hasTouchscreen = true))
        assertFalse(InDisplayActivity.isBoxDisplayDevice("motorola", "edge s pro", "kona", hasTouchscreen = true))

        // 3. GOOVIS D4 Lite 开机/点图标默认直进无线显示端；手机保持默认触控板路径
        assertTrue(InDisplayActivity.shouldLaunchStreamDisplayHome(isBoxDevice = true, hasSavedAutoOpen = false, savedAutoOpen = false))
        assertTrue(InDisplayActivity.shouldLaunchStreamDisplayHome(isBoxDevice = true, hasSavedAutoOpen = true, savedAutoOpen = true))
        assertFalse(InDisplayActivity.shouldLaunchStreamDisplayHome(isBoxDevice = true, hasSavedAutoOpen = true, savedAutoOpen = false))
        assertFalse(InDisplayActivity.shouldLaunchStreamDisplayHome(isBoxDevice = false, hasSavedAutoOpen = true, savedAutoOpen = true))
    }

    @Test
    fun wireless3dSbsNeverDegradesToMonoUltrawideAndDetectsMismatch() {
        // 1. 无线无头直出 (INVALID_DISPLAY) 下即便 store.view == FLAT_2D，3840x1080 仍保持 SBS 3D 不退化成单目超宽画布
        assertFalse(
            SpaceRenderer.resolveWirelessUltrawide(
                displayId = Display.INVALID_DISPLAY,
                surfaceW = 3840,
                surfaceH = 1080,
                stereoState = null,
                ultrawideRead = null,
                kind = WideKind.BY_VIEW,
                view = GlassesView.FLAT_2D,
            ),
        )
        // 有线眼镜外接屏保留既有 32:9 超宽行为
        assertTrue(
            SpaceRenderer.resolveWirelessUltrawide(
                displayId = 2,
                surfaceW = 3840,
                surfaceH = 1080,
                stereoState = null,
                ultrawideRead = null,
                kind = WideKind.BY_VIEW,
                view = GlassesView.FLAT_2D,
            ),
        )

        // 2. StreamSpaceEngine 3840x1080 视口计划：左右半屏各 1920x1080 且带正常瞳距偏移
        val plan = ViewModeChoice.plan(
            GlassesView.SBS_3D,
            listOf(Triple(3840, 1080, 60f)),
            fastestAllowed = true,
            wide = WideKind.SIDE_BY_SIDE,
            glassesMenuOnly = true,
        )
        assertEquals(StereoMode.SIDE_BY_SIDE, plan.draws)
        assertFalse(plan.canvas)
        val eyes = ViewModeChoice.eyes(plan, 3840, 1080, 63f)
        assertEquals(2, eyes.size)
        assertEquals(0, eyes[0].x)
        assertEquals(1920, eyes[0].width)
        assertEquals(1920, eyes[1].x)
        assertEquals(1920, eyes[1].width)
        assertTrue(eyes[0].offset != eyes[1].offset)

        // 3. 显示端 2D/3D 错配提示 & D4 Lite 系统强制缩放告警
        assertNotNull(InDisplayActivity.mismatchHint(streamW = 3840, displayW = 1920))
        assertNotNull(InDisplayActivity.mismatchHint(streamW = 1920, displayW = 3840))
        assertNull(InDisplayActivity.mismatchHint(streamW = 3840, displayW = 3840))
        assertNull(InDisplayActivity.mismatchHint(streamW = 1920, displayW = 1920))
        assertNotNull(InDisplayActivity.box3dScaleForcedWarning(physicalW = 3840, logicalW = 1920))
        assertNull(InDisplayActivity.box3dScaleForcedWarning(physicalW = 3840, logicalW = 3840))
        assertNull(InDisplayActivity.box3dScaleForcedWarning(physicalW = 1920, logicalW = 1920))

        // 4. 多主机设备名称识别（避免非一加主机也上报 OnePlus 11 导致 3 主机名撞车）
        assertEquals("OnePlus 11 (Pocket XR)", StreamOut.defaultHostName("PHB110"))
        assertEquals("Edge S Pro (Pocket XR)", StreamOut.defaultHostName("XT2153-1"))
        assertEquals("Pixel 9 (Pocket XR)", StreamOut.defaultHostName("Pixel 9"))
        assertEquals("Android Host (Pocket XR)", StreamOut.defaultHostName(""))
    }

    @Test
    fun multiScreenWallLayoutMathAndCycle() {
        assertEquals(WallLayoutMode.SINGLE_FOCUS, WallLayoutMode.AUTO.next())
        assertEquals(WallLayoutMode.WALL_3D, WallLayoutMode.SINGLE_FOCUS.next())
        assertEquals(WallLayoutMode.WALL_FLAT, WallLayoutMode.WALL_3D.next())
        assertEquals(WallLayoutMode.AUTO, WallLayoutMode.WALL_FLAT.next())

        // 2.5.0: 智能(AUTO)单机自动释放为全屏自由空间，>=2 台自动展开 3D 多屏墙
        assertEquals(WallLayoutMode.SINGLE_FOCUS, WallLayoutMath.resolveEffectiveLayout(WallLayoutMode.AUTO, 0))
        assertEquals(WallLayoutMode.SINGLE_FOCUS, WallLayoutMath.resolveEffectiveLayout(WallLayoutMode.AUTO, 1))
        assertEquals(WallLayoutMode.WALL_3D, WallLayoutMath.resolveEffectiveLayout(WallLayoutMode.AUTO, 2))
        assertEquals(WallLayoutMode.WALL_3D, WallLayoutMath.resolveEffectiveLayout(WallLayoutMode.AUTO, 4))
        assertEquals(WallLayoutMode.WALL_FLAT, WallLayoutMath.resolveEffectiveLayout(WallLayoutMode.WALL_FLAT, 1))

        for (count in 1..4) {
            val arc = WallLayoutMath.arcPanels(count)
            assertEquals(count, arc.size)
            for (p in arc) {
                assertTrue(p.centerX.isFinite() && p.centerY.isFinite() && p.centerZ < 0f)
                assertTrue(p.width > 0f && p.height > 0f)
            }
            if (count == 3) {
                assertTrue(arc[0].centerX < arc[1].centerX && arc[1].centerX < arc[2].centerX)
                assertTrue(arc[0].yawDeg > 0f && arc[2].yawDeg < 0f)
            }

            val tiles = WallLayoutMath.flatTiles(count)
            assertEquals(count, tiles.size)
            for (t in tiles) {
                assertTrue(t.ndcLeft >= -1f && t.ndcRight <= 1f && t.ndcLeft < t.ndcRight)
                assertTrue(t.ndcBottom >= -1f && t.ndcTop <= 1f && t.ndcBottom < t.ndcTop)
                val aspectRatio = ((t.ndcRight - t.ndcLeft) * (16f / 9f)) / (t.ndcTop - t.ndcBottom)
                assertEquals(16f / 9f, aspectRatio, 0.05f)
            }
        }

        // 2.0.0: 多屏墙智能协商为 1920x1080（带宽减半）而单屏保留 3840x1080，以及缩放预设循环
        assertEquals(1920 to 1080, StreamIn.effectiveAdvertiseSize(3840, 1080, multiWallActive = true))
        assertEquals(3840 to 1080, StreamIn.effectiveAdvertiseSize(3840, 1080, multiWallActive = false))
        assertEquals(1920 to 1080, StreamIn.effectiveAdvertiseSize(1920, 1080, multiWallActive = true))
        assertEquals(WallScalePreset.STANDARD, WallScalePreset.COMPACT.next())
        assertEquals(WallScalePreset.CINEMA, WallScalePreset.STANDARD.next())
        assertEquals(WallScalePreset.COMPACT, WallScalePreset.CINEMA.next())
        val hInfo = StreamIn.HostInfo("192.168.0.2", "Host", 1920, 1080, 60, "hevc", 8, false, "pcm", true, 0L)
        assertEquals(0, hInfo.liveFps)
        assertEquals(0, hInfo.lostFrames)

        // 2.0.1: 多屏墙不与 refreshDisplayTarget(3840x1080) 互斥触发重协商，且 FOV 缩放无重叠
        assertFalse(StreamIn.shouldRenegotiateForTarget(1920, 1080, 3840, 1080, multiWallActive = true))
        assertTrue(StreamIn.shouldRenegotiateForTarget(3840, 1080, 3840, 1080, multiWallActive = true))
        assertTrue(StreamIn.shouldRenegotiateForTarget(1920, 1080, 3840, 1080, multiWallActive = false))
        assertFalse(StreamIn.shouldRenegotiateForTarget(3840, 1080, 3840, 1080, multiWallActive = false))
        val compactFov = WallLayoutMath.wall3dFovDeg(WallScalePreset.COMPACT)
        val standardFov = WallLayoutMath.wall3dFovDeg(WallScalePreset.STANDARD)
        val cinemaFov = WallLayoutMath.wall3dFovDeg(WallScalePreset.CINEMA)
        assertEquals(68f, compactFov, 0.01f)
        assertEquals(62f, standardFov, 0.01f)
        assertEquals(57f, cinemaFov, 0.01f)

        // 2.1.0: AR透视/深空影院背景模式循环
        assertEquals(WallBackdropMode.CINEMA_DARK, WallBackdropMode.AR_TRANSPARENT.next())
        assertEquals(WallBackdropMode.AR_TRANSPARENT, WallBackdropMode.CINEMA_DARK.next())

        // 2.2.0 / 2.5.0: 硬件安全的防劈半双目映射（绝不在 1920px 2D 画布强劈双视口，也绝不在 3840px 硬件 SBS 拉满单眼）
        assertEquals(WallOutputEyeMode.FORCE_3D_SBS, WallOutputEyeMode.AUTO.next())
        assertEquals(WallOutputEyeMode.FORCE_2D_MONO, WallOutputEyeMode.FORCE_3D_SBS.next())
        assertEquals(WallOutputEyeMode.AUTO, WallOutputEyeMode.FORCE_2D_MONO.next())
        assertTrue(WallLayoutMath.resolveSbsOutput(3840, 1080, WallOutputEyeMode.AUTO))
        assertTrue(WallLayoutMath.resolveSbsOutput(3840, 1080, WallOutputEyeMode.FORCE_2D_MONO))
        assertTrue(WallLayoutMath.resolveSbsOutput(3840, 1080, WallOutputEyeMode.FORCE_3D_SBS))
        assertFalse(WallLayoutMath.resolveSbsOutput(1920, 1080, WallOutputEyeMode.AUTO))
        assertFalse(WallLayoutMath.resolveSbsOutput(1920, 1080, WallOutputEyeMode.FORCE_3D_SBS))
        assertFalse(WallLayoutMath.resolveSbsOutput(1920, 1080, WallOutputEyeMode.FORCE_2D_MONO))
        assertEquals(1920 to 1080, StreamIn.effectiveAdvertiseSize(3840, 1080, multiWallActive = false, forceMono2d = true))
        assertTrue(StreamIn.shouldRenegotiateForTarget(3840, 1080, 3840, 1080, multiWallActive = false, forceMono2d = true))
        // 2.5.0 / 2.6.0: GOOVIS wm override 下以真实 Surface 尺寸为准；无 override 时以物理显示器模式为准（避免旧 Surface 残留）
        assertEquals(1920 to 1080, InDisplayActivity.resolveOutputSurfaceSize(3840, 1080, 1920, 1080))
        assertEquals(3840 to 1080, InDisplayActivity.resolveOutputSurfaceSize(3840, 1080, 3840, 1080))
        assertEquals(3840 to 1080, InDisplayActivity.resolveOutputSurfaceSize(3840, 1080, 0, 0))
        assertEquals(1920 to 1080, InDisplayActivity.resolveOutputSurfaceSize(0, 0, 0, 0))
        assertEquals(3840 to 1080, InDisplayActivity.resolveEffectiveDisplaySize(3840, 1080, 3840, 1920, 1080))
        assertEquals(1920 to 1080, InDisplayActivity.resolveEffectiveDisplaySize(1920, 1080, 1920, 3840, 1080))
        assertEquals(1920 to 1080, InDisplayActivity.resolveEffectiveDisplaySize(3840, 1080, 1920, 1920, 1080))
        assertTrue(InDisplayActivity.shouldAttemptBoxSizeReset(3840, 1920, attempts = 0, elapsedSinceLastMs = 2_000L))
        assertFalse(InDisplayActivity.shouldAttemptBoxSizeReset(3840, 1920, attempts = 1, elapsedSinceLastMs = 400L))
        assertFalse(InDisplayActivity.shouldAttemptBoxSizeReset(3840, 1920, attempts = 5, elapsedSinceLastMs = 5_000L))
        assertFalse(InDisplayActivity.shouldAttemptBoxSizeReset(3840, 3840, attempts = 0, elapsedSinceLastMs = 5_000L))
        assertFalse(InDisplayActivity.shouldAttemptBoxSizeReset(1920, 1920, attempts = 0, elapsedSinceLastMs = 5_000L))
    }

    @Test
    fun antiLeakAgcBoostsQuietSignalProtectsNoiseFloorAndPreventsClipping() {
        fun makeSinePcm(amplitude: Int, samples: Int = 480): ByteArray {
            val bytes = ByteArray(samples * 2)
            for (i in 0 until samples) {
                val s = kotlin.math.round(amplitude * kotlin.math.sin(2.0 * Math.PI * i / 48.0)).toInt().coerceIn(-32767, 32767)
                bytes[i * 2] = (s and 0xFF).toByte()
                bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
            }
            return bytes
        }
        fun peakOf(pcm: ByteArray): Int {
            var peak = 0
            for (i in 0 until (pcm.size and 1.inv()) step 2) {
                val s = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort().toInt()
                val a = kotlin.math.abs(s)
                if (a > peak) peak = a
            }
            return peak
        }

        // 1. Quiet step-1 speaker signal (amp=400) gains smooth envelope across 10ms frames without clipping (2.6.0 max 6x gain)
        var gain = 1.0f
        var lastPeak = 0
        repeat(20) {
            val quiet = makeSinePcm(400)
            gain = AudioOut.applyAntiLeakGain(quiet, quiet.size, gain)
            lastPeak = peakOf(quiet)
            assertTrue("Output peak $lastPeak exceeded int16 safe bound", lastPeak <= 32767)
        }
        assertTrue("Expected boosted peak > 1400, got $lastPeak", lastPeak > 1400)
        assertTrue("Expected gain in 1.5..6.0, got $gain", gain > 1.5f && gain <= 6.0f)

        // 2. Tiny digital noise floor (amp=2) must stay completely untouched and decay gain back toward 1.0
        val silent = makeSinePcm(2)
        val before = silent.copyOf()
        val decayedGain = AudioOut.applyAntiLeakGain(silent, silent.size, gain)
        assertArrayEquals(before, silent)
        assertTrue(peakOf(silent) <= 2)
        assertTrue(decayedGain < gain)

        // 3. Already-loud signal (amp=28000) stays near 1.0x gain and <= 32767 without int16 overflow
        val loud = makeSinePcm(28000)
        val loudGain = AudioOut.applyAntiLeakGain(loud, loud.size, 1.0f)
        val loudPeak = peakOf(loud)
        assertTrue("Expected loud gain <= 1.1, got $loudGain", loudGain <= 1.1f)
        assertTrue("Expected loud peak <= 32767, got $loudPeak", loudPeak <= 32767)
    }

    @Test
    fun wirePointerPayloadRoundtripAndHeadAirMouseBounds() {
        for (act in listOf(Wire.PTR_MOVE_ABS, Wire.PTR_DOWN, Wire.PTR_UP, Wire.PTR_SCROLL, Wire.PTR_DESKTOP_MODE)) {
            val payload = Wire.pointerPayload(act, x = 0.375f, y = -120.5f, buttons = 2)
            assertEquals(Wire.POINTER_PAYLOAD_BYTES, payload.size)
            val parsed = Wire.parsePointer(payload)
            assertNotNull(parsed)
            assertEquals(act, parsed!!.action)
            assertEquals(2, parsed.buttons)
            assertEquals(0.375f, parsed.x, 1e-5f)
            assertEquals(-120.5f, parsed.y, 1e-5f)
        }
        assertNull(Wire.parsePointer(ByteArray(4)))

        assertEquals(DisplayCursorMode.DPAD_CURSOR, DisplayCursorMode.OFF.next())
        assertEquals(DisplayCursorMode.HEAD_AIR_MOUSE, DisplayCursorMode.DPAD_CURSOR.next())
        assertEquals(DisplayCursorMode.OFF, DisplayCursorMode.HEAD_AIR_MOUSE.next())

        val (cx, cy) = WallLayoutMath.headPoseToCursor(Quat.IDENTITY)
        assertEquals(0.5f, cx, 1e-3f)
        assertEquals(0.5f, cy, 1e-3f)

        val (rx, ry) = WallLayoutMath.headPoseToCursor(Quat.fromYawPitch(yawDeg = 6f, pitchDeg = 3.75f))
        assertTrue("Turn right should shift cursor right (>0.5), got $rx", rx > 0.65f)
        assertTrue("Look up should shift cursor up (<0.5), got $ry", ry < 0.35f)

        // 4. AudioIn RED sequence reset works cleanly across host reconnects
        val aIn = AudioIn(useOpus = false)
        aIn.feed(0, ByteArray(16) { 1 }, 0)
        aIn.resetSequence()
        aIn.close()
    }

    @Test
    fun streamPowerPolicyIdlePacingBitrateCapAndOnDemandWallRender() {
        assertEquals(1_000_000_000L / 60, StreamPowerPolicy.effectiveFramePeriodNs(60, idleMs = 0L, ecoMode = false))
        assertEquals(1_000_000_000L / 20, StreamPowerPolicy.effectiveFramePeriodNs(60, idleMs = StreamPowerPolicy.IDLE_THRESHOLD_MS, ecoMode = false))
        assertEquals(1_000_000_000L / 12, StreamPowerPolicy.effectiveFramePeriodNs(120, idleMs = StreamPowerPolicy.IDLE_THRESHOLD_MS, ecoMode = true))
        assertEquals(1_000_000_000L / 8, StreamPowerPolicy.effectiveFramePeriodNs(60, idleMs = StreamPowerPolicy.DEEP_IDLE_THRESHOLD_MS, ecoMode = false))
        assertEquals(1_000_000_000L / 5, StreamPowerPolicy.effectiveFramePeriodNs(60, idleMs = StreamPowerPolicy.DEEP_IDLE_THRESHOLD_MS, ecoMode = true))
        assertEquals(1_000_000_000L / 15, StreamPowerPolicy.effectiveFramePeriodNs(10, idleMs = 0L, ecoMode = false))

        assertEquals(30_000_000, StreamPowerPolicy.effectiveBitrateBps(30_000_000, ecoMode = false))
        assertEquals(14_000_000, StreamPowerPolicy.effectiveBitrateBps(60_000_000, ecoMode = true))
        assertEquals(8_000_000, StreamPowerPolicy.effectiveBitrateBps(8_000_000, ecoMode = true))

        // 0 hosts: draw once when sceneDirty, skip subsequent idle VSyncs
        assertTrue(StreamPowerPolicy.shouldRenderWallFrame(isWall3d = true, headTrackingEnabled = true, hasVisibleSlots = false, sceneDirty = true, anySlotDirty = false))
        assertFalse(StreamPowerPolicy.shouldRenderWallFrame(isWall3d = true, headTrackingEnabled = true, hasVisibleSlots = false, sceneDirty = false, anySlotDirty = false))

        // Active 3DoF 3D wall renders continuously for smooth head perspective
        assertTrue(StreamPowerPolicy.shouldRenderWallFrame(isWall3d = true, headTrackingEnabled = true, hasVisibleSlots = true, sceneDirty = false, anySlotDirty = false))

        // 0DoF / SINGLE_FOCUS / WALL_FLAT skip empty VSyncs when neither UI nor video frame is dirty
        assertFalse(StreamPowerPolicy.shouldRenderWallFrame(isWall3d = true, headTrackingEnabled = false, hasVisibleSlots = true, sceneDirty = false, anySlotDirty = false))
        assertFalse(StreamPowerPolicy.shouldRenderWallFrame(isWall3d = false, headTrackingEnabled = true, hasVisibleSlots = true, sceneDirty = false, anySlotDirty = false))
        assertTrue(StreamPowerPolicy.shouldRenderWallFrame(isWall3d = false, headTrackingEnabled = true, hasVisibleSlots = true, sceneDirty = false, anySlotDirty = true))
        assertTrue(StreamPowerPolicy.shouldRenderWallFrame(isWall3d = false, headTrackingEnabled = true, hasVisibleSlots = true, sceneDirty = true, anySlotDirty = false))

        // Zero-alloc POSE coalescing: 125 Hz when rotating, 20 Hz when stationary
        assertFalse(StreamPowerPolicy.shouldTransmitPose(elapsedNs = 4_000_000L, gyroMagRadS = 0.5f, quatDot = 0.9999f))
        assertTrue(StreamPowerPolicy.shouldTransmitPose(elapsedNs = 8_000_000L, gyroMagRadS = 0.5f, quatDot = 0.9999f))
        assertFalse(StreamPowerPolicy.shouldTransmitPose(elapsedNs = 20_000_000L, gyroMagRadS = 0.002f, quatDot = 1.0f))
        assertTrue(StreamPowerPolicy.shouldTransmitPose(elapsedNs = 50_000_000L, gyroMagRadS = 0.002f, quatDot = 1.0f))

        // AdaptiveRsController(minLevel=0) decays to 0 parity after 10s clean link, snaps up on loss or RTT >= 20ms
        val ecoRs = AdaptiveRsController(holdMs = 5_000L, minLevel = 0)
        assertEquals(1, ecoRs.parityFor(16, 1_000L))
        assertEquals(0, ecoRs.parityFor(16, 11_100L))
        ecoRs.onRtt(22f, 12_000L)
        assertEquals(1, ecoRs.parityFor(16, 12_100L))
        ecoRs.onLoss(2, 13_000L)
        assertEquals(3, ecoRs.parityFor(16, 13_100L))

        // Audio DTX suppresses silence after 250ms (25 consecutive 10ms silent frames) and wakes immediately on signal
        assertFalse(com.hayeco.flipspaces.streamout.AudioOut.shouldSuppressSilence(hasSignal = false, silentStreak = 24))
        assertTrue(com.hayeco.flipspaces.streamout.AudioOut.shouldSuppressSilence(hasSignal = false, silentStreak = 25))
        assertFalse(com.hayeco.flipspaces.streamout.AudioOut.shouldSuppressSilence(hasSignal = true, silentStreak = 30))
    }
}

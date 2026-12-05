package com.hayeco.flipspaces.streamin

import android.view.Surface
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.core.spatial.ImuReportType
import com.hayeco.flipspaces.streamlink.FrameAssembler
import com.hayeco.flipspaces.streamlink.LinkSession
import com.hayeco.flipspaces.streamlink.StreamOpus
import com.hayeco.flipspaces.streamlink.StreamRs
import com.hayeco.flipspaces.streamlink.Wire
import com.hayeco.flipspaces.streamout.WirelessImu
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 1.6.52 / 1.6.66: Edge S Pro 端的串流显示会话。
 * - 常驻 TCP/UDP 监听与 6s 空闲自动重连；
 * - 支持热切换渲染 Surface（如手机预览 ↔ VITURE Pro Gen1 眼镜 Presentation 或 2D/3D 分辨率切换）而不断开 WiFi Direct；
 * - 集成 XOR FEC 单包无感恢复、48kHz 低延迟无线音频播放（[AudioIn]），以及 2MB UDP 大缓冲。
 */
class StreamIn(
    private val pairCode: String,
    initialOutput: Surface? = null,
    initialWidth: Int = 3840,
    initialHeight: Int = 1080,
    private val fps: Int = 60,
    private val preferHevc: Boolean = true,
    private val preferAudio: Boolean = true,
    private val batteryProvider: () -> Int = { -1 },
) {
    data class Stats(
        val linked: Boolean,
        val peerName: String = "",
        val width: Int = 0,
        val height: Int = 0,
        val codec: String = "",
        val fps: Int = 0,
        val fecRecovered: Int = 0,
        val lostFrames: Int = 0,
        val imuSent: Long = 0L,
        val imuHz: Int = 0,
        val audioOn: Boolean = false,
        val audioCodec: String = "pcm",
        val poseDirect: Boolean = false,
        val bitDepth: Int = 8,
        val nackSent: Int = 0,
    )

    interface Listener {
        fun onText(text: String)
        fun onError(text: String)
        fun onVideoActive() {}
        fun onStats(stats: Stats) {}
    }

    private val surfaceLock = Any()
    @Volatile private var outputSurface: Surface? = initialOutput
    @Volatile private var targetWidth: Int = initialWidth
    @Volatile private var targetHeight: Int = initialHeight

    private var server: ServerSocket? = null
    private var socket: DatagramSocket? = null
    private var decoder: DecoderIn? = null
    private var audioIn: AudioIn? = null
    @Volatile private var activeMime: String = LinkSession.mimeOf(LinkSession.CODEC_HEVC)
    @Volatile private var activeCodecName: String = ""
    @Volatile private var streamWidth: Int = initialWidth
    @Volatile private var streamHeight: Int = initialHeight
    @Volatile private var streamFps: Int = fps.coerceIn(30, 120)
    @Volatile private var negotiatedBitDepth: Int = 8
    @Volatile private var linkedSession: Boolean = false

    @Volatile private var peer: InetAddress? = null
    @Volatile private var peerPort: Int = Wire.PORT_STREAM
    @Volatile private var closed = false

    private val assembler = FrameAssembler()
    private val nackScratch = IntArray(Wire.NACK_MAX_FRAGS)
    private var seenKey = false
    private var feedbackMs = 0L
    private var lastIdrMs = 0L
    private var lastStatsMs = 0L
    private val decodedFrames = AtomicInteger(0)
    private val fecRecoveredTotal = AtomicInteger(0)
    private val lostTotal = AtomicInteger(0)
    private val nackSentTotal = AtomicInteger(0)
    private val imuSentTotal = AtomicLong(0L)
    @Volatile private var poseDirectActive = false
    @Volatile private var negotiatedAudioCodecName = LinkSession.CODEC_AUDIO_PCM
    private var prevImuSent = 0L
    @Volatile private var forceReconnect = false

    var listener: Listener? = null

    /** 热更新目标渲染 Surface 与当前眼镜分辨率（不断开当前会话与 P2P）。 */
    fun setOutputSurface(surface: Surface?, width: Int, height: Int) {
        synchronized(surfaceLock) {
            val sameSurface = outputSurface === surface
            val sameSize = (width <= 0 || targetWidth == width) && (height <= 0 || targetHeight == height)
            if (sameSurface && sameSize && (decoder != null || !linkedSession || surface == null)) {
                return
            }
            outputSurface = surface
            if (width > 0 && height > 0) {
                targetWidth = width
                targetHeight = height
            }
            val oldDec = decoder
            decoder = null
            runCatching { oldDec?.close() }
            if (!closed && linkedSession && surface != null && surface.isValid) {
                decoder = DecoderIn(streamWidth, streamHeight, surface, activeMime, streamFps) { queue ->
                    feedback(queue, 0)
                }
                seenKey = false
                requestIdr()
            }
        }
    }

    /** 通知主机端（一加 11）按新的眼镜 2D/3D 分辨率快速重协商。 */
    fun requestResolutionSync(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        targetWidth = width
        targetHeight = height
        if (!linkedSession || (streamWidth == width && streamHeight == height)) return
        Thread({
            sendCtrlBlocking(Wire.CTRL_RENEGOTIATE)
            forceReconnect = true
            runCatching { socket?.close() }
        }, "stream-in-reneg").start()
    }

    /** 请求主机端空间回正视角。 */
    fun sendRecenter(): Boolean {
        if (!linkedSession || peer == null) return false
        Thread({
            sendCtrlBlocking(Wire.CTRL_RECENTER)
        }, "stream-in-recenter").start()
        return true
    }

    private fun sendCtrlBlocking(cmd: Int) {
        val sock = socket ?: return
        val addr = peer ?: return
        val port = peerPort
        val pkt = Wire.packet(Wire.TYPE_CTRL, 0, false, Wire.ctrlPayload(cmd))
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, port)) }
    }

    fun start() {
        Thread({
            runCatching {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(Wire.PORT_CONTROL))
                }
                server = ss
                val wantCodec = if (preferHevc) LinkSession.CODEC_HEVC else LinkSession.CODEC_AVC
                while (!closed) {
                    val advW = targetWidth
                    val advH = targetHeight
                    listener?.onText("listening on ${Wire.PORT_CONTROL} (${advW}x${advH}, $wantCodec)...")
                    listener?.onStats(Stats(linked = false, imuSent = imuSentTotal.get()))

                    val wantAudioCodec = if (preferAudio && StreamOpus.available) LinkSession.CODEC_AUDIO_OPUS else LinkSession.CODEC_AUDIO_PCM
                    val wantFecMode = if (StreamRs.available) LinkSession.FEC_RS else LinkSession.FEC_XOR
                    val s = LinkSession(
                        name = "Edge S Pro (Pocket XR)",
                        pairCode = pairCode,
                        width = advW,
                        height = advH,
                        fps = fps,
                        preferredCodec = wantCodec,
                        preferAudio = preferAudio,
                        preferredAudioCodec = wantAudioCodec,
                        preferredFecMode = wantFecMode,
                        prefer10Bit = preferHevc,
                    )
                    val err = s.accept(ss)
                    if (closed) break
                    if (err != null) {
                        listener?.onText("handshake rejected ($err); waiting...")
                        continue
                    }

                    val sock = DatagramSocket(null).apply {
                        reuseAddress = true
                        bind(InetSocketAddress(Wire.PORT_STREAM))
                        soTimeout = 1000
                        receiveBufferSize = UDP_RCV_BUF_BYTES
                        sendBufferSize = UDP_SND_BUF_BYTES
                    }
                    socket = sock
                    peer = null
                    peerPort = Wire.PORT_STREAM
                    assembler.reset()
                    poseDirectActive = false
                    seenKey = false
                    forceReconnect = false
                    decodedFrames.set(0)
                    fecRecoveredTotal.set(0)
                    lostTotal.set(0)
                    nackSentTotal.set(0)
                    prevImuSent = imuSentTotal.get()

                    val mime = LinkSession.mimeOf(s.negotiatedCodec)
                    activeMime = mime
                    activeCodecName = s.negotiatedCodec
                    streamWidth = s.peerWidth
                    streamHeight = s.peerHeight
                    streamFps = s.peerFps.coerceIn(30, 120)
                    negotiatedBitDepth = s.negotiatedBitDepth
                    linkedSession = true

                    var audioActive = false
                    negotiatedAudioCodecName = s.negotiatedAudioCodec
                    if (s.negotiatedAudio) {
                        val useOpus = s.negotiatedAudioCodec == LinkSession.CODEC_AUDIO_OPUS
                        val aIn = AudioIn(useOpus = useOpus)
                        if (aIn.start()) {
                            audioIn = aIn
                            audioActive = true
                        }
                    }

                    synchronized(surfaceLock) {
                        val surf = outputSurface
                        if (surf != null && surf.isValid) {
                            decoder = DecoderIn(streamWidth, streamHeight, surf, mime, streamFps) { queue ->
                                feedback(queue, 0)
                            }
                        }
                    }

                    listener?.onText(
                        "linked: ${s.peerName} (${streamWidth}x${streamHeight}@${streamFps}fps, ${s.negotiatedCodec} ${negotiatedBitDepth}bit, " +
                            "Audio=${if (audioActive) negotiatedAudioCodecName.uppercase() else "OFF"}); rtt ${"%.1f".format(s.rttNs / 1e6)} ms",
                    )
                    listener?.onStats(
                        Stats(
                            linked = true,
                            peerName = s.peerName,
                            width = streamWidth,
                            height = streamHeight,
                            codec = activeCodecName,
                            fps = 0,
                            fecRecovered = 0,
                            imuSent = imuSentTotal.get(),
                            audioOn = audioActive,
                            audioCodec = negotiatedAudioCodecName,
                            poseDirect = poseDirectActive,
                            bitDepth = negotiatedBitDepth,
                            nackSent = 0,
                        ),
                    )

                    WirelessImu.forward = { reports -> sendImu(reports) }
                    receiveLoop(sock, s.peerName, audioActive)

                    linkedSession = false
                    WirelessImu.forward = null
                    synchronized(surfaceLock) {
                        runCatching { decoder?.close() }
                        decoder = null
                    }
                    runCatching { audioIn?.close() }
                    audioIn = null
                    runCatching { sock.close() }
                    socket = null
                    peer = null
                    listener?.onStats(Stats(linked = false, imuSent = imuSentTotal.get()))
                    if (!closed) {
                        listener?.onText("stream idle/disconnected; ready to reconnect")
                    }
                }
            }.onFailure { t ->
                if (!closed) listener?.onError("${t.javaClass.simpleName}: ${t.message}")
                close()
            }
        }, "stream-in-main").start()
    }

    private fun receiveLoop(sock: DatagramSocket, peerName: String, audioActive: Boolean) {
        val buf = ByteArray(Wire.MAX_FRAGMENT + 128)
        val packet = DatagramPacket(buf, buf.size)
        val hdr = Wire.HeaderView()
        var gotVideo = false
        var lastVideoMs = 0L
        lastStatsMs = System.currentTimeMillis()

        while (!closed && !forceReconnect) {
            try {
                sock.receive(packet)
            } catch (_: Exception) {
                if (closed || forceReconnect) break
                val now = System.currentTimeMillis()
                maybeReportStats(peerName, audioActive, now)
                if (gotVideo && now - lastVideoMs > IDLE_RECONNECT_MS) {
                    break
                }
                continue
            }

            val now = System.currentTimeMillis()
            if (Wire.parseHeader(buf, packet.length, hdr)) {
                when (hdr.type) {
                    Wire.TYPE_VIDEO, Wire.TYPE_VIDEO_FEC, Wire.TYPE_VIDEO_RS -> {
                        peer = packet.address
                        peerPort = packet.port
                        lastVideoMs = now
                        if (!gotVideo) {
                            gotVideo = true
                            listener?.onVideoActive()
                        }
                        val frame = assembler.pushRaw(
                            hdr.type,
                            hdr.keyframe,
                            hdr.rsv,
                            buf,
                            hdr.payloadOffset,
                            hdr.payloadLen,
                        )
                        val rec = assembler.takeRecovered()
                        if (rec > 0) fecRecoveredTotal.addAndGet(rec)
                        val lost = assembler.takeLost()
                        if (lost > 0) {
                            lostTotal.addAndGet(lost)
                            seenKey = false
                            requestIdr()
                            feedback(0, lost)
                        }
                        if (frame != null) {
                            if (frame.keyframe) seenKey = true
                            if (seenKey) {
                                val dec = synchronized(surfaceLock) { decoder }
                                if (dec != null) {
                                    dec.feed(frame.data, frame.ptsMs, frame.keyframe)
                                    decodedFrames.incrementAndGet()
                                }
                            } else {
                                requestIdr()
                            }
                        } else if (seenKey || hdr.keyframe) {
                            val (nackFid, nackCnt) = assembler.collectNackFrags(nackScratch)
                            if (nackCnt > 0 && nackFid >= 0) {
                                val payload = Wire.nackPayload(nackFid, nackScratch, nackCnt)
                                val nackPkt = Wire.packet(Wire.TYPE_NACK, 0, false, payload)
                                runCatching { sock.send(DatagramPacket(nackPkt, nackPkt.size, packet.address, packet.port)) }
                                nackSentTotal.addAndGet(nackCnt)
                            }
                        }
                    }
                    Wire.TYPE_AUDIO -> {
                        if (audioActive && hdr.payloadLen > Wire.AUDIO_TAIL) {
                            val slice = buf.copyOfRange(
                                hdr.payloadOffset + Wire.AUDIO_TAIL,
                                hdr.payloadOffset + hdr.payloadLen,
                            )
                            audioIn?.feed(hdr.seq, slice, hdr.rsv)
                        }
                    }
                    Wire.TYPE_CLOCK -> {
                        peer = packet.address
                        peerPort = packet.port
                        val t1 = if (hdr.payloadLen >= 8) longAt(buf, hdr.payloadOffset) else 0L
                        val resp = ByteArray(16)
                        putLong(resp, 0, t1)
                        putLong(resp, 8, System.nanoTime())
                        val pkt = Wire.packet(Wire.TYPE_CLOCK, 0, false, resp)
                        runCatching { sock.send(DatagramPacket(pkt, pkt.size, packet.address, packet.port)) }
                    }
                }
            }
            maybeReportStats(peerName, audioActive, now)
        }
    }

    private fun maybeReportStats(peerName: String, audioActive: Boolean, now: Long) {
        val elapsed = now - lastStatsMs
        if (elapsed < 1000L) return
        val frames = decodedFrames.getAndSet(0)
        val curFps = ((frames * 1000L) / elapsed).toInt()
        lastStatsMs = now
        val sentNow = imuSentTotal.get()
        val imuDelta = (sentNow - prevImuSent).coerceAtLeast(0L)
        prevImuSent = sentNow
        val imuHz = ((imuDelta * 1000L) / elapsed).toInt()
        listener?.onStats(
            Stats(
                linked = true,
                peerName = peerName,
                width = streamWidth,
                height = streamHeight,
                codec = activeCodecName,
                fps = curFps,
                fecRecovered = fecRecoveredTotal.get(),
                lostFrames = lostTotal.get(),
                imuSent = sentNow,
                imuHz = imuHz,
                audioOn = audioActive,
                audioCodec = negotiatedAudioCodecName,
                poseDirect = poseDirectActive,
                bitDepth = negotiatedBitDepth,
                nackSent = nackSentTotal.get(),
            ),
        )
    }

    private fun requestIdr() {
        val sock = socket ?: return
        val addr = peer ?: return
        val port = peerPort
        val now = System.currentTimeMillis()
        if (now - lastIdrMs < 500L) return
        lastIdrMs = now
        val pkt = Wire.packet(Wire.TYPE_IDR, 0, false, ByteArray(0))
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, port)) }
    }

    private var lastBatReadMs = 0L
    private var cachedBatPct = -1

    private fun readBatteryCached(now: Long): Int {
        if (now - lastBatReadMs >= 15_000L || lastBatReadMs == 0L) {
            lastBatReadMs = now
            cachedBatPct = runCatching { batteryProvider() }.getOrElse { -1 }
        }
        return cachedBatPct
    }

    private fun feedback(queue: Int, lost: Int) {
        val sock = socket ?: return
        val addr = peer ?: return
        val port = peerPort
        val now = System.currentTimeMillis()
        if (lost <= 0 && now - feedbackMs < 100L) return
        feedbackMs = now
        val payload = Wire.feedbackPayload(queue.coerceIn(0, 255), lost.coerceIn(0, 255), readBatteryCached(now))
        val pkt = Wire.packet(Wire.TYPE_FEEDBACK, 0, false, payload)
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, port)) }
    }

    private fun sendImu(reports: List<ImuReport>) {
        val sock = socket ?: return
        val addr = peer ?: return
        val port = peerPort
        for (r in reports) {
            if (r.type != ImuReportType.IMU) continue
            val q = r.orientation
            val pkt = if (q != null) {
                poseDirectActive = true
                val payload = Wire.posePayload(
                    tsUs = r.timestampNs / 1_000L,
                    qw = q.w, qx = q.x, qy = q.y, qz = q.z,
                    gx = r.gyro.x, gy = r.gyro.y, gz = r.gyro.z,
                )
                Wire.packet(Wire.TYPE_POSE, 0, false, payload)
            } else {
                val tsMs = r.timestampNs / 1_000_000L
                val subUs = ((r.timestampNs / 1_000L) % 1_000L).toInt().coerceIn(0, 999)
                val payload = Wire.imuPayload(
                    tsMs,
                    r.gyro.x, r.gyro.y, r.gyro.z,
                    r.accel.x, r.accel.y, r.accel.z,
                    subMsUs = subUs,
                )
                Wire.packet(Wire.TYPE_IMU, 0, false, payload)
            }
            runCatching {
                sock.send(DatagramPacket(pkt, pkt.size, addr, port))
                imuSentTotal.incrementAndGet()
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        linkedSession = false
        WirelessImu.forward = null
        runCatching { socket?.close() }
        runCatching { server?.close() }
        synchronized(surfaceLock) {
            runCatching { decoder?.close() }
            decoder = null
        }
        runCatching { audioIn?.close() }
        audioIn = null
        socket = null
        server = null
    }

    private fun longAt(b: ByteArray, o: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = v or ((b[o + i].toLong() and 0xFF) shl (8 * i))
        return v
    }

    private fun putLong(b: ByteArray, o: Int, v: Long) {
        var x = v
        for (i in 0 until 8) {
            b[o + i] = (x and 0xFF).toByte()
            x = x shr 8
        }
    }

    companion object {
        private const val TAG = "StreamIn"
        private const val IDLE_RECONNECT_MS = 6_000L
        private const val UDP_RCV_BUF_BYTES = 2 * 1024 * 1024
        private const val UDP_SND_BUF_BYTES = 512 * 1024
    }
}

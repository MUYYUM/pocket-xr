package com.hayeco.flipspaces.streamin

import android.view.Surface
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.streamlink.FrameAssembler
import com.hayeco.flipspaces.streamlink.LinkSession
import com.hayeco.flipspaces.streamlink.Wire
import com.hayeco.flipspaces.streamout.WirelessImu
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * 1.6.52 / 1.6.65: Edge S Pro 端的串流显示会话。监听 TCP/UDP，自动支持 HEVC/AVC 协商、
 * 断线自动重等待接入、解码输出到 [output] surface，并将眼镜 IMU 经 [WirelessImu.forward] 转发给一加 11。
 */
class StreamIn(
    private val pairCode: String,
    private val output: Surface,
    private val width: Int = 3840,
    private val height: Int = 1080,
    private val fps: Int = 60,
    private val preferHevc: Boolean = true,
) {
    private var server: ServerSocket? = null
    private var socket: DatagramSocket? = null
    private var decoder: DecoderIn? = null
    @Volatile private var peer: InetAddress? = null
    @Volatile private var peerPort: Int = Wire.PORT_STREAM
    @Volatile private var closed = false

    private val assembler = FrameAssembler()
    private var seenKey = false
    private var feedbackMs = 0L
    private var lastIdrMs = 0L

    interface Listener {
        fun onText(text: String)
        fun onError(text: String)
        fun onVideoActive() {}
    }

    var listener: Listener? = null

    fun start() {
        Thread {
            runCatching {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(Wire.PORT_CONTROL))
                }
                server = ss
                val wantCodec = if (preferHevc) LinkSession.CODEC_HEVC else LinkSession.CODEC_AVC
                while (!closed) {
                    listener?.onText("listening on ${Wire.PORT_CONTROL} ($wantCodec)...")
                    val s = LinkSession("Edge S Pro (Pocket XR)", pairCode, width, height, fps, wantCodec)
                    val err = s.accept(ss)
                    if (closed) break
                    if (err != null) {
                        listener?.onText("handshake rejected ($err); waiting...")
                        continue
                    }

                    val sock = DatagramSocket(null).apply {
                        reuseAddress = true
                        bind(InetSocketAddress(Wire.PORT_STREAM))
                        soTimeout = 2000
                    }
                    socket = sock
                    peer = null
                    peerPort = Wire.PORT_STREAM
                    assembler.reset()
                    seenKey = false

                    val mime = LinkSession.mimeOf(s.negotiatedCodec)
                    listener?.onText("linked: ${s.peerName} (${s.negotiatedCodec}); rtt ${"%.1f".format(s.rttNs / 1e6)} ms")

                    val dec = DecoderIn(s.peerWidth, s.peerHeight, output, mime) { queue -> feedback(queue, 0) }
                    decoder = dec
                    WirelessImu.forward = { reports -> sendImu(reports) }

                    receiveLoop(sock)

                    WirelessImu.forward = null
                    runCatching { dec.close() }
                    runCatching { sock.close() }
                    decoder = null
                    socket = null
                    peer = null
                    if (!closed) {
                        listener?.onText("stream idle/disconnected; ready to reconnect")
                    }
                }
            }.onFailure { t ->
                if (!closed) listener?.onError("${t.javaClass.simpleName}: ${t.message}")
                close()
            }
        }.start()
    }

    private fun receiveLoop(sock: DatagramSocket) {
        val buf = ByteArray(Wire.MAX_FRAGMENT + 64)
        val packet = DatagramPacket(buf, buf.size)
        var gotVideo = false
        var lastVideoMs = 0L
        while (!closed) {
            try {
                sock.receive(packet)
            } catch (_: Exception) {
                if (closed) break
                if (gotVideo && System.currentTimeMillis() - lastVideoMs > IDLE_RECONNECT_MS) {
                    break
                }
                continue
            }
            val p = Wire.parse(buf, packet.length) ?: continue
            when (p.type) {
                Wire.TYPE_VIDEO -> {
                    peer = packet.address
                    peerPort = packet.port
                    lastVideoMs = System.currentTimeMillis()
                    if (!gotVideo) {
                        gotVideo = true
                        listener?.onVideoActive()
                    }
                    val frame = assembler.push(p)
                    val lost = assembler.takeLost()
                    if (lost > 0) {
                        seenKey = false
                        requestIdr()
                        feedback(0, lost)
                    }
                    if (frame != null) {
                        if (frame.keyframe) seenKey = true
                        if (seenKey) {
                            decoder?.feed(frame.data, frame.ptsMs, frame.keyframe)
                        } else {
                            requestIdr()
                        }
                    }
                }
                Wire.TYPE_CLOCK -> {
                    val t1 = if (p.payload.size >= 8) longAt(p.payload, 0) else 0L
                    val resp = ByteArray(16)
                    putLong(resp, 0, t1)
                    putLong(resp, 8, System.nanoTime())
                    val pkt = Wire.packet(Wire.TYPE_CLOCK, 0, false, resp)
                    runCatching { sock.send(DatagramPacket(pkt, pkt.size, packet.address, packet.port)) }
                }
            }
        }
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

    private fun feedback(queue: Int, lost: Int) {
        val sock = socket ?: return
        val addr = peer ?: return
        val port = peerPort
        val now = System.currentTimeMillis()
        if (lost <= 0 && now - feedbackMs < 100L) return
        feedbackMs = now
        val payload = Wire.feedbackPayload(queue.coerceIn(0, 255), lost.coerceIn(0, 255))
        val pkt = Wire.packet(Wire.TYPE_FEEDBACK, 0, false, payload)
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, port)) }
    }

    private fun sendImu(reports: List<ImuReport>) {
        val sock = socket ?: return
        val addr = peer ?: return
        val port = peerPort
        for (r in reports) {
            if (r.type != com.hayeco.flipspaces.core.spatial.ImuReportType.IMU) continue
            val payload = Wire.imuPayload(
                r.timestampNs / 1_000_000L,
                r.gyro.x, r.gyro.y, r.gyro.z,
                r.accel.x, r.accel.y, r.accel.z,
            )
            val pkt = Wire.packet(Wire.TYPE_IMU, 0, false, payload)
            runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, port)) }
        }
    }

    fun close() {
        closed = true
        WirelessImu.forward = null
        runCatching { socket?.close() }
        runCatching { server?.close() }
        runCatching { decoder?.close() }
        socket = null
        server = null
        decoder = null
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
    }
}

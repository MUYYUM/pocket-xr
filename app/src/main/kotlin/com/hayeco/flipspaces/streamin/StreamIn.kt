package com.hayeco.flipspaces.streamin

import android.util.Log
import android.view.Surface
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.streamlink.LinkSession
import com.hayeco.flipspaces.streamlink.Wire
import com.hayeco.flipspaces.streamout.WirelessImu
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket

/**
 * 1.6.52: Edge S Pro 端的串流显示会话。监听 TCP/UDP，完成握手后接收编码帧并解码到 [output] surface，
 * 眼镜 IMU 经 [WirelessImu.forward] 转发给一加 11；解码队列深度/丢包反馈给发送端做码率自适应。
 */
class StreamIn(
    private val pairCode: String,
    private val output: Surface,
    private val width: Int = 3840,
    private val height: Int = 1080,
    private val fps: Int = 60,
) {
    private var server: ServerSocket? = null
    private var socket: DatagramSocket? = null
    private var decoder: DecoderIn? = null
    private var peer: InetAddress? = null
    @Volatile private var closed = false

    /** 按 frameId 重组中的分片。 */
    private var curFrameId = -1
    private var curFrags = 0
    private var curGot = 0
    private var curData = ByteArray(0)
    private var curKey = false
    private var curPts = 0L
    private var lostFragments = 0
    private var lastFrameId = -1
    private var feedbackMs = 0L
    private var lastSeq = -1

    interface Listener {
        fun onText(text: String)
        fun onError(text: String)
    }

    var listener: Listener? = null

    fun start() {
        Thread {
            runCatching {
                val ss = ServerSocket(Wire.PORT_CONTROL)
                server = ss
                listener?.onText("listening on ${Wire.PORT_CONTROL}...")
                val s = LinkSession("Edge S Pro (Pocket XR)", pairCode, width, height, fps)
                val err = s.accept(ss)
                if (err != null) throw RuntimeException("link: $err")

                val sock = DatagramSocket(Wire.PORT_STREAM).apply { soTimeout = 3000 }
                socket = sock
                listener?.onText("linked: ${s.peerName}; rtt ${s.rttNs / 1e6} ms")

                val dec = DecoderIn(width, height, output) { queue -> feedback(queue, 0) }
                decoder = dec

                // 眼镜 IMU 转发给一加 11（HeadTracker 每轮读到的报告）
                WirelessImu.forward = { reports -> sendImu(reports) }

                receiveLoop()
            }.onFailure { t ->
                listener?.onError("${t.javaClass.simpleName}: ${t.message}")
                close()
            }
        }.start()
    }

    private fun receiveLoop() {
        val sock = socket ?: return
        val buf = ByteArray(Wire.MAX_FRAGMENT + 64)
        val packet = DatagramPacket(buf, buf.size)
        while (!closed) {
            try {
                sock.receive(packet)
            } catch (e: Exception) {
                if (closed) break
                continue
            }
            val p = Wire.parse(buf, packet.length) ?: continue
            when (p.type) {
                Wire.TYPE_VIDEO -> {
                    if (peer == null) peer = packet.address
                    assemble(p)
                }
                Wire.TYPE_CLOCK -> {
                    // 时钟应答：回发 {t1} + 本机接收时刻（走 UDP）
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

    private fun assemble(p: Wire.Packet) {
        val payload = p.payload
        if (payload.size < Wire.VIDEO_TAIL) return
        val bb = java.nio.ByteBuffer.wrap(payload).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val id = bb.int
        val frag = bb.short.toInt() and 0xFFFF
        val frags = bb.short.toInt() and 0xFFFF
        val pts = bb.int.toLong()
        val data = payload.copyOfRange(Wire.VIDEO_TAIL, payload.size)

        if (id != curFrameId) {
            if (curGot > 0 && curGot < curFrags) lostFragments += curFrags - curGot
            curFrameId = id
            curFrags = frags
            curGot = 0
            curData = ByteArray(frags * Wire.MAX_FRAGMENT)
            curKey = p.keyframe
            curPts = pts
        }
        if (frag < frags) {
            System.arraycopy(data, 0, curData, frag * Wire.MAX_FRAGMENT, data.size)
            curGot++
        }
        if (curGot >= curFrags && curFrags > 0) {
            val frame = if (curGot == curFrags) curData.copyOf(curFrags * Wire.MAX_FRAGMENT) else curData
            // 关键帧后或完整帧送入解码
            decoder?.feed(frame, curPts, curKey)
            curFrameId = -1
            curGot = 0
        }
        // 丢包检测（帧号跳变）
        if (lastFrameId >= 0 && id > lastFrameId + 1) lostFragments += (id - lastFrameId - 1)
        lastFrameId = id
    }

    private fun feedback(queue: Int, lost: Int) {
        val sock = socket ?: return
        val addr = peer ?: return
        val now = System.currentTimeMillis()
        if (now - feedbackMs < 100) return
        feedbackMs = now
        val payload = Wire.feedbackPayload(queue.coerceIn(0, 255), (lostFragments + lost).coerceIn(0, 255))
        lostFragments = 0
        val pkt = Wire.packet(Wire.TYPE_FEEDBACK, 0, false, payload)
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, Wire.PORT_STREAM)) }
    }

    private fun sendImu(reports: List<ImuReport>) {
        val sock = socket ?: return
        val addr = peer ?: return
        for (r in reports) {
            if (r.type != com.hayeco.flipspaces.core.spatial.ImuReportType.IMU) continue
            val payload = Wire.imuPayload(
                r.timestampNs / 1_000_000L,
                r.gyro.x, r.gyro.y, r.gyro.z,
                r.accel.x, r.accel.y, r.accel.z,
            )
            val pkt = Wire.packet(Wire.TYPE_IMU, 0, false, payload)
            runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, Wire.PORT_STREAM)) }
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
    }
}

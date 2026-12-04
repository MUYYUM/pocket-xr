package com.hayeco.flipspaces.streamout

import android.app.Activity
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
import com.hayeco.flipspaces.platform.AppLauncher
import com.hayeco.flipspaces.streamlink.LinkSession
import com.hayeco.flipspaces.streamlink.Wire
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * 1.6.52: 一加 11 端的串流主机会话。创建一个 3840x1080 的虚拟显示（SBS，充当眼镜）让 Space 打开，
 * 虚拟显示的 surface 直接就是编码器的输入（零拷贝），编码帧经 UDP 分片发给 Edge S Pro；
 * 眼镜 IMU 由 [WirelessImu.source] 接进 HeadTracker。码率随对端反馈自适应，丢包请求关键帧。
 */
class StreamOut(
    private val activity: Activity,
    private val host: String,
    private val pairCode: String,
    private val width: Int = 3840,
    private val height: Int = 1080,
    private val fps: Int = 60,
) {
    private var display: VirtualDisplay? = null
    private var encoder: EncoderOut? = null
    private var socket: DatagramSocket? = null
    private var imuSource: ImuSocketSource? = null
    private var session: LinkSession? = null
    private var peer: InetAddress? = null
    @Volatile private var closed = false

    private var seq = 0
    private var frameId = 0
    private var bitrate = BITRATE_INIT
    private var lostSince = 0

    interface Listener {
        fun onText(text: String)
        fun onError(text: String)
    }

    var listener: Listener? = null

    fun start() {
        Thread {
            runCatching {
                val enc = EncoderOut(width, height, fps, bitrate) { buf, pts, key ->
                    sendFrame(buf, pts, key)
                }
                encoder = enc
                val manager = activity.getSystemService(DisplayManager::class.java)
                val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                val d = manager.createVirtualDisplay(
                    com.hayeco.flipspaces.core.spatial.PanelDisplays.RIG_NAME,
                    width, height, 320, enc.inputSurface, flags,
                )
                display = d
                val id = d.display.displayId
                listener?.onText("virtual glasses: display $id ${width}x$height")

                val s = LinkSession("OnePlus 11 (Pocket XR)", pairCode, width, height, fps)
                session = s
                val err = s.connect(host)
                if (err != null) throw RuntimeException("link: $err")
                peer = InetAddress.getByName(host)
                socket = DatagramSocket().apply { soTimeout = 3000 }

                // IMU 接收源接入 HeadTracker
                imuSource = ImuSocketSource(socket!!, host, Wire.PORT_STREAM).also {
                    it.setClockOffset(s.clockOffsetNs)
                }
                WirelessImu.source = imuSource
                listener?.onText("linked: ${s.peerName} (${s.peerWidth}x${s.peerHeight}@${s.peerFps}); rtt ${s.rttNs / 1e6} ms")

                val failure = AppLauncher.openSpace(activity, id)
                listener?.onText(if (failure == null) "Space opened on display $id" else "Space: ${failure.message}")

                receiveLoop(s)
            }.onFailure { t ->
                listener?.onError("${t.javaClass.simpleName}: ${t.message}")
                close()
            }
        }.start()
    }

    private fun receiveLoop(s: LinkSession) {
        val sock = socket ?: return
        val buf = ByteArray(4096)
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
                Wire.TYPE_FEEDBACK -> {
                    val payload = p.payload
                    if (payload.size >= 4) {
                        val queue = (payload[0].toInt() and 0xFF) or ((payload[1].toInt() and 0xFF) shl 8)
                        val lost = (payload[2].toInt() and 0xFF) or ((payload[3].toInt() and 0xFF) shl 8)
                        lostSince += lost
                        adaptBitrate(queue, lost)
                    }
                }
                Wire.TYPE_IDR -> encoder?.requestIdr()
            }
        }
    }

    private fun adaptBitrate(queue: Int, lost: Int) {
        val enc = encoder ?: return
        if (lost > 0) {
            enc.requestIdr()
        }
        if (queue >= 4) {
            bitrate = (bitrate * 0.85f).toInt().coerceAtLeast(BITRATE_MIN)
            enc.setBitrate(bitrate)
            listener?.onText("decode queue $queue; bitrate -> ${bitrate / 1_000_000} Mbps")
        } else if (queue <= 1 && lost == 0) {
            bitrate = (bitrate * 1.05f).toInt().coerceAtMost(BITRATE_MAX)
            enc.setBitrate(bitrate)
        }
    }

    private fun sendFrame(buf: java.nio.ByteBuffer, ptsMs: Long, keyframe: Boolean) {
        val sock = socket ?: return
        val addr = peer ?: return
        val data = ByteArray(buf.remaining())
        buf.get(data)
        val frags = (data.size + Wire.MAX_FRAGMENT - 1) / Wire.MAX_FRAGMENT
        val id = frameId++
        var offset = 0
        for (f in 0 until frags) {
            val n = minOf(Wire.MAX_FRAGMENT, data.size - offset)
            val payload = ByteArray(Wire.VIDEO_TAIL + n)
            val head = Wire.videoHeader(id, f, frags, ptsMs)
            System.arraycopy(head, 0, payload, 0, head.size)
            System.arraycopy(data, offset, payload, head.size, n)
            offset += n
            val pkt = Wire.packet(Wire.TYPE_VIDEO, seq++, keyframe, payload)
            runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, Wire.PORT_STREAM)) }
        }
    }

    fun close() {
        closed = true
        WirelessImu.source = null
        runCatching { socket?.close() }
        runCatching { encoder?.close() }
        runCatching { display?.release() }
        encoder = null
        display = null
        socket = null
    }

    companion object {
        private const val TAG = "StreamOut"
        private const val BITRATE_INIT = 50_000_000
        private const val BITRATE_MIN = 15_000_000
        private const val BITRATE_MAX = 80_000_000
    }
}

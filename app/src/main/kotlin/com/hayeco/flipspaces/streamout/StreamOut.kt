package com.hayeco.flipspaces.streamout

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaFormat
import android.media.projection.MediaProjection
import com.hayeco.flipspaces.platform.AppLauncher
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.spatial.SpaceActivity
import com.hayeco.flipspaces.streamlink.LinkSession
import com.hayeco.flipspaces.streamlink.Wire
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

/**
 * 1.6.52 / 1.6.66: 一加 11 端的串流主机会话。
 * - 自动或手动匹配眼镜端 3D SBS (3840×1080) / 2D 平屏 (1920×1080) 分辨率并创建虚拟显示；
 * - 零拷贝编码发送（HEVC/AVC + 可选 XOR FEC 抗丢包 + 大包微步控），大缓冲 UDP Socket；
 * - 接入无线眼镜 IMU 后立即 `HeadTracker.kick()` 秒级切换，并支持低延迟无线音频与断线自动重连。
 */
class StreamOut(
    context: Context,
    private val host: String,
    private val pairCode: String,
    private val width: Int = 3840,
    private val height: Int = 1080,
    private val fps: Int = 60,
    private val preferHevc: Boolean = true,
    private val resolutionMode: ResolutionMode = ResolutionMode.AUTO,
    private val enableFec: Boolean = true,
    private val mediaProjection: MediaProjection? = null,
    private val autoReconnect: Boolean = true,
) {
    enum class ResolutionMode(val key: String, val label: String) {
        AUTO("auto", "自动匹配眼镜"),
        SBS_3D("sbs", "3D SBS (3840×1080)"),
        FLAT_2D("2d", "2D 平屏 (1920×1080)");

        companion object {
            fun fromKey(key: String?): ResolutionMode =
                entries.firstOrNull { it.key == key } ?: AUTO
        }
    }

    data class Stats(
        val connected: Boolean,
        val peerName: String = "",
        val width: Int = 0,
        val height: Int = 0,
        val codec: String = "",
        val fps: Int = 0,
        val bitrateMbps: Float = 0f,
        val imuPackets: Long = 0L,
        val audioOn: Boolean = false,
        val fecOn: Boolean = false,
    )

    interface Listener {
        fun onText(text: String)
        fun onError(text: String)
        fun onStats(stats: Stats) {}
    }

    private val appContext = context.applicationContext
    @Volatile private var display: VirtualDisplay? = null
    @Volatile private var encoder: EncoderOut? = null
    @Volatile private var audioOut: AudioOut? = null
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var imuSource: ImuSocketSource? = null
    @Volatile private var session: LinkSession? = null
    @Volatile private var peer: InetAddress? = null
    @Volatile private var closed = false

    private val seq = AtomicInteger(0)
    private val frameId = AtomicInteger(0)
    private val encodedFrames = AtomicInteger(0)
    @Volatile private var bitrate = BITRATE_INIT
    private var lostSince = 0
    @Volatile private var lastBitrateDownMs = 0L
    @Volatile private var lastBitrateUpMs = 0L
    @Volatile private var lastLossMs = 0L
    private var lastReportedStatsMs = 0L

    var listener: Listener? = null

    fun start() {
        EncoderOut.debugFile = java.io.File(appContext.filesDir, "encoder_cfg.txt")
        Thread({
            var attempt = 0
            while (!closed) {
                attempt++
                val outcome = runCatching { runSession() }
                cleanupSessionResources()
                if (closed) break
                val err = outcome.exceptionOrNull()
                if (!autoReconnect) {
                    if (err != null) listener?.onError("${err.javaClass.simpleName}: ${err.message}")
                    break
                }
                val msg = err?.message ?: "connection ended"
                listener?.onText("等待重连 (#$attempt: $msg)...")
                listener?.onStats(Stats(connected = false, fecOn = enableFec))
                try {
                    Thread.sleep(RECONNECT_DELAY_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
            if (!closed) {
                close()
            }
        }, "stream-out-main").start()
    }

    private fun runSession() {
        val wantCodec = if (preferHevc) LinkSession.CODEC_HEVC else LinkSession.CODEC_AVC
        val wantAudio = mediaProjection != null
        val (reqW, reqH) = requestedSize()
        val s = LinkSession(
            name = "OnePlus 11 (Pocket XR)",
            pairCode = pairCode,
            width = reqW,
            height = reqH,
            fps = fps,
            preferredCodec = wantCodec,
            preferAudio = wantAudio,
        )
        session = s
        listener?.onText("connecting to $host (${wantCodec.uppercase()})...")
        val err = s.connect(host)
        if (err != null) throw RuntimeException("link: $err")
        if (closed) return

        val (outW, outH) = resolveTargetSize(s)
        val mime = LinkSession.mimeOf(s.negotiatedCodec)
        bitrate = if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) BITRATE_INIT_HEVC else BITRATE_INIT_AVC
        val enc = EncoderOut(outW, outH, fps, bitrate, mime) { buf, pts, key ->
            sendFrame(buf, pts, key)
        }
        encoder = enc

        val manager = appContext.getSystemService(DisplayManager::class.java)
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        val d = manager.createVirtualDisplay(
            com.hayeco.flipspaces.core.spatial.PanelDisplays.RIG_NAME,
            outW, outH, 320, enc.inputSurface, flags,
        )
        display = d
        val id = d.display.displayId
        SpaceActivity.streamVirtualDisplayId = id
        listener?.onText("virtual glasses: display $id ${outW}x$outH (${enc.activeMime})")

        peer = InetAddress.getByName(host)
        socket = DatagramSocket().apply {
            soTimeout = 1000
            sendBufferSize = UDP_BUF_BYTES
            receiveBufferSize = UDP_BUF_BYTES
        }

        imuSource = ImuSocketSource().also {
            it.setClockOffset(s.clockOffsetNs)
        }
        WirelessImu.source = imuSource
        HeadTracker.kick("wireless stream linked")

        var audioActive = false
        if (mediaProjection != null && s.negotiatedAudio) {
            val aOut = AudioOut(
                projection = mediaProjection,
                onAudio = { pcm, len, ptsMs -> sendAudio(pcm, len, ptsMs) },
                onError = { msg -> listener?.onText("音频跳过：$msg") },
            )
            if (aOut.start()) {
                audioOut = aOut
                audioActive = true
            }
        }

        listener?.onText(
            "linked: ${s.peerName} (${outW}x${outH}@${s.peerFps}, ${s.negotiatedCodec}, " +
                "FEC=${if (enableFec) "ON" else "OFF"}, Audio=${if (audioActive) "ON" else "OFF"}); " +
                "rtt ${"%.1f".format(s.rttNs / 1e6)} ms",
        )
        listener?.onStats(
            Stats(
                connected = true,
                peerName = s.peerName,
                width = outW,
                height = outH,
                codec = s.negotiatedCodec,
                fps = 0,
                bitrateMbps = bitrate / 1_000_000f,
                imuPackets = 0L,
                audioOn = audioActive,
                fecOn = enableFec,
            ),
        )

        val failure = AppLauncher.openSpace(appContext, id)
        if (failure == null) {
            listener?.onText("Space opened on display $id")
        } else {
            listener?.onText("Space via display id refused (${failure.message}); trying presentation path")
            val i = Intent(appContext, SpaceActivity::class.java).apply {
                putExtra("streamDisplayId", id)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            runCatching { appContext.startActivity(i) }
                .onSuccess { listener?.onText("Space starting with streamDisplayId=$id") }
                .onFailure { listener?.onError("Space start failed: ${it.message}") }
        }

        receiveLoop(s, outW, outH, audioActive)
    }

    private fun requestedSize(): Pair<Int, Int> = when (resolutionMode) {
        ResolutionMode.SBS_3D -> 3840 to 1080
        ResolutionMode.FLAT_2D -> 1920 to 1080
        ResolutionMode.AUTO -> width to height
    }

    private fun resolveTargetSize(s: LinkSession): Pair<Int, Int> = when (resolutionMode) {
        ResolutionMode.SBS_3D -> 3840 to 1080
        ResolutionMode.FLAT_2D -> 1920 to 1080
        ResolutionMode.AUTO -> {
            if ((s.peerWidth == 3840 || s.peerWidth == 1920) && s.peerHeight == 1080) {
                s.peerWidth to s.peerHeight
            } else {
                width to height
            }
        }
    }

    private fun receiveLoop(s: LinkSession, outW: Int, outH: Int, audioActive: Boolean) {
        val sock = socket ?: return
        val buf = ByteArray(4096)
        val packet = DatagramPacket(buf, buf.size)
        var lastPacketMs = System.currentTimeMillis()
        lastReportedStatsMs = System.currentTimeMillis()
        encodedFrames.set(0)

        while (!closed) {
            try {
                sock.receive(packet)
                lastPacketMs = System.currentTimeMillis()
            } catch (_: Exception) {
                if (closed) break
                val now = System.currentTimeMillis()
                maybeReportStats(s, outW, outH, audioActive, now)
                if (now - lastPacketMs > PEER_IDLE_TIMEOUT_MS) {
                    throw RuntimeException("peer idle timeout")
                }
                continue
            }

            val now = System.currentTimeMillis()
            val p = Wire.parse(buf, packet.length)
            if (p != null) {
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
                    Wire.TYPE_IMU -> imuSource?.feed(p.payload)
                }
            }
            maybeReportStats(s, outW, outH, audioActive, now)
        }
    }

    private fun maybeReportStats(s: LinkSession, outW: Int, outH: Int, audioActive: Boolean, now: Long) {
        val elapsed = now - lastReportedStatsMs
        if (elapsed < 1000L) return
        val frames = encodedFrames.getAndSet(0)
        val curFps = ((frames * 1000L) / elapsed).toInt()
        lastReportedStatsMs = now
        val imuCount = imuSource?.counts?.reports ?: 0L
        listener?.onStats(
            Stats(
                connected = true,
                peerName = s.peerName,
                width = outW,
                height = outH,
                codec = s.negotiatedCodec,
                fps = curFps,
                bitrateMbps = bitrate / 1_000_000f,
                imuPackets = imuCount,
                audioOn = audioActive,
                fecOn = enableFec,
            ),
        )
    }

    private fun adaptBitrate(queue: Int, lost: Int) {
        val enc = encoder ?: return
        val now = System.currentTimeMillis()
        if (lost > 0) {
            enc.requestIdr()
            lastLossMs = now
        }
        if (queue >= 4) {
            if (now - lastBitrateDownMs >= BITRATE_DOWN_COOLDOWN_MS) {
                bitrate = (bitrate * 0.85f).toInt().coerceAtLeast(BITRATE_MIN)
                enc.setBitrate(bitrate)
                lastBitrateDownMs = now
                listener?.onText("decode queue $queue; bitrate -> ${bitrate / 1_000_000} Mbps")
            }
        } else if (queue <= 1 && lost == 0) {
            if (now - lastBitrateDownMs >= BITRATE_UP_COOLDOWN_MS &&
                now - lastLossMs >= BITRATE_UP_COOLDOWN_MS &&
                now - lastBitrateUpMs >= BITRATE_UP_COOLDOWN_MS
            ) {
                bitrate = (bitrate * 1.05f).toInt().coerceAtMost(BITRATE_MAX)
                enc.setBitrate(bitrate)
                lastBitrateUpMs = now
            }
        }
    }

    private fun sendFrame(buf: ByteBuffer, ptsMs: Long, keyframe: Boolean) {
        val sock = socket ?: return
        val addr = peer ?: return
        if (closed) return
        val data = ByteArray(buf.remaining())
        buf.get(data)
        encodedFrames.incrementAndGet()

        val frags = (data.size + Wire.MAX_FRAGMENT - 1) / Wire.MAX_FRAGMENT
        if (frags <= 0) return
        val id = frameId.getAndIncrement()

        var groupStart = 0
        while (groupStart < frags && !closed) {
            val groupCount = minOf(Wire.FEC_GROUP, frags - groupStart)
            var maxLen = 0
            var lenXor = 0

            for (k in 0 until groupCount) {
                val f = groupStart + k
                val offset = f * Wire.MAX_FRAGMENT
                val n = minOf(Wire.MAX_FRAGMENT, data.size - offset)
                if (n > maxLen) maxLen = n
                lenXor = lenXor xor n

                val payload = ByteArray(Wire.VIDEO_TAIL + n)
                val head = Wire.videoHeader(id, f, frags, ptsMs)
                System.arraycopy(head, 0, payload, 0, head.size)
                System.arraycopy(data, offset, payload, head.size, n)
                val pkt = Wire.packet(Wire.TYPE_VIDEO, seq.getAndIncrement(), keyframe, payload)
                runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, Wire.PORT_STREAM)) }
            }

            if (enableFec && groupCount >= 2 && maxLen > 0) {
                val fecPayload = ByteArray(Wire.FEC_TAIL + maxLen)
                val fecHead = Wire.fecHeader(id, groupStart, groupCount, frags, ptsMs, lenXor)
                System.arraycopy(fecHead, 0, fecPayload, 0, fecHead.size)
                for (k in 0 until groupCount) {
                    val f = groupStart + k
                    val offset = f * Wire.MAX_FRAGMENT
                    val n = minOf(Wire.MAX_FRAGMENT, data.size - offset)
                    for (i in 0 until n) {
                        val pos = fecHead.size + i
                        fecPayload[pos] = ((fecPayload[pos].toInt() and 0xFF) xor (data[offset + i].toInt() and 0xFF)).toByte()
                    }
                }
                val fecPkt = Wire.packet(Wire.TYPE_VIDEO_FEC, seq.getAndIncrement(), keyframe, fecPayload)
                runCatching { sock.send(DatagramPacket(fecPkt, fecPkt.size, addr, Wire.PORT_STREAM)) }
            }

            groupStart += groupCount
            if (frags > 24 && groupStart < frags) {
                LockSupport.parkNanos(PACE_NANOS)
            }
        }
    }

    private fun sendAudio(pcm: ByteArray, length: Int, ptsMs: Long) {
        val sock = socket ?: return
        val addr = peer ?: return
        if (closed || length <= 0) return
        val payload = ByteArray(Wire.AUDIO_TAIL + length)
        val head = Wire.audioHeader(ptsMs)
        System.arraycopy(head, 0, payload, 0, head.size)
        System.arraycopy(pcm, 0, payload, head.size, length)
        val pkt = Wire.packet(Wire.TYPE_AUDIO, seq.getAndIncrement(), false, payload)
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, Wire.PORT_STREAM)) }
    }

    private fun cleanupSessionResources() {
        WirelessImu.source = null
        runCatching { audioOut?.close() }
        runCatching { encoder?.close() }
        runCatching { socket?.close() }
        runCatching { display?.release() }
        audioOut = null
        encoder = null
        display = null
        socket = null
        imuSource = null
        session = null
        SpaceActivity.streamVirtualDisplayId = -1
    }

    fun close() {
        if (closed) return
        closed = true
        cleanupSessionResources()
        runCatching { mediaProjection?.stop() }
    }

    companion object {
        private const val TAG = "StreamOut"
        private const val BITRATE_INIT_HEVC = 30_000_000
        private const val BITRATE_INIT_AVC = 45_000_000
        private const val BITRATE_INIT = BITRATE_INIT_HEVC
        private const val BITRATE_MIN = 10_000_000
        private const val BITRATE_MAX = 80_000_000
        private const val UDP_BUF_BYTES = 2 * 1024 * 1024
        private const val PACE_NANOS = 120_000L
        private const val BITRATE_DOWN_COOLDOWN_MS = 600L
        private const val BITRATE_UP_COOLDOWN_MS = 2_000L
        private const val PEER_IDLE_TIMEOUT_MS = 8_000L
        private const val RECONNECT_DELAY_MS = 2_500L
    }
}

package com.hayeco.flipspaces.streamout

import android.content.Context
import android.content.Intent
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import com.hayeco.flipspaces.core.pointer.Phase
import com.hayeco.flipspaces.core.pointer.Point
import com.hayeco.flipspaces.core.pointer.PointerSignal
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.spatial.SpaceActivity
import com.hayeco.flipspaces.spatial.SpaceCommand
import com.hayeco.flipspaces.spatial.SpaceSession
import com.hayeco.flipspaces.streamlink.AdaptiveRsController
import com.hayeco.flipspaces.streamlink.LinkSession
import com.hayeco.flipspaces.streamlink.StreamOpus
import com.hayeco.flipspaces.streamlink.StreamPowerPolicy
import com.hayeco.flipspaces.streamlink.StreamRs
import com.hayeco.flipspaces.streamlink.Wire
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

/**
 * 1.6.52 / 1.7.0: 一加 11 端的串流主机会话（终极低延迟直出架构）。
 * - 使用 [StreamSpaceEngine] 无头 EGL3 线程直接渲染进 [EncoderOut.inputSurface]，跳过 `VirtualDisplay` 与 SurfaceFlinger，
 *   真正解锁 60 / 90 / 120 fps；
 * - 异步 `MediaCodec.Callback` 零轮询编码 + 零拷贝发送缓冲复用 + 交错步长抗突发 FEC（`stride=4`）；
 * - 优先协商 Opus 96kbps + In-Band FEC 音频，并支持直收 **VITURE Pro Gen1** 四元数姿态（`TYPE_POSE`）。
 */
class StreamOut(
    context: Context,
    private val host: String,
    private val pairCode: String,
    private val width: Int = 3840,
    private val height: Int = 1080,
    private val fps: Int = 60,
    private val preferHevc: Boolean = true,
    resolutionMode: ResolutionMode = ResolutionMode.AUTO,
    private val qualityPreset: QualityPreset = QualityPreset.BALANCED,
    private val enableFec: Boolean = true,
    private val prefer10Bit: Boolean = false,
    private val mediaProjection: MediaProjection? = null,
    private val autoReconnect: Boolean = true,
    initialHeadTracking: Boolean = true,
    initialAudioAntiLeak: Boolean = true,
    initialEcoMode: Boolean = false,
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

    enum class QualityPreset(
        val key: String,
        val label: String,
        val initHevcBps: Int,
        val initAvcBps: Int,
        val minBps: Int,
        val maxBps: Int,
    ) {
        SMOOTH("smooth", "弱网流畅 (15M)", 15_000_000, 22_000_000, 6_000_000, 30_000_000),
        BALANCED("balanced", "标准均衡 (30M)", 30_000_000, 45_000_000, 10_000_000, 60_000_000),
        CRISP("crisp", "极清文字 (60M)", 55_000_000, 75_000_000, 15_000_000, 90_000_000);

        companion object {
            fun fromKey(key: String?): QualityPreset =
                entries.firstOrNull { it.key == key } ?: BALANCED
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
        val imuHz: Int = 0,
        val rttMs: Float = 0f,
        val rttMinMs: Float = 0f,
        val rttMaxMs: Float = 0f,
        val lostPackets: Int = 0,
        val peerBatteryPct: Int = -1,
        val targetFps: Int = 60,
        val audioOn: Boolean = false,
        val audioCodec: String = "pcm",
        val fecOn: Boolean = false,
        val fecMode: String = LinkSession.FEC_XOR,
        val fecStride: Int = Wire.FEC_INTERLEAVE_STRIDE,
        val renderPath: String = "EGL直出",
        val poseDirect: Boolean = false,
        val wirelessPredictMs: Float = 0f,
        val rsParity: Int = 1,
        val nackRetransmitted: Int = 0,
        val bitDepth: Int = 8,
        val audioSilentWarning: Boolean = false,
        val standby: Boolean = false,
    )

    interface Listener {
        fun onText(text: String)
        fun onError(text: String)
        fun onStats(stats: Stats) {}
    }

    private val appContext = context.applicationContext
    @Volatile private var activeResolutionMode: ResolutionMode = resolutionMode
    @Volatile private var headTrackingEnabled: Boolean = initialHeadTracking
    @Volatile private var audioAntiLeakEnabled: Boolean = initialAudioAntiLeak
    @Volatile private var spaceEngine: StreamSpaceEngine? = null
    @Volatile private var encoder: EncoderOut? = null
    @Volatile private var audioOut: AudioOut? = null
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var imuSource: ImuSocketSource? = null
    @Volatile private var session: LinkSession? = null
    @Volatile private var peer: InetAddress? = null
    @Volatile private var closed = false

    private val seq = AtomicInteger(0)
    private val audioSeq = AtomicInteger(0)
    private val frameId = AtomicInteger(0)
    private val encodedFrames = AtomicInteger(0)
    private val bitrateLock = Any()
    @Volatile private var bitrate = qualityPreset.initHevcBps
    @Volatile private var lostSince = 0
    @Volatile private var lastBitrateDownMs = 0L
    @Volatile private var lastBitrateUpMs = 0L
    @Volatile private var lastLossMs = 0L
    @Volatile private var fastReconnect = false
    @Volatile private var liveRttMs = 0f
    @Volatile private var minRttMs = Float.MAX_VALUE
    @Volatile private var maxRttMs = 0f
    @Volatile private var peerBatteryPct = -1
    @Volatile private var negotiatedAudioCodec = LinkSession.CODEC_AUDIO_PCM
    @Volatile private var activeFecMode = LinkSession.FEC_XOR
    @Volatile private var negotiatedBitDepth = 8
    @Volatile private var currentRsParity = 1
    @Volatile private var nackRetransmittedTotal = 0
    @Volatile private var audioSilentWarning = false
    @Volatile private var standbyPaused = false
    @Volatile private var ecoMode = initialEcoMode
    @Volatile private var currentPredictMs = 18f
    @Volatile private var activeMaxBitrateBps = qualityPreset.maxBps
    private val adaptiveRs = AdaptiveRsController(minLevel = 0)
    private val nackCacheLock = Any()
    private class FrameHistorySlot {
        var id: Int = -1
        var frags: Int = 0
        var totalLen: Int = 0
        var ptsMs: Long = 0L
        var keyframe: Boolean = false
        var data: ByteArray = ByteArray(0)
    }
    private val historySlots = Array(4) { FrameHistorySlot() }
    private var historyNext = 0
    private var lastReportedStatsMs = 0L
    private var prevImuCount = 0L

    // 零拷贝复用发送缓冲区（video 由 stream-encoder 回调独占，NACK 由 receiveLoop 独占，互不干扰）
    private var txFrameBuf = ByteArray(128 * 1024)
    private val txVideoPkt = ByteArray(Wire.HEADER + Wire.VIDEO_TAIL + Wire.MAX_FRAGMENT)
    private val txVideoDg = DatagramPacket(txVideoPkt, txVideoPkt.size)
    private val txNackPkt = ByteArray(Wire.HEADER + Wire.VIDEO_TAIL + Wire.MAX_FRAGMENT)
    private val txNackDg = DatagramPacket(txNackPkt, txNackPkt.size)
    private val txFecPkt = ByteArray(Wire.HEADER + Wire.FEC_TAIL + Wire.MAX_FRAGMENT)
    private val txFecDg = DatagramPacket(txFecPkt, txFecPkt.size)
    private val txRsFlat = ByteArray((Wire.RS_DATA_MAX + Wire.RS_PARITY_MAX) * Wire.RS_SHARD_SIZE)
    private val txRsPkt = ByteArray(Wire.HEADER + Wire.RS_TAIL + Wire.RS_SHARD_SIZE)
    private val txRsDg = DatagramPacket(txRsPkt, txRsPkt.size)
    private val txAudioPkt = ByteArray(Wire.HEADER + Wire.AUDIO_TAIL + Wire.AUDIO_OPUS_PCM_BYTES)
    private val txAudioDg = DatagramPacket(txAudioPkt, txAudioPkt.size)

    var listener: Listener? = null

    fun setResolutionModeLive(mode: ResolutionMode) {
        if (activeResolutionMode == mode) return
        activeResolutionMode = mode
        fastReconnect = true
        listener?.onText("输出模式切换为 ${mode.label}，正在快速重协商…")
        runCatching { socket?.close() }
    }

    fun setHeadTrackingEnabled(enabled: Boolean) {
        if (headTrackingEnabled == enabled) return
        headTrackingEnabled = enabled
        if (!enabled) {
            SpaceSession.send(SpaceCommand.Recentre)
            listener?.onText("已关闭头部追踪（0DoF 随头跟随）")
        } else {
            listener?.onText("已开启头部追踪（3DoF 空间悬停）")
        }
    }

    fun triggerRecenter() {
        SpaceSession.send(SpaceCommand.Recentre)
        listener?.onText("已回正视角")
    }

    fun triggerRefreshIdr() {
        encoder?.requestIdr()
        listener?.onText("已主动刷新关键帧")
    }

    fun setAudioAntiLeak(enabled: Boolean) {
        if (audioAntiLeakEnabled == enabled) return
        audioAntiLeakEnabled = enabled
        audioOut?.antiLeakGainEnabled = enabled
        listener?.onText("防漏音低外放增益已${if (enabled) "开启" else "关闭"}")
    }

    fun setEcoPowerModeLive(enabled: Boolean) {
        ecoMode = enabled
        spaceEngine?.setEcoPowerMode(enabled)
        synchronized(bitrateLock) {
            activeMaxBitrateBps = StreamPowerPolicy.effectiveBitrateBps(qualityPreset.maxBps, enabled)
            val clamped = StreamPowerPolicy.effectiveBitrateBps(bitrate, enabled)
            if (clamped != bitrate) {
                bitrate = clamped
                encoder?.setBitrate(clamped)
            }
        }
        listener?.onText("续航省电模式(Eco) 已${if (enabled) "开启：VBR 码率上限 14M / AI 3D 降载 / 静止 12fps" else "关闭：恢复标准策略"}")
    }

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
                    Thread.sleep(if (fastReconnect) FAST_RECONNECT_DELAY_MS else RECONNECT_DELAY_MS)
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
        fastReconnect = false
        liveRttMs = 0f
        minRttMs = Float.MAX_VALUE
        maxRttMs = 0f
        prevImuCount = 0L
        nackRetransmittedTotal = 0
        currentRsParity = 1
        audioSilentWarning = false
        standbyPaused = false
        adaptiveRs.reset()
        synchronized(nackCacheLock) {
            for (slot in historySlots) slot.id = -1
        }
        val wantAudio = mediaProjection != null
        val wantAudioCodec = if (wantAudio && StreamOpus.available) LinkSession.CODEC_AUDIO_OPUS else LinkSession.CODEC_AUDIO_PCM
        val wantFecMode = if (enableFec && StreamRs.available) LinkSession.FEC_RS else LinkSession.FEC_XOR
        val (reqW, reqH) = requestedSize()
        val probeW = if (reqW > 0) reqW else width
        val probeH = if (reqH > 0) reqH else height
        val wantCodec = if (preferHevc && EncoderOut.supportsMime(MediaFormat.MIMETYPE_VIDEO_HEVC, probeW, probeH)) {
            LinkSession.CODEC_HEVC
        } else {
            if (preferHevc) listener?.onText("硬件不支持 ${probeW}x${probeH} HEVC，握手提前回退 AVC")
            LinkSession.CODEC_AVC
        }
        val want10Bit = !ecoMode && prefer10Bit && wantCodec == LinkSession.CODEC_HEVC && EncoderOut.supportsHevc10Bit(probeW, probeH)
        val s = LinkSession(
            name = defaultHostName(),
            pairCode = pairCode,
            width = reqW,
            height = reqH,
            fps = fps,
            preferredCodec = wantCodec,
            preferAudio = wantAudio,
            preferredAudioCodec = wantAudioCodec,
            preferredFecMode = wantFecMode,
            prefer10Bit = want10Bit,
        )
        session = s
        listener?.onText("connecting to $host (${wantCodec.uppercase()})...")
        val err = s.connect(host)
        if (err != null) throw RuntimeException("link: $err")
        if (closed) return

        activeFecMode = if (enableFec && s.negotiatedFecMode == LinkSession.FEC_RS && StreamRs.available) {
            LinkSession.FEC_RS
        } else {
            LinkSession.FEC_XOR
        }
        val initRttMs = (s.rttNs / 1e6f).coerceIn(0f, 100f)
        currentPredictMs = (initRttMs * 0.5f + 14f).coerceIn(8f, 45f)

        val (outW, outH) = resolveTargetSize(s)
        val outFps = s.peerFps.coerceIn(30, 120)
        val mime = LinkSession.mimeOf(s.negotiatedCodec)
        synchronized(bitrateLock) {
            val baseBps = if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) qualityPreset.initHevcBps else qualityPreset.initAvcBps
            val rawMax = if (outW <= 1920) {
                (qualityPreset.maxBps * 0.55f).toInt().coerceAtLeast(qualityPreset.minBps)
            } else {
                qualityPreset.maxBps
            }
            val rawInit = if (outW <= 1920) {
                (baseBps * 0.55f).toInt().coerceAtLeast(qualityPreset.minBps)
            } else {
                baseBps
            }
            activeMaxBitrateBps = StreamPowerPolicy.effectiveBitrateBps(rawMax, ecoMode)
            bitrate = StreamPowerPolicy.effectiveBitrateBps(rawInit, ecoMode)
        }
        val enc = EncoderOut(outW, outH, outFps, bitrate, mime, prefer10Bit = s.negotiatedBitDepth == 10) { buf, offset, size, csd, pts, key ->
            sendFrame(buf, offset, size, csd, pts, key)
        }
        encoder = enc
        negotiatedBitDepth = if (enc.active10Bit) 10 else 8

        peer = InetAddress.getByName(host)
        socket = DatagramSocket().apply {
            soTimeout = 1000
            sendBufferSize = UDP_BUF_BYTES
            receiveBufferSize = UDP_BUF_BYTES
        }

        val engine = StreamSpaceEngine(
            appContext = appContext,
            outputSurface = enc.inputSurface,
            width = outW,
            height = outH,
            targetFps = outFps,
            initialEcoMode = ecoMode,
        ) { msg -> listener?.onText(msg) }
        engine.onResumeRequestIdr = { encoder?.requestIdr() }
        engine.setWirelessExtraDelayMs(currentPredictMs)
        if (!engine.start()) {
            engine.close()
            throw RuntimeException("EGL direct space engine start failed")
        }
        spaceEngine = engine

        imuSource = ImuSocketSource().also {
            it.setClockOffset(s.clockOffsetNs)
        }
        WirelessImu.source = imuSource
        HeadTracker.kick("wireless stream linked")

        var audioActive = false
        negotiatedAudioCodec = s.negotiatedAudioCodec
        if (mediaProjection != null && s.negotiatedAudio) {
            val useOpus = s.negotiatedAudioCodec == LinkSession.CODEC_AUDIO_OPUS
            val existingAudio = audioOut
            if (existingAudio != null && existingAudio.activeOpus == useOpus) {
                existingAudio.antiLeakGainEnabled = audioAntiLeakEnabled
                existingAudio.sendingEnabled = true
                audioActive = true
                negotiatedAudioCodec = if (existingAudio.activeOpus) LinkSession.CODEC_AUDIO_OPUS else LinkSession.CODEC_AUDIO_PCM
            } else {
                if (existingAudio != null) {
                    runCatching { existingAudio.close() }
                    audioOut = null
                }
                val aOut = AudioOut(
                    projection = mediaProjection,
                    useOpus = useOpus,
                    initialAntiLeakGain = audioAntiLeakEnabled,
                    onAudio = { data, len, ptsMs, audioMode -> sendAudio(data, len, ptsMs, audioMode) },
                    onError = { msg -> listener?.onText("音频跳过：$msg") },
                    onSilenceChanged = { silent ->
                        audioSilentWarning = silent
                        if (silent) {
                            listener?.onText("提示：持续 5 秒检测到内录无声，请检查主机媒体音量勿设为 0")
                        }
                    },
                )
                if (aOut.start()) {
                    audioOut = aOut
                    audioActive = true
                    negotiatedAudioCodec = if (aOut.activeOpus) LinkSession.CODEC_AUDIO_OPUS else LinkSession.CODEC_AUDIO_PCM
                }
            }
        } else {
            audioOut?.sendingEnabled = false
        }

        val fecTag = if (!enableFec) "OFF" else if (activeFecMode == LinkSession.FEC_RS) "自适应RS(16+${adaptiveRs.currentLevel()})+NACK" else "交错XOR×4+NACK"
        val audioTag = if (!audioActive) "OFF" else if (negotiatedAudioCodec == LinkSession.CODEC_AUDIO_OPUS) "OPUS RED" else "PCM"
        listener?.onText(
            "linked: ${s.peerName} (${outW}x${outH}@$outFps, ${s.negotiatedCodec} ${negotiatedBitDepth}bit, EGL直出, " +
                "FEC=$fecTag, Audio=$audioTag, 预测+${"%.0f".format(currentPredictMs)}ms); " +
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
                targetFps = outFps,
                audioOn = audioActive,
                audioCodec = negotiatedAudioCodec,
                fecOn = enableFec,
                fecMode = activeFecMode,
                fecStride = Wire.FEC_INTERLEAVE_STRIDE,
                renderPath = "EGL直出",
                poseDirect = false,
                wirelessPredictMs = currentPredictMs,
                rsParity = adaptiveRs.currentLevel(),
                nackRetransmitted = nackRetransmittedTotal,
                bitDepth = negotiatedBitDepth,
                audioSilentWarning = audioSilentWarning,
            ),
        )

        receiveLoop(s, outW, outH, outFps, audioActive)
    }

    private fun requestedSize(): Pair<Int, Int> = when (activeResolutionMode) {
        ResolutionMode.SBS_3D -> 3840 to 1080
        ResolutionMode.FLAT_2D -> 1920 to 1080
        ResolutionMode.AUTO -> 0 to 0
    }

    private fun resolveTargetSize(s: LinkSession): Pair<Int, Int> = when (activeResolutionMode) {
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

    private fun receiveLoop(s: LinkSession, outW: Int, outH: Int, outFps: Int, audioActive: Boolean) {
        val sock = socket ?: return
        val buf = ByteArray(4096)
        val packet = DatagramPacket(buf, buf.size)
        var lastPacketMs = System.currentTimeMillis()
        var lastClockPingMs = 0L
        lastReportedStatsMs = System.currentTimeMillis()
        encodedFrames.set(0)
        lostSince = 0

        while (!closed) {
            val nowPre = System.currentTimeMillis()
            if (nowPre - lastClockPingMs >= CLOCK_PING_MS) {
                lastClockPingMs = nowPre
                sendClockPing(sock)
            }
            try {
                sock.receive(packet)
                lastPacketMs = System.currentTimeMillis()
            } catch (_: Exception) {
                if (closed) break
                val now = System.currentTimeMillis()
                maybeReportStats(s, outW, outH, outFps, audioActive, now)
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
                            val bat = Wire.parseFeedbackBattery(payload)
                            if (bat >= 0) peerBatteryPct = bat
                            lostSince += lost
                            adaptBitrate(queue, lost)
                        }
                    }
                    Wire.TYPE_IDR -> encoder?.requestIdr()
                    Wire.TYPE_IMU -> if (headTrackingEnabled) imuSource?.feed(p.payload)
                    Wire.TYPE_POSE -> if (headTrackingEnabled) imuSource?.feedPose(p.payload)
                    Wire.TYPE_CLOCK -> {
                        if (p.payload.size >= 8) {
                            val t1 = ByteBuffer.wrap(p.payload, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
                            if (t1 > 0L) {
                                val sample = ((System.nanoTime() - t1) / 1e6f).coerceIn(0f, 999f)
                                liveRttMs = sample
                                if (sample < minRttMs) minRttMs = sample
                                if (sample > maxRttMs) maxRttMs = sample
                                adaptiveRs.onRtt(sample, now)
                                val targetPredict = (sample * 0.5f + 14f).coerceIn(8f, 45f)
                                currentPredictMs = currentPredictMs * 0.7f + targetPredict * 0.3f
                                spaceEngine?.setWirelessExtraDelayMs(currentPredictMs)
                            }
                        }
                    }
                    Wire.TYPE_NACK -> {
                        val req = Wire.parseNack(p.payload)
                        if (req != null) {
                            handleNackRequest(sock, req, now)
                        }
                    }
                    Wire.TYPE_CTRL -> {
                        when (Wire.parseCtrl(p.payload)) {
                            Wire.CTRL_RECENTER -> {
                                SpaceSession.send(SpaceCommand.Recentre)
                                listener?.onText("眼镜端请求回正视角")
                            }
                            Wire.CTRL_RENEGOTIATE -> {
                                fastReconnect = true
                                listener?.onText("显示端切换分辨率，正在快速重协商…")
                                return
                            }
                            Wire.CTRL_STANDBY -> {
                                if (!standbyPaused) {
                                    standbyPaused = true
                                    spaceEngine?.setStandbyPaused(true)
                                    audioOut?.sendingEnabled = false
                                    listener?.onText("显示端已切至其他主机，本机进入真待机休眠（0 GL/AI/编码 · 心跳保持）")
                                }
                            }
                            Wire.CTRL_ACTIVE -> {
                                audioOut?.sendingEnabled = audioActive
                                spaceEngine?.setStandbyPaused(false)
                                encoder?.requestIdr()
                                if (standbyPaused) {
                                    standbyPaused = false
                                    listener?.onText("显示端已切回本机，已恢复推流")
                                }
                            }
                        }
                    }
                    Wire.TYPE_POINTER -> {
                        val ev = Wire.parsePointer(p.payload)
                        if (ev != null) {
                            val eyeW = if (outW >= 3000) outW / 2f else outW.toFloat()
                            val eyeH = outH.toFloat()
                            when (ev.action) {
                                Wire.PTR_MOVE_ABS -> {
                                    val px = ev.x.coerceIn(0f, 1f) * eyeW
                                    val py = ev.y.coerceIn(0f, 1f) * eyeH
                                    SpaceSession.submit(PointerSignal.MoveTo(px, py))
                                }
                                Wire.PTR_MOVE_REL -> {
                                    SpaceSession.submit(PointerSignal.MoveBy(ev.x, ev.y))
                                }
                                Wire.PTR_DOWN -> {
                                    val pt = Point(ev.x.coerceIn(0f, 1f) * eyeW, ev.y.coerceIn(0f, 1f) * eyeH)
                                    SpaceSession.submit(PointerSignal.MoveTo(pt.x, pt.y))
                                    SpaceSession.submit(PointerSignal.Down(at = pt, pad = true))
                                }
                                Wire.PTR_UP -> {
                                    val pt = Point(ev.x.coerceIn(0f, 1f) * eyeW, ev.y.coerceIn(0f, 1f) * eyeH)
                                    SpaceSession.submit(PointerSignal.Up(at = pt))
                                }
                                Wire.PTR_RIGHT_CLICK -> {
                                    SpaceSession.submit(PointerSignal.SecondaryTap)
                                }
                                Wire.PTR_SCROLL -> {
                                    SpaceSession.submit(PointerSignal.Scroll(0f, 0f, Phase.BEGIN))
                                    SpaceSession.submit(PointerSignal.Scroll(ev.x, ev.y, Phase.UPDATE))
                                    SpaceSession.submit(PointerSignal.Scroll(ev.x, ev.y, Phase.END))
                                }
                                Wire.PTR_BACK -> {
                                    SpaceSession.submit(PointerSignal.Back)
                                }
                                Wire.PTR_DOCK -> {
                                    SpaceSession.submit(PointerSignal.ShowDock)
                                }
                                Wire.PTR_HOME -> {
                                    SpaceSession.send(SpaceCommand.Recentre)
                                }
                                Wire.PTR_DESKTOP_MODE -> {
                                    runCatching {
                                        appContext.startActivity(
                                            Intent(appContext, com.hayeco.flipspaces.DesktopModeActivity::class.java)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                                        )
                                    }
                                    listener?.onText("显示端请求打开桌面模式 (DeX)")
                                }
                            }
                        }
                    }
                }
            }
            maybeReportStats(s, outW, outH, outFps, audioActive, now)
        }
    }

    private fun sendClockPing(sock: DatagramSocket) {
        val addr = peer ?: return
        val req = ByteArray(8)
        ByteBuffer.wrap(req).order(ByteOrder.LITTLE_ENDIAN).putLong(System.nanoTime())
        val pkt = Wire.packet(Wire.TYPE_CLOCK, 0, false, req)
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, Wire.PORT_STREAM)) }
    }

    private fun maybeReportStats(s: LinkSession, outW: Int, outH: Int, outFps: Int, audioActive: Boolean, now: Long) {
        val elapsed = now - lastReportedStatsMs
        if (elapsed < 1000L) return
        val frames = encodedFrames.getAndSet(0)
        val curFps = ((frames * 1000L) / elapsed).toInt()
        lastReportedStatsMs = now
        val src = imuSource
        val imuCount = src?.counts?.reports ?: 0L
        val imuDelta = (imuCount - prevImuCount).coerceAtLeast(0L)
        prevImuCount = imuCount
        val imuHz = ((imuDelta * 1000L) / elapsed).toInt()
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
                imuHz = imuHz,
                rttMs = liveRttMs,
                rttMinMs = if (minRttMs < Float.MAX_VALUE) minRttMs else 0f,
                rttMaxMs = maxRttMs,
                lostPackets = lostSince,
                peerBatteryPct = peerBatteryPct,
                targetFps = outFps,
                audioOn = audioActive,
                audioCodec = negotiatedAudioCodec,
                fecOn = enableFec,
                fecMode = activeFecMode,
                fecStride = Wire.FEC_INTERLEAVE_STRIDE,
                renderPath = "EGL直出",
                poseDirect = src?.usingDirectPose == true,
                wirelessPredictMs = currentPredictMs,
                rsParity = currentRsParity,
                nackRetransmitted = nackRetransmittedTotal,
                bitDepth = negotiatedBitDepth,
                audioSilentWarning = audioSilentWarning,
                standby = standbyPaused,
            ),
        )
    }

    private fun handleNackRequest(sock: DatagramSocket, req: Wire.NackRequest, nowMs: Long) {
        val addr = peer ?: return
        adaptiveRs.onLoss(req.frags.size, nowMs)
        for (frag in req.frags) {
            if (closed || frag < 0) continue
            var sendLen = 0
            synchronized(nackCacheLock) {
                val slot = historySlots.firstOrNull { it.id == req.frameId } ?: return
                if (frag >= slot.frags) continue
                val fragOffset = frag * Wire.MAX_FRAGMENT
                if (fragOffset >= slot.totalLen) continue
                val n = minOf(Wire.MAX_FRAGMENT, slot.totalLen - fragOffset)
                val payloadLen = Wire.VIDEO_TAIL + n
                Wire.writePacketHeader(txNackPkt, Wire.TYPE_VIDEO, seq.getAndIncrement(), slot.keyframe, payloadLen)
                Wire.writeVideoHeader(txNackPkt, Wire.HEADER, slot.id, frag, slot.frags, slot.ptsMs)
                System.arraycopy(slot.data, fragOffset, txNackPkt, Wire.HEADER + Wire.VIDEO_TAIL, n)
                sendLen = Wire.HEADER + payloadLen
            }
            if (sendLen > 0) {
                txNackDg.setData(txNackPkt, 0, sendLen)
                txNackDg.address = addr
                txNackDg.port = Wire.PORT_STREAM
                runCatching { sock.send(txNackDg) }
                nackRetransmittedTotal++
            }
        }
    }

    private fun adaptBitrate(queue: Int, lost: Int) {
        val enc = encoder ?: return
        val now = System.currentTimeMillis()
        synchronized(bitrateLock) {
            if (lost > 0) {
                adaptiveRs.onLoss(lost, now)
                enc.requestIdr()
                lastLossMs = now
            }
            if (queue >= 3) {
                if (now - lastBitrateDownMs >= BITRATE_DOWN_COOLDOWN_MS) {
                    val next = (bitrate * 0.85f).toInt().coerceAtLeast(qualityPreset.minBps)
                    lastBitrateDownMs = now
                    if (next < bitrate) {
                        bitrate = next
                        enc.setBitrate(bitrate)
                        listener?.onText("decode queue $queue; bitrate -> ${bitrate / 1_000_000} Mbps")
                    }
                }
            } else if (queue <= 1 && lost == 0) {
                if (now - lastBitrateDownMs >= BITRATE_UP_COOLDOWN_MS &&
                    now - lastLossMs >= BITRATE_UP_COOLDOWN_MS &&
                    now - lastBitrateUpMs >= BITRATE_UP_COOLDOWN_MS
                ) {
                    val next = (bitrate * 1.05f).toInt().coerceAtMost(activeMaxBitrateBps)
                    lastBitrateUpMs = now
                    if (next > bitrate) {
                        bitrate = next
                        enc.setBitrate(bitrate)
                    }
                }
            }
        }
    }

    private fun sendFrame(
        buf: ByteBuffer,
        offset: Int,
        size: Int,
        csdPrefix: ByteArray?,
        ptsMs: Long,
        keyframe: Boolean,
    ) {
        val sock = socket ?: return
        val addr = peer ?: return
        if (closed || size <= 0 || standbyPaused) return

        val csdLen = csdPrefix?.size ?: 0
        val totalLen = csdLen + size
        if (totalLen > Wire.MAX_FRAME) {
            listener?.onText("帧过大(${totalLen / 1024}KB > ${Wire.MAX_FRAME / 1024}KB)，已丢弃并下调码率")
            adaptBitrate(4, 1)
            return
        }
        if (txFrameBuf.size < totalLen) {
            txFrameBuf = ByteArray(maxOf(totalLen, txFrameBuf.size * 2))
        }
        val frame = txFrameBuf
        if (csdPrefix != null && csdLen > 0) {
            System.arraycopy(csdPrefix, 0, frame, 0, csdLen)
        }
        val dup = buf.duplicate()
        dup.position(offset)
        dup.limit(offset + size)
        dup.get(frame, csdLen, size)

        encodedFrames.incrementAndGet()

        val frags = (totalLen + Wire.MAX_FRAGMENT - 1) / Wire.MAX_FRAGMENT
        if (frags <= 0) return
        val id = frameId.getAndIncrement()

        synchronized(nackCacheLock) {
            val slot = historySlots[historyNext]
            historyNext = (historyNext + 1) % historySlots.size
            if (slot.data.size < totalLen) slot.data = ByteArray(maxOf(totalLen, 64 * 1024))
            System.arraycopy(frame, 0, slot.data, 0, totalLen)
            slot.id = id
            slot.frags = frags
            slot.totalLen = totalLen
            slot.ptsMs = ptsMs
            slot.keyframe = keyframe
        }

        if (enableFec && activeFecMode == LinkSession.FEC_RS && frags >= 2 && StreamRs.available) {
            sendFrameRs(sock, addr, frame, totalLen, id, frags, ptsMs, keyframe)
            return
        }

        val stride = when {
            frags >= 16 -> Wire.FEC_INTERLEAVE_STRIDE
            frags >= 6 -> 2
            else -> 1
        }
        val superBlockSize = Wire.FEC_GROUP * stride
        var superBase = 0
        var paceCounter = 0

        while (superBase < frags && !closed) {
            val rem = frags - superBase
            val superCount = minOf(superBlockSize, rem)

            // 1. 按序发出本超级块内的所有视频分片（原位零拷贝写入 txVideoPkt）
            for (i in 0 until superCount) {
                if (closed) break
                val f = superBase + i
                val fragOffset = f * Wire.MAX_FRAGMENT
                val n = minOf(Wire.MAX_FRAGMENT, totalLen - fragOffset)
                val payloadLen = Wire.VIDEO_TAIL + n
                Wire.writePacketHeader(txVideoPkt, Wire.TYPE_VIDEO, seq.getAndIncrement(), keyframe, payloadLen)
                Wire.writeVideoHeader(txVideoPkt, Wire.HEADER, id, f, frags, ptsMs)
                System.arraycopy(frame, fragOffset, txVideoPkt, Wire.HEADER + Wire.VIDEO_TAIL, n)
                txVideoDg.setData(txVideoPkt, 0, Wire.HEADER + payloadLen)
                txVideoDg.address = addr
                txVideoDg.port = Wire.PORT_STREAM
                runCatching { sock.send(txVideoDg) }
                paceCounter++
                if (frags > 40 && paceCounter % 16 == 0) {
                    LockSupport.parkNanos(PACE_NANOS)
                }
            }

            // 2. 动态步长 blockStride 生成 XOR 校验包（解决尾部不足 stride*2 时丢失校验保护漏洞）
            if (enableFec && superCount >= 2 && !closed) {
                val blockStride = minOf(stride, superCount / 2).coerceAtLeast(1)
                for (phase in 0 until blockStride) {
                    val gStart = superBase + phase
                    if (gStart >= frags) break
                    var gCount = 0
                    var maxLen = 0
                    var lenXor = 0
                    var idx = gStart
                    while (idx < superBase + superCount) {
                        val n = minOf(Wire.MAX_FRAGMENT, totalLen - idx * Wire.MAX_FRAGMENT)
                        if (n > maxLen) maxLen = n
                        lenXor = lenXor xor n
                        gCount++
                        idx += blockStride
                    }
                    if (gCount >= 2 && maxLen > 0) {
                        val fecPayloadLen = Wire.FEC_TAIL + maxLen
                        Wire.writePacketHeader(
                            txFecPkt,
                            Wire.TYPE_VIDEO_FEC,
                            seq.getAndIncrement(),
                            keyframe,
                            fecPayloadLen,
                            rsv = blockStride,
                        )
                        Wire.writeFecHeader(
                            txFecPkt,
                            Wire.HEADER,
                            id,
                            gStart,
                            gCount,
                            frags,
                            ptsMs,
                            lenXor,
                        )
                        val parityBase = Wire.HEADER + Wire.FEC_TAIL
                        java.util.Arrays.fill(txFecPkt, parityBase, parityBase + maxLen, 0.toByte())
                        var kIdx = gStart
                        while (kIdx < superBase + superCount) {
                            val srcOff = kIdx * Wire.MAX_FRAGMENT
                            val n = minOf(Wire.MAX_FRAGMENT, totalLen - srcOff)
                            for (b in 0 until n) {
                                txFecPkt[parityBase + b] =
                                    ((txFecPkt[parityBase + b].toInt() and 0xFF) xor (frame[srcOff + b].toInt() and 0xFF)).toByte()
                            }
                            kIdx += blockStride
                        }
                        txFecDg.setData(txFecPkt, 0, Wire.HEADER + fecPayloadLen)
                        txFecDg.address = addr
                        txFecDg.port = Wire.PORT_STREAM
                        runCatching { sock.send(txFecDg) }
                    }
                }
            }

            superBase += superCount
        }
    }

    private fun sendFrameRs(
        sock: DatagramSocket,
        addr: InetAddress,
        frame: ByteArray,
        totalLen: Int,
        id: Int,
        frags: Int,
        ptsMs: Long,
        keyframe: Boolean,
    ) {
        var blockStart = 0
        var paceCounter = 0
        val nowMs = System.currentTimeMillis()
        while (blockStart < frags && !closed) {
            val rem = frags - blockStart
            val dataCount = if (rem == Wire.RS_DATA_MAX + 1) Wire.RS_DATA_MAX - 1 else minOf(Wire.RS_DATA_MAX, rem)
            val parityCount = if (dataCount >= 2) adaptiveRs.parityFor(dataCount, nowMs) else 0
            val needRs = parityCount > 0 && StreamRs.available
            if (dataCount >= 8) currentRsParity = if (needRs) parityCount else 0

            // 1. 发出本块内全部数据片
            for (d in 0 until dataCount) {
                if (closed) break
                val f = blockStart + d
                val fragOffset = f * Wire.MAX_FRAGMENT
                val n = minOf(Wire.MAX_FRAGMENT, totalLen - fragOffset)
                val payloadLen = Wire.VIDEO_TAIL + n
                Wire.writePacketHeader(txVideoPkt, Wire.TYPE_VIDEO, seq.getAndIncrement(), keyframe, payloadLen)
                Wire.writeVideoHeader(txVideoPkt, Wire.HEADER, id, f, frags, ptsMs)
                System.arraycopy(frame, fragOffset, txVideoPkt, Wire.HEADER + Wire.VIDEO_TAIL, n)
                txVideoDg.setData(txVideoPkt, 0, Wire.HEADER + payloadLen)
                txVideoDg.address = addr
                txVideoDg.port = Wire.PORT_STREAM
                runCatching { sock.send(txVideoDg) }

                if (needRs) {
                    val sOff = d * Wire.RS_SHARD_SIZE
                    txRsFlat[sOff] = (n and 0xFF).toByte()
                    txRsFlat[sOff + 1] = ((n ushr 8) and 0xFF).toByte()
                    System.arraycopy(frame, fragOffset, txRsFlat, sOff + 2, n)
                    if (n < Wire.MAX_FRAGMENT) {
                        java.util.Arrays.fill(txRsFlat, sOff + 2 + n, sOff + Wire.RS_SHARD_SIZE, 0.toByte())
                    }
                }

                paceCounter++
                if (frags > 40 && paceCounter % 16 == 0) {
                    LockSupport.parkNanos(PACE_NANOS)
                }
            }

            // 2. 原生 nanors Reed-Solomon 自适应编码生成 0~3 个校验分片（零丢包且低RTT自动降为0片省射频与CPU，遇丢包/抖动瞬间升档）
            if (needRs && !closed && StreamRs.encode(dataCount, parityCount, Wire.RS_SHARD_SIZE, txRsFlat)) {
                val rsPayloadLen = Wire.RS_TAIL + Wire.RS_SHARD_SIZE
                for (pIdx in 0 until parityCount) {
                    Wire.writePacketHeader(txRsPkt, Wire.TYPE_VIDEO_RS, seq.getAndIncrement(), keyframe, rsPayloadLen)
                    Wire.writeRsHeader(txRsPkt, Wire.HEADER, id, blockStart, dataCount, pIdx, parityCount, frags, ptsMs)
                    System.arraycopy(
                        txRsFlat,
                        (dataCount + pIdx) * Wire.RS_SHARD_SIZE,
                        txRsPkt,
                        Wire.HEADER + Wire.RS_TAIL,
                        Wire.RS_SHARD_SIZE,
                    )
                    txRsDg.setData(txRsPkt, 0, Wire.HEADER + rsPayloadLen)
                    txRsDg.address = addr
                    txRsDg.port = Wire.PORT_STREAM
                    runCatching { sock.send(txRsDg) }
                }
            }

            blockStart += dataCount
        }
    }

    private fun sendAudio(data: ByteArray, length: Int, ptsMs: Long, audioMode: Int) {
        val sock = socket ?: return
        val addr = peer ?: return
        if (closed || length <= 0 || Wire.HEADER + Wire.AUDIO_TAIL + length > txAudioPkt.size) return
        val payloadLen = Wire.AUDIO_TAIL + length
        Wire.writePacketHeader(txAudioPkt, Wire.TYPE_AUDIO, audioSeq.getAndIncrement(), false, payloadLen, rsv = audioMode)
        Wire.writeAudioHeader(txAudioPkt, Wire.HEADER, ptsMs)
        System.arraycopy(data, 0, txAudioPkt, Wire.HEADER + Wire.AUDIO_TAIL, length)
        txAudioDg.setData(txAudioPkt, 0, Wire.HEADER + payloadLen)
        txAudioDg.address = addr
        txAudioDg.port = Wire.PORT_STREAM
        runCatching { sock.send(txAudioDg) }
    }

    private fun cleanupSessionResources() {
        runCatching { imuSource?.close() }
        WirelessImu.source = null
        audioOut?.sendingEnabled = false
        // 先关闭 EGL 直出引擎再销毁编码器（避免 GL 向已销毁 inputSurface swapBuffers）
        runCatching { spaceEngine?.close() }
        spaceEngine = null
        runCatching { encoder?.close() }
        encoder = null
        runCatching { socket?.close() }
        socket = null
        imuSource = null
        session = null
    }

    fun close(finishSpace: Boolean = true) {
        if (closed) return
        closed = true
        cleanupSessionResources()
        if (finishSpace) {
            SpaceActivity.streamVirtualDisplayId = -1
            runCatching { SpaceActivity.alive()?.finish() }
        }
        runCatching { audioOut?.close() }
        audioOut = null
        runCatching { mediaProjection?.stop() }
    }

    companion object {
        private const val TAG = "StreamOut"
        private const val UDP_BUF_BYTES = 2 * 1024 * 1024
        private const val PACE_NANOS = 40_000L
        private const val BITRATE_DOWN_COOLDOWN_MS = 600L
        private const val BITRATE_UP_COOLDOWN_MS = 2_000L
        private const val PEER_IDLE_TIMEOUT_MS = 8_000L
        private const val CLOCK_PING_MS = 2_000L
        private const val RECONNECT_DELAY_MS = 2_500L
        private const val FAST_RECONNECT_DELAY_MS = 400L

        internal fun defaultHostName(model: String = Build.MODEL.orEmpty()): String {
            val m = model.trim()
            val friendly = when {
                m.equals("PHB110", ignoreCase = true) -> "OnePlus 11"
                m.startsWith("XT2153", ignoreCase = true) -> "Edge S Pro"
                m.isNotEmpty() -> m
                else -> "Android Host"
            }
            return "$friendly (Pocket XR)"
        }
    }
}

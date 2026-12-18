package com.hayeco.flipspaces.streamin

import android.os.Build
import android.util.Log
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
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 1.6.52 / 1.8.0: GOOVIS D4 Lite / Edge S Pro 端的并发多主机显示接收器。
 * - 常驻 TCP `:9943` + UDP `:9944`：允许同时接入最多 4 台主机（如 一加 11 + Windows 电脑），
 *   当前活跃主机直出解码上屏，其余主机保持 `CTRL_STANDBY` 低功耗待机与 `TYPE_CLOCK` 心跳；
 * - 支持 `<150ms` 无断线一键切换信源（[switchToHost] / [switchNextHost]），并在主源掉线时自动切换至下一个待机源；
 * - 集成零拷贝 RX、自适应 `nanors` RS FEC、选择性 NACK 单片重传与 `Surface.setFrameRate` 锁频。
 */
class StreamIn(
    private val pairCode: String,
    initialOutput: Surface? = null,
    initialWidth: Int = 3840,
    initialHeight: Int = 1080,
    private val fps: Int = 60,
    private val preferHevc: Boolean = true,
    private val preferAudio: Boolean = true,
    private val deviceName: String = defaultDeviceName(),
    private val batteryProvider: () -> Int = { -1 },
) {
    data class HostInfo(
        val ip: String,
        val name: String,
        val width: Int,
        val height: Int,
        val fps: Int,
        val codec: String,
        val bitDepth: Int,
        val audioOn: Boolean,
        val audioCodec: String,
        val active: Boolean,
        val lastSeenMs: Long,
        val liveFps: Int = 0,
        val lostFrames: Int = 0,
    )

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
        val hostCount: Int = 0,
    )

    interface Listener {
        fun onText(text: String)
        fun onError(text: String)
        fun onVideoActive() {}
        fun onStats(stats: Stats) {}
        fun onHostsChanged(hosts: List<HostInfo>) {}
    }

    /** Multi-host surface provider for simultaneous 3D curved arc / flat tiled rendering. */
    interface MultiSurfaceProvider {
        fun acquireSurface(hostIp: String, width: Int, height: Int): Surface?
        fun updateSourceGeometry(hostIp: String, width: Int, height: Int)
        fun releaseHost(hostIp: String)
        fun setHostState(orderedIps: List<String>, activeIp: String?)
        fun updateHostBadges(badges: Map<String, String>) {}
    }

    private class SlotPacket(
        val type: Int,
        val keyframe: Boolean,
        val rsv: Int,
        val payload: ByteArray,
        val senderAddr: InetAddress,
        val senderPort: Int,
    )

    private class HostSlot(
        val ip: String,
        var name: String,
        var width: Int,
        var height: Int,
        var fps: Int,
        var codec: String,
        var mime: String,
        var bitDepth: Int,
        var audioOn: Boolean,
        var audioCodec: String,
        var udpAddr: InetAddress? = runCatching { InetAddress.getByName(ip) }.getOrNull(),
        var udpPort: Int = Wire.PORT_STREAM,
        var lastUdpMs: Long = System.currentTimeMillis(),
        var lastStandbySentMs: Long = 0L,
        val assembler: FrameAssembler = FrameAssembler(),
        var seenKey: Boolean = false,
        var lastIdrMs: Long = 0L,
        var feedbackMs: Long = 0L,
        var wallRecentered: Boolean = false,
        var slotDecoder: DecoderIn? = null,
        val decodedFrames: AtomicInteger = AtomicInteger(0),
        val lostFrames: AtomicInteger = AtomicInteger(0),
        val fecRecovered: AtomicInteger = AtomicInteger(0),
        val nackSent: AtomicInteger = AtomicInteger(0),
        @Volatile var liveFps: Int = 0,
        val rxQueue: ArrayBlockingQueue<SlotPacket> = ArrayBlockingQueue(1024),
        var worker: Thread? = null,
        @Volatile var workerClosed: Boolean = false,
    )

    private val surfaceLock = Any()
    private val hostLock = Any()
    private val audioLock = Any()
    private val ctrlExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "stream-in-ctrl").apply { isDaemon = true }
    }

    @Volatile private var outputSurface: Surface? = initialOutput
    @Volatile private var multiProvider: MultiSurfaceProvider? = null
    @Volatile private var multiWallActive: Boolean = false
    @Volatile private var forceMono2d: Boolean = false
    @Volatile private var headTrackingEnabled: Boolean = true
    @Volatile private var targetWidth: Int = initialWidth
    @Volatile private var targetHeight: Int = initialHeight

    private var server: ServerSocket? = null
    @Volatile private var socket: DatagramSocket? = null
    private var decoder: DecoderIn? = null
    private var audioIn: AudioIn? = null

    private val hosts = ConcurrentHashMap<String, HostSlot>()
    @Volatile private var activeHostIp: String? = null
    @Volatile private var activeMime: String = LinkSession.mimeOf(LinkSession.CODEC_HEVC)
    @Volatile private var activeCodecName: String = ""
    @Volatile private var activePeerName: String = ""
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
    private var gotVideo = false
    private val decodedFrames = AtomicInteger(0)
    private val fecRecoveredTotal = AtomicInteger(0)
    private val lostTotal = AtomicInteger(0)
    private val nackSentTotal = AtomicInteger(0)
    private val imuSentTotal = AtomicLong(0L)
    private val fallbackIdCounter = AtomicInteger(1)
    @Volatile private var poseDirectActive = false
    @Volatile private var negotiatedAudioCodecName = LinkSession.CODEC_AUDIO_PCM
    @Volatile private var activeAudioOn = false
    private var prevImuSent = 0L
    private val txPosePkt = ByteArray(Wire.HEADER + Wire.POSE_PAYLOAD_BYTES)
    private val txPoseDg = DatagramPacket(txPosePkt, txPosePkt.size)
    private var lastPoseTxNs = 0L
    private var lastPoseQw = 1f
    private var lastPoseQx = 0f
    private var lastPoseQy = 0f
    private var lastPoseQz = 0f

    var listener: Listener? = null

    /** 返回当前在线（活跃 + 待机）的全部主机列表，按接入 IP 稳定排序。 */
    fun listHosts(): List<HostInfo> {
        val activeIp = activeHostIp
        return hosts.values
            .map { s ->
                HostInfo(
                    ip = s.ip,
                    name = s.name,
                    width = s.width,
                    height = s.height,
                    fps = s.fps,
                    codec = s.codec,
                    bitDepth = s.bitDepth,
                    audioOn = s.audioOn,
                    audioCodec = s.audioCodec,
                    active = s.ip == activeIp,
                    lastSeenMs = s.lastUdpMs,
                    liveFps = s.liveFps,
                    lostFrames = s.lostFrames.get(),
                )
            }
            .sortedWith(compareByDescending<HostInfo> { it.active }.thenBy { it.ip })
    }

    /** 切换当前上屏显示的主机；旧主机进入低功耗待机并保持心跳。 */
    fun switchToHost(ip: String): Boolean {
        val prevIp: String?
        val target: HostSlot
        synchronized(hostLock) {
            target = hosts[ip] ?: return false
            prevIp = activeHostIp
            if (prevIp == ip) {
                ctrlExecutor.execute {
                    sendCtrlToSlot(target, Wire.CTRL_ACTIVE)
                    sendIdrToSlot(target)
                }
                return true
            }
            val prevSlot = prevIp?.let { hosts[it] }
            if (prevSlot != null && !multiWallActive) {
                ctrlExecutor.execute { sendCtrlToSlot(prevSlot, Wire.CTRL_STANDBY) }
            }
            activateHostLocked(target)
        }
        ctrlExecutor.execute {
            sendCtrlToSlot(target, Wire.CTRL_ACTIVE)
            sendIdrToSlot(target)
        }
        syncMultiProviderState()
        notifyHostsChanged()
        listener?.onText("已切换至主机：${target.name} (${target.ip})")
        return true
    }

    /** 切换到下一台待机主机，返回目标主机信息。 */
    fun switchNextHost(): HostInfo? {
        val ordered = hosts.values.sortedBy { it.ip }
        if (ordered.size < 2) return ordered.firstOrNull()?.let { s ->
            HostInfo(s.ip, s.name, s.width, s.height, s.fps, s.codec, s.bitDepth, s.audioOn, s.audioCodec, s.ip == activeHostIp, s.lastUdpMs, s.liveFps, s.lostFrames.get())
        }
        val curIdx = ordered.indexOfFirst { it.ip == activeHostIp }
        val next = ordered[(curIdx + 1) % ordered.size]
        if (switchToHost(next.ip)) {
            return HostInfo(next.ip, next.name, next.width, next.height, next.fps, next.codec, next.bitDepth, next.audioOn, next.audioCodec, true, next.lastUdpMs, next.liveFps, next.lostFrames.get())
        }
        return null
    }

    /** Enable or disable multi-surface GL decoding ([multiWallMode]=true for 3D arc / flat grid, false for anti-split SINGLE_FOCUS). */
    fun setMultiSurfaceProvider(provider: MultiSurfaceProvider?, multiWallMode: Boolean = (provider != null)) {
        val effWallMode = provider != null && multiWallMode
        val slotsToActivate = ArrayList<HostSlot>()
        val hostsSnap: List<HostSlot>
        synchronized(hostLock) {
            hostsSnap = hosts.values.sortedBy { it.ip }
            synchronized(surfaceLock) {
                if (multiProvider === provider && multiWallActive == effWallMode) {
                    if (provider != null) syncMultiProviderState()
                    return
                }
                multiProvider = provider
                multiWallActive = effWallMode
                if (provider != null) {
                    outputSurface = null
                }
                runCatching { decoder?.close() }
                decoder = null
                lostTotal.set(0)
                fecRecoveredTotal.set(0)
                nackSentTotal.set(0)
                for (slot in hostsSnap) {
                    runCatching { slot.slotDecoder?.close() }
                    slot.slotDecoder = null
                    slot.seenKey = false
                    slot.wallRecentered = false
                    slot.assembler.reset()
                    slot.lostFrames.set(0)
                    slot.fecRecovered.set(0)
                    slot.nackSent.set(0)
                    if (provider != null && !closed) {
                        slot.workerClosed = false
                        slot.rxQueue.clear()
                        if (effWallMode || slot.ip == activeHostIp) {
                            ensureSlotDecoderLocked(slot, provider)
                        }
                        slotsToActivate += slot
                    } else {
                        stopSlotWorker(slot)
                    }
                }
            }
        }
        syncMultiProviderState()
        val active = activeHostIp
        if (provider != null && effWallMode) {
            ctrlExecutor.execute {
                for (slot in slotsToActivate) {
                    if (shouldRenegotiateForTarget(slot.width, slot.height, targetWidth, targetHeight, true, forceMono2d)) {
                        sendCtrlToSlot(slot, Wire.CTRL_RENEGOTIATE)
                    } else {
                        sendCtrlToSlot(slot, Wire.CTRL_ACTIVE)
                        sendCtrlToSlot(slot, Wire.CTRL_RECENTER)
                        sendIdrToSlot(slot)
                    }
                }
            }
        } else if (provider != null) {
            ctrlExecutor.execute {
                for (slot in hostsSnap) {
                    if (slot.ip != active) {
                        sendCtrlToSlot(slot, Wire.CTRL_STANDBY)
                    } else if (shouldRenegotiateForTarget(slot.width, slot.height, targetWidth, targetHeight, false, forceMono2d)) {
                        sendCtrlToSlot(slot, Wire.CTRL_RENEGOTIATE)
                    } else {
                        sendCtrlToSlot(slot, Wire.CTRL_ACTIVE)
                        sendIdrToSlot(slot)
                    }
                }
            }
        } else {
            ctrlExecutor.execute {
                for (slot in hostsSnap) {
                    if (slot.ip != active) {
                        sendCtrlToSlot(slot, Wire.CTRL_STANDBY)
                    } else if (shouldRenegotiateForTarget(slot.width, slot.height, targetWidth, targetHeight, false, forceMono2d)) {
                        sendCtrlToSlot(slot, Wire.CTRL_RENEGOTIATE)
                    }
                }
            }
        }
    }

    /** 更新期望的显示端物理/画布分辨率（不中断多屏墙渲染）。 */
    fun updateTargetSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            targetWidth = width
            targetHeight = height
        }
    }

    /** 确保恢复前景时重新挂载 WirelessImu 转发回调。 */
    fun ensureImuForwardActive() {
        if (!closed) {
            WirelessImu.forward = { reports -> sendImu(reports) }
        }
    }

    /** Force hosts to negotiate 2D (1920x1080) or follow display physical mode. */
    fun setForceMono2d(mono: Boolean) {
        if (forceMono2d == mono) return
        forceMono2d = mono
        val snap = synchronized(hostLock) { hosts.values.toList() }
        ctrlExecutor.execute {
            for (slot in snap) {
                if (multiWallActive || slot.ip == activeHostIp) {
                    if (shouldRenegotiateForTarget(slot.width, slot.height, targetWidth, targetHeight, multiWallActive, forceMono2d)) {
                        sendCtrlToSlot(slot, Wire.CTRL_RENEGOTIATE)
                    }
                }
            }
        }
    }

    /** Enable/disable head tracking (3DoF world-locked vs 0DoF head-locked follow). */
    fun setHeadTrackingEnabled(enabled: Boolean) {
        if (enabled) ensureImuForwardActive()
        if (headTrackingEnabled == enabled) return
        headTrackingEnabled = enabled
        if (!enabled) {
            sendRecenter()
        }
    }

    /** Force immediate keyframe refresh across active hosts to recover from any visual glitch. */
    fun forceRefreshAll() {
        seenKey = false
        val snap = synchronized(hostLock) { hosts.values.toList() }
        for (slot in snap) {
            slot.seenKey = false
        }
        ctrlExecutor.execute {
            val active = activeHostIp
            for (slot in snap) {
                if (multiWallActive || slot.ip == active) {
                    sendCtrlToSlot(slot, Wire.CTRL_ACTIVE)
                    sendIdrToSlot(slot)
                }
            }
            if (snap.isEmpty()) {
                requestIdr()
            }
        }
    }

    /** 2.4.0: Send display-side mouse pointer, click, scroll, or host shortcut (`TYPE_POINTER`) on background executor. */
    fun sendPointer(action: Int, x: Float = 0f, y: Float = 0f, buttons: Int = 0): Boolean {
        val sock = socket ?: return false
        val targetSlot = synchronized(hostLock) { activeHostIp?.let { hosts[it] } }
        val addr = targetSlot?.udpAddr ?: peer ?: return false
        val port = targetSlot?.udpPort ?: peerPort
        val pkt = Wire.packet(Wire.TYPE_POINTER, 0, false, Wire.pointerPayload(action, x, y, buttons))
        runCatching {
            ctrlExecutor.execute {
                runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, port)) }
            }
        }
        return true
    }

    private fun ensureSlotWorker(slot: HostSlot) {
        synchronized(slot) {
            if (slot.worker != null || slot.workerClosed || closed) return
            val t = Thread({
                val slotNack = IntArray(Wire.NACK_MAX_FRAGS)
                while (!slot.workerClosed && !closed) {
                    val pkt = try {
                        slot.rxQueue.poll(200, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        break
                    } ?: continue
                    val provider = multiProvider ?: continue
                    val sock = socket ?: continue
                    val now = System.currentTimeMillis()
                    val frame = slot.assembler.pushRaw(
                        pkt.type,
                        pkt.keyframe,
                        pkt.rsv,
                        pkt.payload,
                        0,
                        pkt.payload.size,
                    )
                    val rec = slot.assembler.takeRecovered()
                    if (rec > 0) {
                        slot.fecRecovered.addAndGet(rec)
                        fecRecoveredTotal.addAndGet(rec)
                    }
                    val lost = slot.assembler.takeLost()
                    if (lost > 0) {
                        slot.lostFrames.addAndGet(lost)
                        lostTotal.addAndGet(lost)
                        slot.seenKey = false
                        requestIdrForSlot(slot, sock, now)
                        feedbackSlot(slot, 0, lost)
                    }
                    if (frame != null) {
                        if (frame.keyframe) slot.seenKey = true
                        if (slot.seenKey) {
                            if (!slot.wallRecentered) {
                                slot.wallRecentered = true
                                ctrlExecutor.execute { sendCtrlToSlot(slot, Wire.CTRL_RECENTER) }
                            }
                            val dec = synchronized(surfaceLock) {
                                if (multiProvider !== provider) null
                                else slot.slotDecoder ?: ensureSlotDecoderLocked(slot, provider)
                            }
                            if (dec != null) {
                                dec.feed(frame.data, frame.ptsMs, frame.keyframe)
                                slot.decodedFrames.incrementAndGet()
                                if (slot.ip == activeHostIp || activeHostIp == null) {
                                    decodedFrames.incrementAndGet()
                                }
                            }
                        } else {
                            requestIdrForSlot(slot, sock, now)
                        }
                    } else if (slot.seenKey || pkt.keyframe) {
                        val (nackFid, nackCnt) = slot.assembler.collectNackFrags(slotNack)
                        if (nackCnt > 0 && nackFid >= 0) {
                            val payload = Wire.nackPayload(nackFid, slotNack, nackCnt)
                            val nackPkt = Wire.packet(Wire.TYPE_NACK, 0, false, payload)
                            runCatching { sock.send(DatagramPacket(nackPkt, nackPkt.size, pkt.senderAddr, pkt.senderPort)) }
                            slot.nackSent.addAndGet(nackCnt)
                            nackSentTotal.addAndGet(nackCnt)
                        }
                    }
                }
            }, "stream-slot-${slot.ip}").apply { isDaemon = true }
            slot.worker = t
            t.start()
        }
    }

    private fun stopSlotWorker(slot: HostSlot) {
        synchronized(slot) {
            slot.workerClosed = true
            slot.rxQueue.clear()
            slot.worker?.interrupt()
            slot.worker = null
        }
    }

    private fun ensureSlotDecoderLocked(slot: HostSlot, provider: MultiSurfaceProvider, forceReset: Boolean = false): DecoderIn? {
        provider.updateSourceGeometry(slot.ip, slot.width, slot.height)
        val surf = provider.acquireSurface(slot.ip, slot.width, slot.height) ?: return null
        if (!surf.isValid) return null
        val cur = slot.slotDecoder
        if (cur != null) {
            cur.configure(slot.width, slot.height, slot.mime, slot.fps, forceReset = forceReset)
            return cur
        }
        val dec = DecoderIn(
            slot.width,
            slot.height,
            surf,
            slot.mime,
            slot.fps,
            onRecoverNeeded = {
                slot.seenKey = false
                ctrlExecutor.execute { sendIdrToSlot(slot) }
            },
        ) { queue ->
            feedbackSlot(slot, queue, 0)
        }
        slot.slotDecoder = dec
        return dec
    }

    private fun syncMultiProviderState() {
        val provider = multiProvider ?: return
        val ordered = hosts.keys.sorted()
        provider.setHostState(ordered, activeHostIp)
    }

    /** 热更新目标渲染 Surface 与当前眼镜分辨率（不断开多主机监听）。 */
    fun setOutputSurface(surface: Surface?, width: Int, height: Int) {
        synchronized(surfaceLock) {
            if (multiProvider != null) {
                if (width > 0 && height > 0) {
                    targetWidth = width
                    targetHeight = height
                }
                return
            }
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
                decoder = DecoderIn(
                    streamWidth,
                    streamHeight,
                    surface,
                    activeMime,
                    streamFps,
                    onRecoverNeeded = {
                        seenKey = false
                        ctrlExecutor.execute { requestIdr() }
                    },
                ) { queue ->
                    feedback(queue, 0)
                }
                seenKey = false
                requestIdr()
            }
        }
    }

    /** 通知当前活跃主机按新的 2D/3D 分辨率快速重协商。 */
    fun requestResolutionSync(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        targetWidth = width
        targetHeight = height
        val slot = activeHostIp?.let { hosts[it] } ?: return
        if (!shouldRenegotiateForTarget(streamWidth, streamHeight, width, height, multiWallActive, forceMono2d)) return
        ctrlExecutor.execute { sendCtrlToSlot(slot, Wire.CTRL_RENEGOTIATE) }
    }

    /** 请求当前活跃主机空间回正视角；在多屏墙模式下广播回正全部主机。 */
    fun sendRecenter(): Boolean {
        if (multiProvider != null) {
            val snap = synchronized(hostLock) { hosts.values.toList() }
            if (snap.isEmpty()) return false
            ctrlExecutor.execute {
                for (s in snap) sendCtrlToSlot(s, Wire.CTRL_RECENTER)
            }
            return true
        }
        val slot = activeHostIp?.let { hosts[it] }
        if (!linkedSession || (slot == null && peer == null)) return false
        ctrlExecutor.execute {
            if (slot != null) sendCtrlToSlot(slot, Wire.CTRL_RECENTER)
            else sendCtrlBlocking(Wire.CTRL_RECENTER)
        }
        return true
    }

    private fun sendCtrlToSlot(slot: HostSlot, cmd: Int) {
        val sock = socket ?: return
        val addr = slot.udpAddr ?: runCatching { InetAddress.getByName(slot.ip) }.getOrNull() ?: return
        val pkt = Wire.packet(Wire.TYPE_CTRL, 0, false, Wire.ctrlPayload(cmd))
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, slot.udpPort)) }
    }

    private fun sendIdrToSlot(slot: HostSlot) {
        val sock = socket ?: return
        val addr = slot.udpAddr ?: return
        val pkt = Wire.packet(Wire.TYPE_IDR, 0, false, ByteArray(0))
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, slot.udpPort)) }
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
                val udpSock = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(Wire.PORT_STREAM))
                    soTimeout = 1000
                    receiveBufferSize = UDP_RCV_BUF_BYTES
                    sendBufferSize = UDP_SND_BUF_BYTES
                }
                socket = udpSock
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(Wire.PORT_CONTROL))
                }
                server = ss

                Thread({ tcpAcceptLoop(ss) }, "stream-in-tcp").start()

                WirelessImu.forward = { reports -> sendImu(reports) }
                listener?.onText("listening on ${Wire.PORT_CONTROL} (${targetWidth}x${targetHeight}, ${if (preferHevc) "hevc" else "avc"}, multi-host)...")
                listener?.onStats(Stats(linked = false, imuSent = imuSentTotal.get(), hostCount = 0))
                receiveLoop(udpSock)
            }.onFailure { t ->
                if (!closed) listener?.onError("${t.javaClass.simpleName}: ${t.message}")
            }
            close()
        }, "stream-in-udp").start()
    }

    private fun tcpAcceptLoop(ss: ServerSocket) {
        val wantCodec = if (preferHevc) LinkSession.CODEC_HEVC else LinkSession.CODEC_AVC
        while (!closed) {
            val clientSock = try {
                ss.accept()
            } catch (_: Exception) {
                if (closed) break
                continue
            }
            val (advW, advH) = effectiveAdvertiseSize(targetWidth, targetHeight, multiWallActive, forceMono2d)
            val wantAudioCodec = if (preferAudio && StreamOpus.available) LinkSession.CODEC_AUDIO_OPUS else LinkSession.CODEC_AUDIO_PCM
            val wantFecMode = if (StreamRs.available) LinkSession.FEC_RS else LinkSession.FEC_XOR
            val s = LinkSession(
                name = deviceName,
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
            val err = s.handshakeServer(clientSock)
            if (closed) break
            if (err != null) {
                listener?.onText("handshake rejected ($err); waiting...")
                continue
            }

            val ip = s.peerIp.ifBlank { "host-${fallbackIdCounter.getAndIncrement()}" }
            val slot = HostSlot(
                ip = ip,
                name = s.peerName.ifBlank { ip },
                width = s.peerWidth,
                height = s.peerHeight,
                fps = s.peerFps.coerceIn(30, 120),
                codec = s.negotiatedCodec,
                mime = LinkSession.mimeOf(s.negotiatedCodec),
                bitDepth = s.negotiatedBitDepth,
                audioOn = s.negotiatedAudio,
                audioCodec = s.negotiatedAudioCodec,
                lastUdpMs = System.currentTimeMillis(),
            )

            var becameActive = false
            synchronized(hostLock) {
                if (!hosts.containsKey(ip) && hosts.size >= MAX_HOSTS) {
                    val standbyVictim = hosts.values.firstOrNull { it.ip != activeHostIp }
                    if (standbyVictim != null) {
                        hosts.remove(standbyVictim.ip)
                        stopSlotWorker(standbyVictim)
                        synchronized(surfaceLock) {
                            runCatching { standbyVictim.slotDecoder?.close() }
                            standbyVictim.slotDecoder = null
                        }
                        multiProvider?.releaseHost(standbyVictim.ip)
                    }
                }
                val existing = hosts[ip]
                if (existing != null) {
                    existing.name = slot.name
                    existing.width = slot.width
                    existing.height = slot.height
                    existing.fps = slot.fps
                    existing.codec = slot.codec
                    existing.mime = slot.mime
                    existing.bitDepth = slot.bitDepth
                    existing.audioOn = slot.audioOn
                    existing.audioCodec = slot.audioCodec
                    existing.lastUdpMs = System.currentTimeMillis()
                    existing.assembler.reset()
                    existing.rxQueue.clear()
                    existing.workerClosed = false
                    existing.lostFrames.set(0)
                    existing.fecRecovered.set(0)
                    existing.nackSent.set(0)
                    if (activeHostIp == ip || activeHostIp == null) {
                        activateHostLocked(existing)
                        becameActive = true
                    } else {
                        multiProvider?.let { p ->
                            synchronized(surfaceLock) {
                                existing.seenKey = false
                                existing.wallRecentered = false
                                ensureSlotDecoderLocked(existing, p, forceReset = true)
                            }
                        }
                    }
                } else {
                    hosts[ip] = slot
                    if (activeHostIp == null || activeHostIp == ip) {
                        activateHostLocked(slot)
                        becameActive = true
                    } else {
                        multiProvider?.let { p ->
                            synchronized(surfaceLock) {
                                ensureSlotDecoderLocked(slot, p, forceReset = true)
                                slot.seenKey = false
                            }
                        }
                    }
                }
            }

            if (becameActive) {
                listener?.onText(
                    "linked: ${slot.name} (${slot.width}x${slot.height}@${slot.fps}fps, ${slot.codec} ${slot.bitDepth}bit, " +
                        "Audio=${if (slot.audioOn) slot.audioCodec.uppercase() else "OFF"}); rtt ${"%.1f".format(s.rttNs / 1e6)} ms",
                )
            } else if (multiWallActive) {
                listener?.onText("新主机已同屏加入墙面：${slot.name} (${slot.ip})")
                ctrlExecutor.execute {
                    sendCtrlToSlot(slot, Wire.CTRL_ACTIVE)
                    sendIdrToSlot(slot)
                }
            } else {
                listener?.onText("新主机已待机接入：${slot.name} (${slot.ip})，可随时一键切换")
                ctrlExecutor.execute { sendCtrlToSlot(slot, Wire.CTRL_STANDBY) }
            }
            syncMultiProviderState()
            notifyHostsChanged()
            maybeReportStats(System.currentTimeMillis(), force = true)
        }
    }

    private fun activateHostLocked(slot: HostSlot) {
        activeHostIp = slot.ip
        activePeerName = slot.name
        activeMime = slot.mime
        activeCodecName = slot.codec
        streamWidth = slot.width
        streamHeight = slot.height
        streamFps = slot.fps
        negotiatedBitDepth = slot.bitDepth
        negotiatedAudioCodecName = slot.audioCodec
        activeAudioOn = false
        linkedSession = true
        peer = slot.udpAddr
        peerPort = slot.udpPort
        gotVideo = false
        poseDirectActive = false
        seenKey = false
        slot.seenKey = false
        slot.wallRecentered = false
        slot.rxQueue.clear()
        decodedFrames.set(0)
        fecRecoveredTotal.set(0)
        lostTotal.set(0)
        nackSentTotal.set(0)
        assembler.reset()

        synchronized(audioLock) {
            val wantOpus = slot.audioCodec == LinkSession.CODEC_AUDIO_OPUS
            val curAudio = audioIn
            if (slot.audioOn) {
                if (curAudio != null && curAudio.useOpus == wantOpus) {
                    curAudio.resetSequence()
                    activeAudioOn = true
                } else {
                    runCatching { curAudio?.close() }
                    audioIn = null
                    val aIn = AudioIn(useOpus = wantOpus)
                    if (aIn.start()) {
                        audioIn = aIn
                        activeAudioOn = true
                    } else {
                        Log.w(TAG, "AudioIn start failed (opus=$wantOpus)")
                    }
                }
            } else {
                runCatching { curAudio?.close() }
                audioIn = null
            }
        }

        synchronized(surfaceLock) {
            val provider = multiProvider
            if (provider != null) {
                ensureSlotDecoderLocked(slot, provider, forceReset = true)
            } else {
                val surf = outputSurface
                if (surf != null && surf.isValid) {
                    val curDec = decoder
                    if (curDec != null) {
                        curDec.configure(streamWidth, streamHeight, activeMime, streamFps, forceReset = true)
                    } else {
                        decoder = DecoderIn(
                            streamWidth,
                            streamHeight,
                            surf,
                            activeMime,
                            streamFps,
                            onRecoverNeeded = {
                                seenKey = false
                                ctrlExecutor.execute { requestIdr() }
                            },
                        ) { queue ->
                            feedback(queue, 0)
                        }
                    }
                }
            }
        }
    }

    private fun deactivateAllLocked() {
        activeHostIp = null
        activePeerName = ""
        linkedSession = false
        gotVideo = false
        activeAudioOn = false
        peer = null
        assembler.reset()
        synchronized(surfaceLock) {
            runCatching { decoder?.close() }
            decoder = null
            for (s in hosts.values) {
                runCatching { s.slotDecoder?.close() }
                s.slotDecoder = null
            }
        }
        synchronized(audioLock) {
            runCatching { audioIn?.close() }
            audioIn = null
        }
    }

    private fun notifyHostsChanged() {
        val snap = listHosts()
        listener?.onHostsChanged(snap)
    }

    private fun receiveLoop(sock: DatagramSocket) {
        val buf = ByteArray(Wire.MAX_FRAGMENT + 128)
        val packet = DatagramPacket(buf, buf.size)
        val hdr = Wire.HeaderView()
        lastStatsMs = System.currentTimeMillis()
        var lastPruneMs = lastStatsMs

        while (!closed) {
            try {
                sock.receive(packet)
            } catch (_: Exception) {
                if (closed) break
                val now = System.currentTimeMillis()
                pruneIdleHosts(now)
                maybeReportStats(now)
                continue
            }

            val now = System.currentTimeMillis()
            val senderAddr = packet.address
            val senderIp = senderAddr?.hostAddress.orEmpty()
            val senderPort = packet.port

            var slot = hosts[senderIp]
            if (slot == null && senderIp.isNotEmpty() && hosts.size == 1) {
                // 兼容仅靠单机旧握手或 NAT 回环的场景
                val lone = hosts.values.firstOrNull()
                if (lone != null && lone.udpAddr?.hostAddress == senderIp) {
                    slot = lone
                }
            }
            if (slot != null) {
                slot.udpAddr = senderAddr
                slot.udpPort = senderPort
                slot.lastUdpMs = now
                if (slot.ip == activeHostIp) {
                    peer = senderAddr
                    peerPort = senderPort
                }
            }

            if (Wire.parseHeader(buf, packet.length, hdr)) {
                when (hdr.type) {
                    Wire.TYPE_CLOCK -> {
                        val t1 = if (hdr.payloadLen >= 8) longAt(buf, hdr.payloadOffset) else 0L
                        val resp = ByteArray(16)
                        putLong(resp, 0, t1)
                        putLong(resp, 8, System.nanoTime())
                        val pkt = Wire.packet(Wire.TYPE_CLOCK, 0, false, resp)
                        runCatching { sock.send(DatagramPacket(pkt, pkt.size, senderAddr, senderPort)) }
                    }
                    Wire.TYPE_VIDEO, Wire.TYPE_VIDEO_FEC, Wire.TYPE_VIDEO_RS -> {
                        val provider = multiProvider
                        if (provider != null && slot != null && (multiWallActive || senderIp == activeHostIp || activeHostIp == null)) {
                            if (!gotVideo) {
                                gotVideo = true
                                listener?.onVideoActive()
                            }
                            if (hdr.payloadLen > 0) {
                                ensureSlotWorker(slot)
                                val slice = buf.copyOfRange(hdr.payloadOffset, hdr.payloadOffset + hdr.payloadLen)
                                val sp = SlotPacket(hdr.type, hdr.keyframe, hdr.rsv, slice, senderAddr, senderPort)
                                if (!slot.rxQueue.offer(sp)) {
                                    slot.rxQueue.clear()
                                    slot.seenKey = false
                                    if (sp.keyframe) slot.rxQueue.offer(sp)
                                    requestIdrForSlot(slot, sock, now)
                                }
                            }
                        } else {
                            val isActivePacket = (activeHostIp != null && senderIp == activeHostIp) ||
                                (activeHostIp == null && slot == null && senderAddr == peer)
                            if (!isActivePacket) {
                                if (slot != null && now - slot.lastStandbySentMs >= 2_000L) {
                                    slot.lastStandbySentMs = now
                                    val standbyPkt = Wire.packet(Wire.TYPE_CTRL, 0, false, Wire.ctrlPayload(Wire.CTRL_STANDBY))
                                    runCatching { sock.send(DatagramPacket(standbyPkt, standbyPkt.size, senderAddr, senderPort)) }
                                }
                            } else {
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
                                        runCatching { sock.send(DatagramPacket(nackPkt, nackPkt.size, senderAddr, senderPort)) }
                                        nackSentTotal.addAndGet(nackCnt)
                                    }
                                }
                            }
                        }
                    }
                    Wire.TYPE_AUDIO -> {
                        if (activeAudioOn && senderIp == activeHostIp && hdr.payloadLen > Wire.AUDIO_TAIL) {
                            val slice = buf.copyOfRange(
                                hdr.payloadOffset + Wire.AUDIO_TAIL,
                                hdr.payloadOffset + hdr.payloadLen,
                            )
                            audioIn?.feed(hdr.seq, slice, hdr.rsv)
                        }
                    }
                }
            }
            if (now - lastPruneMs >= 1_000L) {
                lastPruneMs = now
                pruneIdleHosts(now)
            }
            maybeReportStats(now)
        }
    }

    private fun pruneIdleHosts(now: Long) {
        if (hosts.isEmpty()) return
        var listChanged = false
        var activeRemoved = false
        val expiredIps = ArrayList<String>()
        for ((ip, slot) in hosts) {
            if (now - slot.lastUdpMs > IDLE_RECONNECT_MS) {
                expiredIps += ip
            }
        }
        if (expiredIps.isEmpty()) return
        var failoverTarget: HostSlot? = null
        synchronized(hostLock) {
            for (ip in expiredIps) {
                val removed = hosts.remove(ip)
                if (removed != null) {
                    listChanged = true
                    stopSlotWorker(removed)
                    synchronized(surfaceLock) {
                        runCatching { removed.slotDecoder?.close() }
                        removed.slotDecoder = null
                    }
                    multiProvider?.releaseHost(ip)
                    listener?.onText("主机超时断开：${removed.name} ($ip)")
                    if (ip == activeHostIp) {
                        activeRemoved = true
                    }
                }
            }
            if (activeRemoved) {
                val next = hosts.values.sortedBy { it.ip }.firstOrNull()
                if (next != null) {
                    activateHostLocked(next)
                    failoverTarget = next
                } else {
                    deactivateAllLocked()
                }
            }
        }
        if (listChanged) {
            syncMultiProviderState()
        }
        val target = failoverTarget
        if (target != null) {
            ctrlExecutor.execute {
                sendCtrlToSlot(target, Wire.CTRL_ACTIVE)
                sendIdrToSlot(target)
            }
            listener?.onText("已自动切换至备用主机：${target.name} (${target.ip})")
        }
        if (listChanged) {
            notifyHostsChanged()
            maybeReportStats(now, force = true)
        }
    }

    private fun maybeReportStats(now: Long, force: Boolean = false) {
        val elapsed = now - lastStatsMs
        if (!force && elapsed < 1000L) return
        val safeElapsed = elapsed.coerceAtLeast(1L)
        val frames = decodedFrames.getAndSet(0)
        val curFps = if (elapsed >= 250L) ((frames * 1000L) / safeElapsed).toInt() else 0
        var chipsNeedRefresh = false
        val badgeMap = if (multiProvider != null) HashMap<String, String>(hosts.size) else null
        for (slot in hosts.values) {
            val sf = slot.decodedFrames.getAndSet(0)
            if (elapsed >= 250L) {
                val nextFps = ((sf * 1000L) / safeElapsed).toInt()
                val prevFps = slot.liveFps
                slot.liveFps = nextFps
                if (kotlin.math.abs(nextFps - prevFps) >= 3 || (prevFps == 0) != (nextFps == 0)) {
                    chipsNeedRefresh = true
                }
            }
            val shortName = slot.name
                .replace(" (Pocket XR)", "")
                .replace(" (PC桌面)", "")
                .trim()
                .ifEmpty { slot.ip }
            badgeMap?.put(slot.ip, "$shortName · ${slot.liveFps}fps")
        }
        badgeMap?.let { multiProvider?.updateHostBadges(it) }
        lastStatsMs = now
        val sentNow = imuSentTotal.get()
        val imuDelta = (sentNow - prevImuSent).coerceAtLeast(0L)
        prevImuSent = sentNow
        val imuHz = if (elapsed >= 250L) ((imuDelta * 1000L) / safeElapsed).toInt() else 0
        val activeSlot = activeHostIp?.let { hosts[it] }
        val reportedFps = if (multiProvider != null && activeSlot != null) activeSlot.liveFps else curFps
        val reportedLost = if (multiProvider != null && activeSlot != null) activeSlot.lostFrames.get() else lostTotal.get()
        val reportedFec = if (multiProvider != null && activeSlot != null) activeSlot.fecRecovered.get() else fecRecoveredTotal.get()
        val reportedNack = if (multiProvider != null && activeSlot != null) activeSlot.nackSent.get() else nackSentTotal.get()
        listener?.onStats(
            Stats(
                linked = linkedSession && activeHostIp != null,
                peerName = activePeerName,
                width = streamWidth,
                height = streamHeight,
                codec = activeCodecName,
                fps = reportedFps,
                fecRecovered = reportedFec,
                lostFrames = reportedLost,
                imuSent = sentNow,
                imuHz = imuHz,
                audioOn = activeAudioOn,
                audioCodec = negotiatedAudioCodecName,
                poseDirect = poseDirectActive,
                bitDepth = negotiatedBitDepth,
                nackSent = reportedNack,
                hostCount = hosts.size,
            ),
        )
        if (chipsNeedRefresh && hosts.isNotEmpty()) {
            notifyHostsChanged()
        }
    }

    private fun requestIdrForSlot(slot: HostSlot, sock: DatagramSocket, now: Long) {
        if (now - slot.lastIdrMs < 500L) return
        slot.lastIdrMs = now
        val addr = slot.udpAddr ?: return
        val pkt = Wire.packet(Wire.TYPE_IDR, 0, false, ByteArray(0))
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, slot.udpPort)) }
    }

    private fun feedbackSlot(slot: HostSlot, queue: Int, lost: Int) {
        val sock = socket ?: return
        val addr = slot.udpAddr ?: return
        val now = System.currentTimeMillis()
        val minGapMs = if (lost <= 0 && queue < 3) 250L else 0L
        if (minGapMs > 0L && now - slot.feedbackMs < minGapMs) return
        slot.feedbackMs = now
        val payload = Wire.feedbackPayload(queue.coerceIn(0, 255), lost.coerceIn(0, 255), readBatteryCached(now))
        val pkt = Wire.packet(Wire.TYPE_FEEDBACK, 0, false, payload)
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, slot.udpPort)) }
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
        val minGapMs = if (lost <= 0 && queue < 3) 250L else 0L
        if (minGapMs > 0L && now - feedbackMs < minGapMs) return
        feedbackMs = now
        val payload = Wire.feedbackPayload(queue.coerceIn(0, 255), lost.coerceIn(0, 255), readBatteryCached(now))
        val pkt = Wire.packet(Wire.TYPE_FEEDBACK, 0, false, payload)
        runCatching { sock.send(DatagramPacket(pkt, pkt.size, addr, port)) }
    }

    private fun sendImu(reports: List<ImuReport>) {
        // Multi-screen curved/tiled wall runs 0-RTT local 3DoF on the glasses; when head tracking is disabled (0DoF), stop forwarding IMU.
        if (multiWallActive || !headTrackingEnabled) return
        val sock = socket ?: return
        val activeSlot = activeHostIp?.let { hosts[it] }
        val addr = activeSlot?.udpAddr ?: peer ?: return
        val port = activeSlot?.udpPort ?: peerPort
        val baseNs = System.nanoTime()

        // Zero-alloc coalescing for pre-fused VITURE POSE packets: max 125 Hz when rotating, 20 Hz when stationary.
        var latestPoseReport: ImuReport? = null
        var hasRawImu = false
        for (i in reports.indices) {
            val r = reports[i]
            if (r.type != ImuReportType.IMU) continue
            if (r.orientation != null) latestPoseReport = r else hasRawImu = true
        }
        latestPoseReport?.let { r ->
            val q = r.orientation!!
            poseDirectActive = true
            val gyroMag = kotlin.math.sqrt(r.gyro.x * r.gyro.x + r.gyro.y * r.gyro.y + r.gyro.z * r.gyro.z)
            val dot = lastPoseQw * q.w + lastPoseQx * q.x + lastPoseQy * q.y + lastPoseQz * q.z
            val elapsedNs = if (lastPoseTxNs == 0L) Long.MAX_VALUE else (baseNs - lastPoseTxNs)
            if (com.hayeco.flipspaces.streamlink.StreamPowerPolicy.shouldTransmitPose(elapsedNs, gyroMag, dot)) {
                lastPoseTxNs = baseNs
                lastPoseQw = q.w
                lastPoseQx = q.x
                lastPoseQy = q.y
                lastPoseQz = q.z
                Wire.writePacketHeader(txPosePkt, Wire.TYPE_POSE, 0, false, Wire.POSE_PAYLOAD_BYTES)
                Wire.writePosePayload(
                    txPosePkt, Wire.HEADER,
                    tsUs = baseNs / 1_000L,
                    qw = q.w, qx = q.x, qy = q.y, qz = q.z,
                    gx = r.gyro.x, gy = r.gyro.y, gz = r.gyro.z,
                )
                txPoseDg.setData(txPosePkt, 0, Wire.HEADER + Wire.POSE_PAYLOAD_BYTES)
                txPoseDg.address = addr
                txPoseDg.port = port
                runCatching {
                    sock.send(txPoseDg)
                    imuSentTotal.incrementAndGet()
                }
            }
        }
        if (!hasRawImu) return

        for ((idx, r) in reports.withIndex()) {
            if (r.type != ImuReportType.IMU || r.orientation != null) continue
            val sampleNs = baseNs + idx * 1_000L
            val tsMs = sampleNs / 1_000_000L
            val subUs = ((sampleNs / 1_000L) % 1_000L).toInt().coerceIn(0, 999)
            val payload = Wire.imuPayload(
                tsMs,
                r.gyro.x, r.gyro.y, r.gyro.z,
                r.accel.x, r.accel.y, r.accel.z,
                subMsUs = subUs,
            )
            val pkt = Wire.packet(Wire.TYPE_IMU, 0, false, payload)
            runCatching {
                sock.send(DatagramPacket(pkt, pkt.size, addr, port))
                imuSentTotal.incrementAndGet()
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        WirelessImu.forward = null
        synchronized(hostLock) {
            for (slot in hosts.values) {
                stopSlotWorker(slot)
                multiProvider?.releaseHost(slot.ip)
            }
            deactivateAllLocked()
            hosts.clear()
        }
        runCatching { socket?.close() }
        runCatching { server?.close() }
        runCatching { ctrlExecutor.shutdownNow() }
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
        private const val MAX_HOSTS = 4
        private const val UDP_RCV_BUF_BYTES = 6 * 1024 * 1024
        private const val UDP_SND_BUF_BYTES = 512 * 1024

        internal fun effectiveAdvertiseSize(
            targetW: Int,
            targetH: Int,
            multiWallActive: Boolean,
            forceMono2d: Boolean = false,
        ): Pair<Int, Int> =
            if (forceMono2d || (multiWallActive && targetW >= 3000)) 1920 to 1080 else targetW to targetH

        internal fun shouldRenegotiateForTarget(
            streamW: Int,
            streamH: Int,
            targetW: Int,
            targetH: Int,
            multiWallActive: Boolean,
            forceMono2d: Boolean = false,
        ): Boolean {
            if (targetW <= 0 || targetH <= 0) return false
            val (effW, effH) = effectiveAdvertiseSize(targetW, targetH, multiWallActive, forceMono2d)
            return streamW != effW || streamHeightDiffers(streamH, effH)
        }

        private fun streamHeightDiffers(streamH: Int, effH: Int): Boolean = streamH != effH

        internal fun defaultDeviceName(): String {
            val m = Build.MODEL.orEmpty().trim()
            return if (m.isEmpty()) "Pocket XR Display" else "$m (Pocket XR)"
        }
    }
}

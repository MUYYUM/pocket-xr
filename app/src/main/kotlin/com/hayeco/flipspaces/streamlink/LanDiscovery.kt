package com.hayeco.flipspaces.streamlink

import android.util.Log
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/**
 * 1.6.67: 同 WiFi / 热点下的局域网 UDP 自动发现。
 * - 显示端（Edge S Pro）通过 [Broadcaster] 每 1.5s 向 9945 端口广播设备名与眼镜当前 2D/3D 分辨率；
 * - 主机端（一加 11）通过 [Scanner] 自动收包并在 UI 列出可点击设备卡片，免输 IP 一键秒连。
 */
object LanDiscovery {
    private const val TAG = "LanDiscovery"
    private const val APP_TAG = "pocketxr"
    private const val PROTO_VER = 1
    private const val BEACON_INTERVAL_MS = 1_500L
    private const val BEACON_ACTIVE_INTERVAL_MS = 5_000L
    private const val PEER_EXPIRE_MS = 6_000L

    data class Peer(
        val ip: String,
        val name: String,
        val width: Int,
        val height: Int,
        val glassesConnected: Boolean,
        val controlPort: Int,
        val lastSeenMs: Long,
    )

    internal fun buildBeaconJson(
        name: String,
        width: Int,
        height: Int,
        glassesConnected: Boolean,
        controlPort: Int = Wire.PORT_CONTROL,
    ): ByteArray {
        return JSONObject()
            .put("app", APP_TAG)
            .put("v", PROTO_VER)
            .put("name", name)
            .put("w", width)
            .put("h", height)
            .put("glasses", glassesConnected)
            .put("port", controlPort)
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    internal fun parseBeacon(
        data: ByteArray,
        length: Int,
        senderIp: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Peer? {
        if (length <= 0 || length > data.size || senderIp.isBlank()) return null
        val j = runCatching { JSONObject(String(data, 0, length, Charsets.UTF_8)) }.getOrNull() ?: return null
        if (j.optString("app") != APP_TAG || j.optInt("v", 0) != PROTO_VER) return null
        val w = j.optInt("w", 0)
        val h = j.optInt("h", 0)
        val port = j.optInt("port", Wire.PORT_CONTROL)
        if (w !in 640..7680 || h !in 360..4320 || port !in 1..65535) return null
        val name = j.optString("name", "Pocket XR Display").take(48)
        val glasses = j.optBoolean("glasses", false)
        return Peer(
            ip = senderIp,
            name = name,
            width = w,
            height = h,
            glassesConnected = glasses,
            controlPort = port,
            lastSeenMs = nowMs,
        )
    }

    private fun localIpv4Set(): Set<String> {
        val out = HashSet<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { out += it }
                    }
                }
            }
        }
        return out
    }

    private fun broadcastTargets(): List<InetAddress> {
        val targets = LinkedHashSet<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) {
                    val addr = ia.address
                    val bcast = ia.broadcast
                    if (addr is Inet4Address && bcast != null) {
                        targets += bcast
                    }
                }
            }
        }
        runCatching { targets += InetAddress.getByName("255.255.255.255") }
        return targets.toList()
    }

    class Broadcaster(
        private val deviceName: String,
        private val infoProvider: () -> Triple<Int, Int, Boolean>,
    ) {
        @Volatile var activeStream: Boolean = false
        @Volatile private var closed = false
        private var socket: DatagramSocket? = null
        private var worker: Thread? = null

        fun start() {
            if (closed || worker != null) return
            worker = Thread({
                val sock = runCatching {
                    DatagramSocket().apply { broadcast = true }
                }.onFailure {
                    Log.w(TAG, "broadcaster socket init failed: ${it.message}")
                }.getOrNull() ?: return@Thread
                socket = sock
                while (!closed) {
                    val (w, h, glasses) = runCatching { infoProvider() }.getOrElse { Triple(1920, 1080, false) }
                    val payload = buildBeaconJson(deviceName, w, h, glasses, Wire.PORT_CONTROL)
                    for (dst in broadcastTargets()) {
                        if (closed) break
                        runCatching {
                            sock.send(DatagramPacket(payload, payload.size, dst, Wire.PORT_DISCOVERY))
                        }
                    }
                    try {
                        Thread.sleep(if (activeStream) BEACON_ACTIVE_INTERVAL_MS else BEACON_INTERVAL_MS)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
                runCatching { sock.close() }
            }, "lan-discovery-tx").apply { start() }
        }

        fun close() {
            if (closed) return
            closed = true
            runCatching { socket?.close() }
            socket = null
            worker?.interrupt()
            worker = null
        }
    }

    class Scanner(
        private val onPeersChanged: (List<Peer>) -> Unit,
    ) {
        @Volatile private var closed = false
        private var socket: DatagramSocket? = null
        private var worker: Thread? = null
        private val peers = LinkedHashMap<String, Peer>()

        fun start() {
            if (closed || worker != null) return
            worker = Thread({
                val sock = runCatching {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        soTimeout = 1_000
                        bind(InetSocketAddress(Wire.PORT_DISCOVERY))
                    }
                }.onFailure {
                    Log.w(TAG, "scanner socket bind failed: ${it.message}")
                }.getOrNull() ?: return@Thread
                socket = sock

                val buf = ByteArray(1024)
                val pkt = DatagramPacket(buf, buf.size)
                var lastSnapshot = emptyList<Peer>()
                var cachedLocalIps = localIpv4Set()
                var localIpsUpdatedMs = System.currentTimeMillis()

                while (!closed) {
                    val got = try {
                        sock.receive(pkt)
                        true
                    } catch (_: Exception) {
                        false
                    }
                    if (closed) break

                    val now = System.currentTimeMillis()
                    if (now - localIpsUpdatedMs >= 5_000L) {
                        cachedLocalIps = localIpv4Set()
                        localIpsUpdatedMs = now
                    }
                    if (got) {
                        val ip = pkt.address?.hostAddress.orEmpty()
                        if (ip.isNotEmpty() && ip !in cachedLocalIps) {
                            parseBeacon(buf, pkt.length, ip, now)?.let { peer ->
                                peers[ip] = peer
                            }
                        }
                    }

                    val it = peers.entries.iterator()
                    while (it.hasNext()) {
                        if (now - it.next().value.lastSeenMs > PEER_EXPIRE_MS) {
                            it.remove()
                        }
                    }

                    val current = peers.values.sortedBy { it.ip }
                    val sigChanged = current.size != lastSnapshot.size ||
                        current.zip(lastSnapshot).any { (a, b) ->
                            a.ip != b.ip || a.width != b.width || a.height != b.height || a.glassesConnected != b.glassesConnected || a.name != b.name
                        }
                    if (sigChanged) {
                        lastSnapshot = current
                        runCatching { onPeersChanged(current) }
                    }
                }
                runCatching { sock.close() }
            }, "lan-discovery-rx").apply { start() }
        }

        fun close() {
            if (closed) return
            closed = true
            runCatching { socket?.close() }
            socket = null
            worker?.interrupt()
            worker = null
        }
    }
}

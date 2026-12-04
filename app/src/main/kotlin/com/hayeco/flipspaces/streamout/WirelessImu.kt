package com.hayeco.flipspaces.streamout

import com.hayeco.flipspaces.core.spatial.FramerCounts
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.core.spatial.ImuReportSource
import com.hayeco.flipspaces.core.spatial.ImuReportType
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.streamlink.Wire
import java.net.DatagramPacket
import java.net.DatagramSocket

/**
 * 1.6.52: 无线 IMU 的双端钩子。
 * - 一加 11 端：[source] 被 [com.hayeco.flipspaces.spatial.HeadTracker] 优先使用（从 UDP 收 Edge 转发的眼镜 IMU）。
 * - Edge 端：[forward] 由 HeadTracker 每轮读到报告后调用（转发给一加 11）。
 */
object WirelessImu {
    @Volatile
    var source: ImuReportSource? = null

    @Volatile
    var forward: ((List<ImuReport>) -> Unit)? = null
}

/** 一加 11 端：从 UDP 流面读 IMU 报告的 [ImuReportSource]。 */
class ImuSocketSource(private val socket: DatagramSocket, private val host: String, private val port: Int) : ImuReportSource {
    private val buf = ByteArray(Wire.MAX_FRAGMENT + 64)
    private val packet = DatagramPacket(buf, buf.size)
    private var reports = 0L
    private var bytes = 0L

    private var lastTsMs = 0L
    private var lastHostNs = 0L
    private var clock = 0L // 与服务端的时钟偏移校正（ns），由会话层设置

    /** 服务端时钟 - 本机时钟 的偏移（ns）。 */
    fun setClockOffset(offsetNs: Long) {
        clock = offsetNs
    }

    override fun read(out: ArrayList<ImuReport>): Int {
        out.clear()
        var n = 0
        for (i in 0 until 8) { // 一帧最多收几个包，避免积压
            packet.length = buf.size
            val got = try {
                socket.soTimeout = 4
                socket.receive(packet)
            } catch (e: Exception) {
                break
            }
            if (got == null) break
            val size = packet.length
            bytes += size
            val p = Wire.parse(buf, size) ?: continue
            if (p.type != Wire.TYPE_IMU) continue
            val v = Wire.parseImu(p.payload, p.payload.size) ?: continue
            val tsMs = v[0].toLong()
            // 时间戳换算到本机时钟（服务端时钟 + 偏移）
            val hostNs = tsMs * 1_000_000L + clock
            out += ImuReport(
                deviceId = 1L,
                timestampNs = hostNs,
                type = ImuReportType.IMU,
                gyro = Vec3(v[1], v[2], v[3]),
                accel = Vec3(v[4], v[5], v[6]),
                mag = Vec3.ZERO,
                temperatureC = 0f,
            )
            reports++
            n++
        }
        return n
    }

    override val counts: FramerCounts get() = FramerCounts(reports = reports, imu = reports, bytes = bytes)

    override val noReportsHint: String = "no IMU from the stream link yet"
}

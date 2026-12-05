package com.hayeco.flipspaces.streamout

import com.hayeco.flipspaces.core.spatial.FramerCounts
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.core.spatial.ImuReportSource
import com.hayeco.flipspaces.core.spatial.ImuReportType
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.streamlink.Wire
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 1.6.52 / 1.6.68: 无线 IMU 的双端钩子。
 * - 一加 11 端：[source] 被 [com.hayeco.flipspaces.spatial.HeadTracker] 优先使用（从 UDP 收 Edge 转发的眼镜 IMU）。
 * - Edge 端：[forward] 由 HeadTracker 每轮读到报告后调用（转发给一加 11）。
 */
object WirelessImu {
    @Volatile
    var source: ImuReportSource? = null

    @Volatile
    var forward: ((List<ImuReport>) -> Unit)? = null
}

/** 一加 11 端：从 UDP 流面读 IMU 报告的阻塞式 [ImuReportSource]（消除空转 CPU 飙高并支持毫秒级关闭切换）。 */
class ImuSocketSource : ImuReportSource {
    private var reports = 0L
    private var bytes = 0L
    @Volatile private var clock = 0L // 服务端时钟 - 客户端时钟 的偏移（ns）
    @Volatile private var closed = false

    private val queue = ArrayBlockingQueue<ImuReport>(MAX_QUEUE)

    /** 服务端时钟 - 本机时钟 的偏移（ns）。 */
    fun setClockOffset(offsetNs: Long) {
        clock = offsetNs
    }

    /** 视频接收循环把 IMU 包喂进来；队列满时丢弃最旧样本避免堆积延迟与内存溢出。 */
    fun feed(payload: ByteArray) {
        if (closed) return
        val sample = Wire.parseImuSample(payload, payload.size) ?: return
        bytes += payload.size
        // LinkSession 约定 offset = T_server - T_client，故转换到本机(client)时钟应减去 offset
        val hostNs = sample.tsMs * 1_000_000L - clock
        val report = ImuReport(
            deviceId = 1L,
            timestampNs = hostNs,
            type = ImuReportType.IMU,
            gyro = Vec3(sample.gx, sample.gy, sample.gz),
            accel = Vec3(sample.ax, sample.ay, sample.az),
            mag = Vec3.ZERO,
            temperatureC = 0f,
        )
        while (!closed && !queue.offer(report)) {
            queue.poll()
        }
        reports++
    }

    override fun read(out: ArrayList<ImuReport>): Int {
        out.clear()
        if (closed) return -1
        val first = try {
            queue.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            return -1
        }
        if (closed || first?.deviceId == CLOSE_SENTINEL.deviceId) return -1
        if (first == null) return 0
        out += first
        var n = 1
        while (n < 8) {
            val r = queue.poll() ?: break
            if (r.deviceId == CLOSE_SENTINEL.deviceId) return -1
            out += r
            n++
        }
        return n
    }

    fun close() {
        if (closed) return
        closed = true
        queue.clear()
        queue.offer(CLOSE_SENTINEL)
    }

    override val counts: FramerCounts get() = FramerCounts(reports = reports, imu = reports, bytes = bytes)

    override val noReportsHint: String = "no IMU from the stream link yet"

    companion object {
        private const val MAX_QUEUE = 64
        private const val POLL_TIMEOUT_MS = 50L
        private val CLOSE_SENTINEL = ImuReport(
            deviceId = Long.MIN_VALUE,
            timestampNs = 0L,
            type = ImuReportType.IMU,
            gyro = Vec3.ZERO,
            accel = Vec3.ZERO,
            mag = Vec3.ZERO,
            temperatureC = 0f,
        )
    }
}

package com.hayeco.flipspaces.streamout

import com.hayeco.flipspaces.core.spatial.FramerCounts
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.core.spatial.ImuReportSource
import com.hayeco.flipspaces.core.spatial.ImuReportType
import com.hayeco.flipspaces.core.spatial.Quat
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.streamlink.Wire
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 1.6.52 / 1.7.0: 无线 IMU / POSE 的双端钩子。
 * - 一加 11 端：[source] 被 [com.hayeco.flipspaces.spatial.HeadTracker] 优先使用（优先接收 [Wire.TYPE_POSE] 绝对四元数）。
 * - Edge 端：[forward] 由 HeadTracker 每轮读到报告后调用（转发给一加 11）。
 */
object WirelessImu {
    @Volatile
    var source: ImuReportSource? = null

    @Volatile
    var forward: ((List<ImuReport>) -> Unit)? = null
}

/** 一加 11 端：从 UDP 流面读 IMU / POSE 报告的阻塞式 [ImuReportSource]（微秒时钟同步 + 哨兵秒关）。 */
class ImuSocketSource : ImuReportSource {
    @Volatile private var reports = 0L
    @Volatile private var poseReports = 0L
    @Volatile private var bytes = 0L
    @Volatile private var clock = 0L // 服务端时钟 - 客户端时钟 的偏移（ns）
    @Volatile private var closed = false

    private val queue = ArrayBlockingQueue<ImuReport>(MAX_QUEUE)

    val usingDirectPose: Boolean get() = poseReports > 0L

    /** 服务端时钟 - 本机时钟 的偏移（ns）。 */
    fun setClockOffset(offsetNs: Long) {
        clock = offsetNs
    }

    /** 收原始陀螺/加计包（兼容旧端 28B 与微秒增强 32B）。 */
    fun feed(payload: ByteArray) {
        if (closed) return
        val sample = Wire.parseImuSample(payload, payload.size) ?: return
        bytes += payload.size
        // LinkSession 约定 offset = T_server - T_client，故转换到本机(client)时钟应减去 offset
        val hostNs = sample.tsUs * 1_000L - clock
        val report = ImuReport(
            deviceId = 1L,
            timestampNs = hostNs,
            type = ImuReportType.IMU,
            gyro = Vec3(sample.gx, sample.gy, sample.gz),
            accel = Vec3(sample.ax, sample.ay, sample.az),
            mag = Vec3.ZERO,
            temperatureC = 0f,
        )
        enqueue(report)
        reports++
    }

    /** 收 VITURE Pro Gen1 等直传绝对四元数姿态包（无二次积分误差、丢包零累积漂移）。 */
    fun feedPose(payload: ByteArray) {
        if (closed) return
        val sample = Wire.parsePoseSample(payload, payload.size) ?: return
        bytes += payload.size
        val hostNs = sample.tsUs * 1_000L - clock
        val report = ImuReport(
            deviceId = 2L,
            timestampNs = hostNs,
            type = ImuReportType.POSE,
            gyro = Vec3(sample.gx, sample.gy, sample.gz),
            accel = Vec3.ZERO,
            mag = Vec3.ZERO,
            temperatureC = 0f,
            orientation = Quat(sample.qw, sample.qx, sample.qy, sample.qz),
        )
        enqueue(report)
        poseReports++
        reports++
    }

    private fun enqueue(report: ImuReport) {
        while (!closed && !queue.offer(report)) {
            queue.poll()
        }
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

    override val noReportsHint: String = "no IMU/POSE from the stream link yet"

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

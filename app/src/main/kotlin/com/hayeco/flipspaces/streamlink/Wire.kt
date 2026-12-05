package com.hayeco.flipspaces.streamlink

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 1.6.52: 手机间串流的线格式。两端对称的自研轻量协议（Pocket XR 内的 ALVR 库只做了解码方向，
 * 编码发送方向没有现成代码，自研两端可控）。
 *
 * 控制面走 TCP（JSON 行：握手/配对/参数/时钟同步）；画面、IMU 和反馈走 UDP。
 *
 * UDP 包头（11 字节，小端）：
 *   magic  2B  0x5847 ("GX")
 *   type   1B  1=VIDEO 分片 2=IMU 3=FEEDBACK 4=IDR 请求 5=CLOCK 6=AUDIO 7=VIDEO_FEC 8=CTRL
 *   seq    4B  包序号（丢包统计）
 *   len    2B  载荷长度
 *   flags  1B  bit0=关键帧（VIDEO）
 *   rsv    1B  保留
 */
object Wire {
    const val MAGIC: Short = 0x5847
    const val TYPE_VIDEO = 1
    const val TYPE_IMU = 2
    const val TYPE_FEEDBACK = 3
    const val TYPE_IDR = 4
    const val TYPE_CLOCK = 5
    const val TYPE_AUDIO = 6
    const val TYPE_VIDEO_FEC = 7
    const val TYPE_CTRL = 8

    const val CTRL_RECENTER = 1
    const val CTRL_RENEGOTIATE = 2

    const val HEADER = 11
    const val MAX_FRAGMENT = 1200          // 一个 UDP 分片的载荷上限（留头空间）
    const val MAX_FRAME = 2 shl 20         // 一帧最大 2MB（兼容高码率 HEVC/AVC 关键帧）
    const val FEC_GROUP = 8                // 每 8 个视频分片生成 1 个 XOR 校验包

    const val PORT_CONTROL = 9943          // 控制面 TCP（与 ALVR 默认同端口，便于记忆）
    const val PORT_STREAM = 9944           // 流面 UDP
    const val PORT_DISCOVERY = 9945        // 局域网 UDP 自动发现端口

    /** 视频分片载荷：frame_id(4) + frag(2) + frags(2) + pts(4) + data */
    const val VIDEO_TAIL = 12

    /** XOR FEC 载荷：frame_id(4) + group_start(2) + group_count(2) + frags(2) + pts(4) + len_xor(2) + parity_data */
    const val FEC_TAIL = 16

    /** 音频包载荷：pts(4) + 16-bit stereo PCM (48kHz, 5ms = 960B) */
    const val AUDIO_TAIL = 4
    const val AUDIO_SAMPLE_RATE = 48_000
    const val AUDIO_CHANNELS = 2
    const val AUDIO_FRAME_BYTES = 960

    fun videoHeader(frameId: Int, frag: Int, frags: Int, ptsMs: Long): ByteArray {
        val b = ByteBuffer.allocate(VIDEO_TAIL).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(frameId)
        b.putShort(frag.toShort())
        b.putShort(frags.toShort())
        b.putInt(ptsMs.toInt())
        return b.array()
    }

    fun fecHeader(
        frameId: Int,
        groupStart: Int,
        groupCount: Int,
        frags: Int,
        ptsMs: Long,
        lenXor: Int,
    ): ByteArray {
        val b = ByteBuffer.allocate(FEC_TAIL).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(frameId)
        b.putShort(groupStart.toShort())
        b.putShort(groupCount.toShort())
        b.putShort(frags.toShort())
        b.putInt(ptsMs.toInt())
        b.putShort(lenXor.toShort())
        return b.array()
    }

    fun audioHeader(ptsMs: Long): ByteArray {
        val b = ByteBuffer.allocate(AUDIO_TAIL).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(ptsMs.toInt())
        return b.array()
    }

    /** 打包一个 UDP 包；[payload] 会被复制进新缓冲区。 */
    fun packet(type: Int, seq: Int, keyframe: Boolean, payload: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(HEADER + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(MAGIC)
        b.put(type.toByte())
        b.putInt(seq)
        b.putShort(payload.size.toShort())
        b.put(if (keyframe) 1 else 0)
        b.put(0)
        b.put(payload)
        return b.array()
    }

    /** 解析一个 UDP 包；格式不对返回 null。 */
    fun parse(buf: ByteArray, size: Int): Packet? {
        if (size < HEADER) return null
        val b = ByteBuffer.wrap(buf, 0, size).order(ByteOrder.LITTLE_ENDIAN)
        if (b.short != MAGIC) return null
        val type = b.get().toInt()
        val seq = b.int
        val len = b.short.toInt() and 0xFFFF
        val key = b.get().toInt() != 0
        b.get() // rsv
        if (len < 0 || HEADER + len > size) return null
        val payload = ByteArray(len)
        b.get(payload)
        return Packet(type, seq, key, payload)
    }

    class Packet(val type: Int, val seq: Int, val keyframe: Boolean, val payload: ByteArray)

    /** IMU 载荷：ts(4 毫秒) + gyro 3x4 + accel 3x4，共 28 字节。 */
    fun imuPayload(tsMs: Long, gx: Float, gy: Float, gz: Float, ax: Float, ay: Float, az: Float): ByteArray {
        val b = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(tsMs.toInt())
        b.putFloat(gx).putFloat(gy).putFloat(gz)
        b.putFloat(ax).putFloat(ay).putFloat(az)
        return b.array()
    }

    /** 解码后的 IMU 样本（[tsMs] 保持无符号 32 位毫秒精度，不经 Float 截断）。 */
    data class ImuSample(
        val tsMs: Long,
        val gx: Float,
        val gy: Float,
        val gz: Float,
        val ax: Float,
        val ay: Float,
        val az: Float,
    )

    fun parseImuSample(payload: ByteArray, size: Int): ImuSample? {
        if (size < 28) return null
        val b = ByteBuffer.wrap(payload, 0, size).order(ByteOrder.LITTLE_ENDIAN)
        val ts = b.int.toLong() and 0xFFFF_FFFFL
        return ImuSample(ts, b.float, b.float, b.float, b.float, b.float, b.float)
    }

    fun parseImu(payload: ByteArray, size: Int): FloatArray? {
        val s = parseImuSample(payload, size) ?: return null
        return floatArrayOf(s.tsMs.toFloat(), s.gx, s.gy, s.gz, s.ax, s.ay, s.az)
    }

    /** FEEDBACK 载荷：dec_queue(2) + lost(2) + 可选对端电量(1, 0..100 或 0xFF)。 */
    fun feedbackPayload(decoderQueue: Int, lostFragments: Int, batteryPct: Int = -1): ByteArray {
        val len = if (batteryPct in 0..100) 5 else 4
        val b = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(decoderQueue.toShort())
        b.putShort(lostFragments.toShort())
        if (len == 5) b.put(batteryPct.toByte())
        return b.array()
    }

    fun parseFeedbackBattery(payload: ByteArray): Int {
        if (payload.size < 5) return -1
        val v = payload[4].toInt() and 0xFF
        return if (v in 0..100) v else -1
    }

    /** CTRL 控制载荷：cmd(1)。 */
    fun ctrlPayload(cmd: Int): ByteArray = byteArrayOf(cmd.toByte())

    fun parseCtrl(payload: ByteArray): Int =
        if (payload.isNotEmpty()) payload[0].toInt() and 0xFF else 0
}

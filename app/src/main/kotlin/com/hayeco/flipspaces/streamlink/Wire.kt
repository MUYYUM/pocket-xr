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
    const val TYPE_POSE = 9
    const val TYPE_VIDEO_RS = 10
    const val TYPE_NACK = 11
    const val TYPE_POINTER = 12

    const val CTRL_RECENTER = 1
    const val CTRL_RENEGOTIATE = 2
    const val CTRL_STANDBY = 3
    const val CTRL_ACTIVE = 4

    const val POINTER_PAYLOAD_BYTES = 10
    const val PTR_MOVE_ABS = 1
    const val PTR_MOVE_REL = 2
    const val PTR_DOWN = 3
    const val PTR_UP = 4
    const val PTR_RIGHT_CLICK = 5
    const val PTR_SCROLL = 6
    const val PTR_BACK = 7
    const val PTR_DOCK = 8
    const val PTR_HOME = 9
    const val PTR_DESKTOP_MODE = 10

    const val HEADER = 11
    const val MAX_FRAGMENT = 1200          // 一个 UDP 分片的载荷上限（留头空间）
    const val MAX_FRAME = 2 shl 20         // 一帧最大 2MB（兼容高码率 HEVC/AVC 关键帧）
    const val FEC_GROUP = 8                // 每 8 个视频分片生成 1 个 XOR 校验包
    const val FEC_INTERLEAVE_STRIDE = 4    // 交错 XOR 步长（可抗连续 4 包突发丢包）
    const val RS_DATA_MAX = 16             // nanors 每块最多数据片数
    const val RS_PARITY_MAX = 3            // nanors 每块最多校验片数
    const val RS_SHARD_SIZE = MAX_FRAGMENT + 2
    const val NACK_MAX_FRAGS = 16          // 单次选择性 NACK 最多请求重传分片数

    const val AUDIO_FLAG_OPUS = 1
    const val AUDIO_FLAG_OPUS_RED = 2
    const val AUDIO_OPUS_FRAME_SAMPLES = 480
    const val AUDIO_OPUS_PCM_BYTES = 1920  // 48kHz * 10ms * 2ch * 2B
    const val POSE_PAYLOAD_BYTES = 36      // tsUs(8) + qw,qx,qy,qz(16) + gx,gy,gz(12)

    const val PORT_CONTROL = 9943          // 控制面 TCP（与 ALVR 默认同端口，便于记忆）
    const val PORT_STREAM = 9944           // 流面 UDP
    const val PORT_DISCOVERY = 9945        // 局域网 UDP 自动发现端口

    /** 视频分片载荷：frame_id(4) + frag(2) + frags(2) + pts(4) + data */
    const val VIDEO_TAIL = 12

    /** XOR FEC 载荷：frame_id(4) + group_start(2) + group_count(2) + frags(2) + pts(4) + len_xor(2) + parity_data */
    const val FEC_TAIL = 16

    /** nanors RS FEC 载荷：frame_id(4) + block_start(2) + data_count(2) + parity_idx(1) + parity_count(1) + frags(2) + pts(4) + shard */
    const val RS_TAIL = 16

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

    /** 原位写入 11 字节 UDP 包头，用于零拷贝发包复用缓冲区。 */
    fun writePacketHeader(dst: ByteArray, type: Int, seq: Int, keyframe: Boolean, payloadLen: Int, rsv: Int = 0) {
        dst[0] = (MAGIC.toInt() and 0xFF).toByte()
        dst[1] = ((MAGIC.toInt() ushr 8) and 0xFF).toByte()
        dst[2] = type.toByte()
        dst[3] = (seq and 0xFF).toByte()
        dst[4] = ((seq ushr 8) and 0xFF).toByte()
        dst[5] = ((seq ushr 16) and 0xFF).toByte()
        dst[6] = ((seq ushr 24) and 0xFF).toByte()
        dst[7] = (payloadLen and 0xFF).toByte()
        dst[8] = ((payloadLen ushr 8) and 0xFF).toByte()
        dst[9] = if (keyframe) 1 else 0
        dst[10] = rsv.toByte()
    }

    /** 原位写入 12 字节视频分片头。 */
    fun writeVideoHeader(dst: ByteArray, offset: Int, frameId: Int, frag: Int, frags: Int, ptsMs: Long) {
        putIntLE(dst, offset, frameId)
        putShortLE(dst, offset + 4, frag)
        putShortLE(dst, offset + 6, frags)
        putIntLE(dst, offset + 8, ptsMs.toInt())
    }

    /** 原位写入 16 字节 XOR FEC 校验头。 */
    fun writeFecHeader(
        dst: ByteArray,
        offset: Int,
        frameId: Int,
        groupStart: Int,
        groupCount: Int,
        frags: Int,
        ptsMs: Long,
        lenXor: Int,
    ) {
        putIntLE(dst, offset, frameId)
        putShortLE(dst, offset + 4, groupStart)
        putShortLE(dst, offset + 6, groupCount)
        putShortLE(dst, offset + 8, frags)
        putIntLE(dst, offset + 10, ptsMs.toInt())
        putShortLE(dst, offset + 14, lenXor)
    }

    /** 原位写入 16 字节 nanors RS FEC 头。 */
    fun writeRsHeader(
        dst: ByteArray,
        offset: Int,
        frameId: Int,
        blockStart: Int,
        dataCount: Int,
        parityIdx: Int,
        parityCount: Int,
        frags: Int,
        ptsMs: Long,
    ) {
        putIntLE(dst, offset, frameId)
        putShortLE(dst, offset + 4, blockStart)
        putShortLE(dst, offset + 6, dataCount)
        dst[offset + 8] = parityIdx.toByte()
        dst[offset + 9] = parityCount.toByte()
        putShortLE(dst, offset + 10, frags)
        putIntLE(dst, offset + 12, ptsMs.toInt())
    }

    fun rsHeader(
        frameId: Int,
        blockStart: Int,
        dataCount: Int,
        parityIdx: Int,
        parityCount: Int,
        frags: Int,
        ptsMs: Long,
    ): ByteArray = ByteArray(RS_TAIL).also {
        writeRsHeader(it, 0, frameId, blockStart, dataCount, parityIdx, parityCount, frags, ptsMs)
    }

    /** 原位写入 4 字节音频时间戳头。 */
    fun writeAudioHeader(dst: ByteArray, offset: Int, ptsMs: Long) {
        putIntLE(dst, offset, ptsMs.toInt())
    }

    private fun putShortLE(b: ByteArray, o: Int, v: Int) {
        b[o] = (v and 0xFF).toByte()
        b[o + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun putIntLE(b: ByteArray, o: Int, v: Int) {
        b[o] = (v and 0xFF).toByte()
        b[o + 1] = ((v ushr 8) and 0xFF).toByte()
        b[o + 2] = ((v ushr 16) and 0xFF).toByte()
        b[o + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    /** 打包一个 UDP 包；[payload] 会被复制进新缓冲区。 */
    fun packet(type: Int, seq: Int, keyframe: Boolean, payload: ByteArray, rsv: Int = 0): ByteArray {
        val out = ByteArray(HEADER + payload.size)
        writePacketHeader(out, type, seq, keyframe, payload.size, rsv)
        System.arraycopy(payload, 0, out, HEADER, payload.size)
        return out
    }

    /** 零拷贝 UDP 包头解析结果视图。 */
    class HeaderView(
        var type: Int = 0,
        var seq: Int = 0,
        var keyframe: Boolean = false,
        var rsv: Int = 0,
        var payloadOffset: Int = 0,
        var payloadLen: Int = 0,
    )

    /** 零堆分配解析 11 字节 UDP 包头并填充 [out]；格式不合法返回 false。 */
    fun parseHeader(buf: ByteArray, size: Int, out: HeaderView): Boolean {
        if (size < HEADER || size > buf.size) return false
        val magic = (buf[0].toInt() and 0xFF) or ((buf[1].toInt() and 0xFF) shl 8)
        if (magic != (MAGIC.toInt() and 0xFFFF)) return false
        val len = (buf[7].toInt() and 0xFF) or ((buf[8].toInt() and 0xFF) shl 8)
        if (len < 0 || HEADER + len > size) return false
        out.type = buf[2].toInt() and 0xFF
        out.seq = (buf[3].toInt() and 0xFF) or
            ((buf[4].toInt() and 0xFF) shl 8) or
            ((buf[5].toInt() and 0xFF) shl 16) or
            ((buf[6].toInt() and 0xFF) shl 24)
        out.keyframe = buf[9].toInt() != 0
        out.rsv = buf[10].toInt() and 0xFF
        out.payloadOffset = HEADER
        out.payloadLen = len
        return true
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
        val rsv = b.get().toInt() and 0xFF
        if (len < 0 || HEADER + len > size) return null
        val payload = ByteArray(len)
        b.get(payload)
        return Packet(type, seq, key, payload, rsv)
    }

    class Packet(val type: Int, val seq: Int, val keyframe: Boolean, val payload: ByteArray, val rsv: Int = 0)

    /** IMU 载荷：28 字节（兼容旧端）或 32 字节（末尾附加 4B 亚毫秒微秒偏移 0..999）。 */
    fun imuPayload(
        tsMs: Long,
        gx: Float,
        gy: Float,
        gz: Float,
        ax: Float,
        ay: Float,
        az: Float,
        subMsUs: Int = -1,
    ): ByteArray {
        val len = if (subMsUs in 0..999) 32 else 28
        val b = ByteBuffer.allocate(len).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(tsMs.toInt())
        b.putFloat(gx).putFloat(gy).putFloat(gz)
        b.putFloat(ax).putFloat(ay).putFloat(az)
        if (len == 32) b.putInt(subMsUs)
        return b.array()
    }

    /** 解码后的 IMU 样本（兼容 28B 旧包与 32B 微秒增强包）。 */
    data class ImuSample(
        val tsMs: Long,
        val gx: Float,
        val gy: Float,
        val gz: Float,
        val ax: Float,
        val ay: Float,
        val az: Float,
        val subMsUs: Int = 0,
    ) {
        val tsUs: Long get() = tsMs * 1_000L + subMsUs
    }

    fun parseImuSample(payload: ByteArray, size: Int): ImuSample? {
        if (size < 28) return null
        val b = ByteBuffer.wrap(payload, 0, size).order(ByteOrder.LITTLE_ENDIAN)
        val ts = b.int.toLong() and 0xFFFF_FFFFL
        val gx = b.float
        val gy = b.float
        val gz = b.float
        val ax = b.float
        val ay = b.float
        val az = b.float
        val subUs = if (size >= 32) b.int.coerceIn(0, 999) else 0
        return ImuSample(ts, gx, gy, gz, ax, ay, az, subUs)
    }

    fun writePosePayload(
        dst: ByteArray,
        offset: Int,
        tsUs: Long,
        qw: Float,
        qx: Float,
        qy: Float,
        qz: Float,
        gx: Float,
        gy: Float,
        gz: Float,
    ) {
        putIntLE(dst, offset, (tsUs and 0xFFFF_FFFFL).toInt())
        putIntLE(dst, offset + 4, (tsUs ushr 32).toInt())
        putIntLE(dst, offset + 8, java.lang.Float.floatToRawIntBits(qw))
        putIntLE(dst, offset + 12, java.lang.Float.floatToRawIntBits(qx))
        putIntLE(dst, offset + 16, java.lang.Float.floatToRawIntBits(qy))
        putIntLE(dst, offset + 20, java.lang.Float.floatToRawIntBits(qz))
        putIntLE(dst, offset + 24, java.lang.Float.floatToRawIntBits(gx))
        putIntLE(dst, offset + 28, java.lang.Float.floatToRawIntBits(gy))
        putIntLE(dst, offset + 32, java.lang.Float.floatToRawIntBits(gz))
    }

    /** 直接融合姿态载荷（36 字节）：tsUs(8) + qw,qx,qy,qz(16) + gx,gy,gz(12)。 */
    fun posePayload(
        tsUs: Long,
        qw: Float,
        qx: Float,
        qy: Float,
        qz: Float,
        gx: Float,
        gy: Float,
        gz: Float,
    ): ByteArray {
        val b = ByteBuffer.allocate(POSE_PAYLOAD_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        b.putLong(tsUs)
        b.putFloat(qw).putFloat(qx).putFloat(qy).putFloat(qz)
        b.putFloat(gx).putFloat(gy).putFloat(gz)
        return b.array()
    }

    data class PoseSample(
        val tsUs: Long,
        val qw: Float,
        val qx: Float,
        val qy: Float,
        val qz: Float,
        val gx: Float,
        val gy: Float,
        val gz: Float,
    )

    fun parsePoseSample(payload: ByteArray, size: Int): PoseSample? {
        if (size < POSE_PAYLOAD_BYTES) return null
        val b = ByteBuffer.wrap(payload, 0, size).order(ByteOrder.LITTLE_ENDIAN)
        return PoseSample(
            tsUs = b.long,
            qw = b.float,
            qx = b.float,
            qy = b.float,
            qz = b.float,
            gx = b.float,
            gy = b.float,
            gz = b.float,
        )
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

    data class NackRequest(val frameId: Int, val frags: IntArray) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is NackRequest) return false
            return frameId == other.frameId && frags.contentEquals(other.frags)
        }

        override fun hashCode(): Int = 31 * frameId + frags.contentHashCode()
    }

    /** NACK 载荷：frame_id(4B LE) + count(2B LE) + count * frag_idx(2B LE)。 */
    fun nackPayload(frameId: Int, frags: IntArray, count: Int = frags.size): ByteArray {
        val n = count.coerceIn(0, minOf(NACK_MAX_FRAGS, frags.size))
        val out = ByteArray(6 + n * 2)
        putIntLE(out, 0, frameId)
        putShortLE(out, 4, n)
        for (i in 0 until n) {
            putShortLE(out, 6 + i * 2, frags[i])
        }
        return out
    }

    /** 解析 NACK 载荷，非法或空请求返回 null。 */
    fun parseNack(buf: ByteArray, offset: Int = 0, len: Int = buf.size): NackRequest? {
        if (offset < 0 || len < 6 || offset + len > buf.size) return null
        val frameId = (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
        val count = (buf[offset + 4].toInt() and 0xFF) or ((buf[offset + 5].toInt() and 0xFF) shl 8)
        if (count <= 0 || count > NACK_MAX_FRAGS || 6 + count * 2 > len) return null
        val frags = IntArray(count)
        for (i in 0 until count) {
            val o = offset + 6 + i * 2
            frags[i] = (buf[o].toInt() and 0xFF) or ((buf[o + 1].toInt() and 0xFF) shl 8)
        }
        return NackRequest(frameId, frags)
    }

    /** 2.4.0: Display-side wireless mouse & host action packet (`TYPE_POINTER`). */
    data class PointerEvent(val action: Int, val buttons: Int, val x: Float, val y: Float)

    fun pointerPayload(action: Int, x: Float = 0f, y: Float = 0f, buttons: Int = 0): ByteArray {
        val b = ByteBuffer.allocate(POINTER_PAYLOAD_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        b.put(action.toByte())
        b.put(buttons.toByte())
        b.putFloat(x)
        b.putFloat(y)
        return b.array()
    }

    fun parsePointer(buf: ByteArray, size: Int = buf.size): PointerEvent? {
        if (size < POINTER_PAYLOAD_BYTES || buf.size < POINTER_PAYLOAD_BYTES) return null
        val b = ByteBuffer.wrap(buf, 0, minOf(size, buf.size)).order(ByteOrder.LITTLE_ENDIAN)
        val action = b.get().toInt() and 0xFF
        val buttons = b.get().toInt() and 0xFF
        val x = b.float
        val y = b.float
        if (!x.isFinite() || !y.isFinite()) return null
        return PointerEvent(action, buttons, x, y)
    }
}

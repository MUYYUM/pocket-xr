package com.hayeco.flipspaces.streamlink

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * UDP 视频分片重组器（含组级 XOR 前向纠错）：
 * - 按 `maxEnd = max(frag * MAX_FRAGMENT + dataLen)` 精确截断帧长，避免尾部残留 0 字节；
 * - 校验分片总数与偏移上限，防止畸形包触发 OOM；
 * - 按分片位图去重，防止重复 UDP 包提前触发不完整帧解码；
 * - 支持 `TYPE_VIDEO_FEC`（每组最多 1 个丢包无感 XOR 恢复，含长度不等的尾片）；
 * - 统计丢片/跳帧与 FEC 恢复次数供上层触发 IDR 请求与拥塞反馈。
 */
internal class FrameAssembler {

    data class Frame(
        val id: Int,
        val data: ByteArray,
        val ptsMs: Long,
        val keyframe: Boolean,
    )

    private class FecParity(
        val groupStart: Int,
        val groupCount: Int,
        val stride: Int,
        val lenXor: Int,
        val data: ByteArray,
    )

    private var curFrameId = -1
    private var curFrags = 0
    private var curGot = 0
    private var curData = ByteArray(0)
    private var curSeen = BooleanArray(0)
    private var curLens = IntArray(0)
    private var curEnd = 0
    private var curKey = false
    private var curPts = 0L
    private val fecGroups = ArrayList<FecParity>()

    private var lastFrameId = -1
    private var lostFragments = 0
    private var fecRecovered = 0

    fun push(packet: Wire.Packet): Frame? {
        if (packet.type == Wire.TYPE_VIDEO_FEC) return pushFec(packet)
        if (packet.type != Wire.TYPE_VIDEO) return null
        val payload = packet.payload
        if (payload.size < Wire.VIDEO_TAIL) return null

        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val id = bb.int
        val frag = bb.short.toInt() and 0xFFFF
        val frags = bb.short.toInt() and 0xFFFF
        val pts = bb.int.toLong() and 0xFFFF_FFFFL
        val dataLen = payload.size - Wire.VIDEO_TAIL

        if (frags <= 0 || frags > MAX_FRAGS || frag >= frags || dataLen <= 0 || dataLen > Wire.MAX_FRAGMENT) {
            lostFragments++
            return null
        }
        val offset = frag * Wire.MAX_FRAGMENT
        if (offset + dataLen > Wire.MAX_FRAME) {
            lostFragments++
            return null
        }

        if (!ensureActiveFrame(id, frags, pts, packet.keyframe)) {
            return null
        }

        if (frags != curFrags || frag >= curSeen.size) {
            lostFragments++
            return null
        }
        if (curSeen[frag]) {
            return null
        }

        System.arraycopy(payload, Wire.VIDEO_TAIL, curData, offset, dataLen)
        curSeen[frag] = true
        curLens[frag] = dataLen
        curGot++
        val end = offset + dataLen
        if (end > curEnd) curEnd = end
        if (packet.keyframe) curKey = true

        tryRecoverFec()
        return maybeFinishFrame()
    }

    fun pushFec(packet: Wire.Packet): Frame? {
        if (packet.type != Wire.TYPE_VIDEO_FEC) return null
        val payload = packet.payload
        if (payload.size < Wire.FEC_TAIL) return null

        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val id = bb.int
        val groupStart = bb.short.toInt() and 0xFFFF
        val groupCount = bb.short.toInt() and 0xFFFF
        val frags = bb.short.toInt() and 0xFFFF
        val pts = bb.int.toLong() and 0xFFFF_FFFFL
        val lenXor = bb.short.toInt() and 0xFFFF
        val dataLen = payload.size - Wire.FEC_TAIL
        val stride = if (packet.rsv in 1..8) packet.rsv else 1

        if (frags <= 0 || frags > MAX_FRAGS || groupCount < 2 || groupCount > Wire.FEC_GROUP ||
            groupStart + (groupCount - 1) * stride >= frags || dataLen <= 0 || dataLen > Wire.MAX_FRAGMENT
        ) {
            return null
        }

        if (!ensureActiveFrame(id, frags, pts, packet.keyframe)) {
            return null
        }
        if (frags != curFrags) return null
        if (fecGroups.any { it.groupStart == groupStart && it.stride == stride }) return null

        val parity = payload.copyOfRange(Wire.FEC_TAIL, payload.size)
        fecGroups += FecParity(groupStart, groupCount, stride, lenXor, parity)
        if (packet.keyframe) curKey = true

        tryRecoverFec()
        return maybeFinishFrame()
    }

    fun takeLost(): Int {
        val n = lostFragments
        lostFragments = 0
        return n
    }

    fun takeRecovered(): Int {
        val n = fecRecovered
        fecRecovered = 0
        return n
    }

    fun reset() {
        curFrameId = -1
        curFrags = 0
        curGot = 0
        curEnd = 0
        curKey = false
        curPts = 0L
        fecGroups.clear()
        lastFrameId = -1
        lostFragments = 0
        fecRecovered = 0
    }

    private fun ensureActiveFrame(id: Int, frags: Int, pts: Long, keyframe: Boolean): Boolean {
        if (curFrameId == -1) {
            if (lastFrameId >= 0 && id <= lastFrameId && lastFrameId - id < REORDER_WINDOW) {
                return false
            }
            if (lastFrameId >= 0 && id > lastFrameId + 1) {
                lostFragments += (id - lastFrameId - 1)
            }
            startFrame(id, frags, pts, keyframe)
        } else if (id != curFrameId) {
            if (id < curFrameId && curFrameId - id < REORDER_WINDOW) {
                return false
            }
            if (curGot in 1 until curFrags) {
                lostFragments += (curFrags - curGot)
            }
            if (id > curFrameId + 1) {
                lostFragments += (id - curFrameId - 1)
            }
            startFrame(id, frags, pts, keyframe)
        }
        return true
    }

    private fun tryRecoverFec() {
        if (fecGroups.isEmpty() || curGot >= curFrags) return
        var progressed: Boolean
        do {
            progressed = false
            for (g in fecGroups) {
                val lastIdx = g.groupStart + (g.groupCount - 1) * g.stride
                if (lastIdx >= curSeen.size) continue
                var missing = -1
                var missingCount = 0
                var presentLenXor = 0
                for (j in 0 until g.groupCount) {
                    val k = g.groupStart + j * g.stride
                    if (!curSeen[k]) {
                        missing = k
                        missingCount++
                        if (missingCount > 1) break
                    } else {
                        presentLenXor = presentLenXor xor curLens[k]
                    }
                }
                if (missingCount == 1 && missing >= 0) {
                    val recLen = g.lenXor xor presentLenXor
                    val offset = missing * Wire.MAX_FRAGMENT
                    if (recLen <= 0 || recLen > g.data.size || recLen > Wire.MAX_FRAGMENT || offset + recLen > Wire.MAX_FRAME) {
                        continue
                    }
                    for (i in 0 until recLen) {
                        var v = g.data[i].toInt() and 0xFF
                        for (j in 0 until g.groupCount) {
                            val k = g.groupStart + j * g.stride
                            if (k != missing && i < curLens[k]) {
                                v = v xor (curData[k * Wire.MAX_FRAGMENT + i].toInt() and 0xFF)
                            }
                        }
                        curData[offset + i] = v.toByte()
                    }
                    curSeen[missing] = true
                    curLens[missing] = recLen
                    curGot++
                    val end = offset + recLen
                    if (end > curEnd) curEnd = end
                    fecRecovered++
                    progressed = true
                }
            }
        } while (progressed && curGot < curFrags)
    }

    private fun maybeFinishFrame(): Frame? {
        if (curGot < curFrags || curFrags <= 0) return null
        val id = curFrameId
        val out = curData.copyOf(curEnd)
        lastFrameId = id
        curFrameId = -1
        curGot = 0
        curFrags = 0
        fecGroups.clear()
        return Frame(id, out, curPts, curKey)
    }

    private fun startFrame(id: Int, frags: Int, pts: Long, keyframe: Boolean) {
        curFrameId = id
        curFrags = frags
        curGot = 0
        curEnd = 0
        curKey = keyframe
        curPts = pts
        fecGroups.clear()
        val needed = frags * Wire.MAX_FRAGMENT
        if (curData.size < needed) curData = ByteArray(needed)
        curSeen = BooleanArray(frags)
        curLens = IntArray(frags)
    }

    companion object {
        const val MAX_FRAGS = Wire.MAX_FRAME / Wire.MAX_FRAGMENT + 2
        private const val REORDER_WINDOW = 10_000
    }
}
